# Trino 485 自适应查询优化改动地图

**改写入口固定在 coordinator 的逻辑计划优化阶段，位于 `InlineFiltersAndPushFilterThroughAggregation` 之后、`ApplyTableScanRedirection` 之前。** 每条符合条件的业务 SELECT 在此尝试一次完整候选。对象和权限取自已通过原生授权的分析结果。按负责人裁决，行过滤和列掩码在原生分析处补充证据，无法证明策略仍按原身份和作用域生效时，整条查询使用原生计划。[设计 §3–4](design.md#L73)

本文展开方案 B 的五个阶段。18 个 ID 和前置依赖沿用设计 §5，各项“验收”均为实现后的通过标准。开发源码固定在 `485-SNAPSHOT@17328825f46`，最低适配版本及纯开源对照为 `482@f04d222fbee`。编写本文时工作树的 `HEAD` 为 `964b4d65c30`，其 `core`、`plugin`、`lib`、`service`、`testing` 与开发基线无差异。当前根 POM 已注释 `docs` 模块，原全量构建的复跑使用基线工作树。[改动清单](design.md#L319) · [版本认证要求](design.md#L344) · [根 POM](../pom.xml#L42)

## 源码核实与插入点裁决

### 设计 §3 第一个 [待核实]：改写前需要哪些原生整理

在 482 发行制品和 485 基线工作树的构建产物上分别运行 `PlanTester.createPlan`。SQL 1 使用 `tpch.tiny`；仓库 Q03 仅将 catalog/schema 替换为 `tpcds.tiny`。表中数值是实际 `JoinNode.getCriteria().size()`，不依赖节点编号。取 `getPlanOptimizers(false)` 的对应前缀即可复核，初始树用 `Stage.CREATED`，后两处用 `Stage.OPTIMIZED`。[设计原问题](design.md#L81) · [PlanTester 入口](../core/trino-main/src/main/java/io/trino/testing/PlanTester.java#L941) · [SQL 1](design.md#L389) · [Q03](../testing/trino-benchmark-queries/src/main/resources/sql/trino/tpcds/q03.sql)

| 原生计划位置 | SQL 1，482 / 485 一致 | Q03，482 / 485 一致 |
|---|---|---|
| 初始合法性校验后 | 一个 JOIN，1 个等值键，周围有多层 `Project` | 两个 JOIN，等值键数为 0、0，连接条件在上层 `Filter` |
| `InitialPlanCleanup` 后 | 1 个等值键，聚合与 JOIN 之间还有 `Project` | 等值键数仍为 0、0，上方已有 `TopN` |
| `ApplyTableScanRedirection` 前 | 单键内连接，按名称聚合，最终排序仍在 | 等值键数为 1、1，上方仍有分组聚合与 `TopN` |

下表按 1–3 分衡量与首期要求的匹配度，3 分最有利。算子形态为实测，评分、成本和维护风险为工程判断。未测候选规划耗时。

| 候选位置 | 两个样例可直接匹配连接键 | 保留后续下推机会 | 组合动作整体回退 | 成本、性能与维护取舍 |
|---|---:|---:|---:|---|
| 初始校验后 | 1 | 3 | 3 | 接线最少，但需自行识别嵌套投影和 WHERE 中的连接键，增加匹配逻辑 |
| **扫描重定向前，已选** | **3** | **3** | **3** | 单次解释已整理的树，需保留原始权限证据和早期列裁剪后的符号对应关系 |
| 过滤或投影早插，预聚合晚插 | 3 | 3 | 1 | 两处都能选择合适形态，但组合动作跨阶段失败时，回退与调试成本最高 |

若冻结用例出现只有初始树保留的必要信息，且分析侧也无法保留，再提交变更裁决。实现以构建优化器序列的具名位置定位。此后仍有原生谓词、投影、聚合、TopN 及部分聚合穿越 JOIN 的规则；更早的 `PruneTableScanColumns.pruneColumns` 已可能调用 `metadata.applyProjection`。[插入处两侧的规则](../core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizers.java#L607) · [扫描下推组](../core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizers.java#L643) · [早期投影协商](../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PruneTableScanColumns.java#L66) · [后续部分聚合](../core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizers.java#L1029)

### 设计 §3 第二个 [待核实] 与 §8.3 [待核实]：哪些条件可观测

设计要求逐版确认上下文可提取的范围，并以受限用户重验候选适用条件。下表的源码事实属于指定版本，482/485 的原生查询检查和拟新增的适配器夹具分别列证。[跨版可观测性问题](design.md#L87) · [权限完整性问题](design.md#L476)

| 条件 | 核实结果 | 适配与验收边界 |
|---|---|---|
| 原请求与业务入口 | `QueryPreparer` 展开预编译语句。`Analyzer.analyze` 先做 statement rewrite，再建 `Analysis`，最后调用 `checkCanSelectFromColumns`。业务路径在 `SqlQueryExecution.doPlanQuery` 调用 `LogicalPlanner.plan` 后才分片。 | 从 `PreparedQuery.getStatement()` 区分独立 SELECT 和写入、展示、解释语句；授权成功后才允许新增决策。`QueryExplainer` 自行构造 planner，业务命中须由真实 SELECT 复验。[语句准备](../core/trino-main/src/main/java/io/trino/execution/QueryPreparer.java#L64) · [授权](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analyzer.java#L91) · [业务入口](../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L491) · [解释入口](../core/trino-main/src/main/java/io/trino/sql/analyzer/QueryExplainer.java#L204) |
| 视图、基表与策略间接引用 | `Analysis.registerTable` 按表节点登记授权身份、直接引用标记和引用链。`getReferencedTables()` 输出行过滤、列掩码等展示信息。485 已有嵌套视图、视图重定向、策略子查询的集成夹具。 | 保留每次引用的身份与来源，开关检查覆盖间接表和可识别的重定向对象。对象范围不完整即退出，不能只遍历优化后剩余的 `TableScanNode`。[表登记](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L692) · [表与引用链](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L1349) · [视图与重定向夹具](../testing/trino-tests/src/test/java/io/trino/execution/TestEventListenerBasic.java#L624) |
| 行过滤、列掩码的有效权限 | `analyzeRowFilter`、`analyzeColumnMask` 按 `ViewExpression` 的身份、catalog、schema、path 建立求值会话。`RelationPlanner.visitTable` 先加行过滤，再加列掩码。完成事件的策略文本不足以重建求值上下文；现有掩码事件夹具使用 CTAS。 | EN-03 在策略分析处留证。RW-02 用独立 SELECT 检查同文本不同身份、间接对象关闭和掩码后的结果；候选不能跨过无法证明等价的策略作用域。真实 Ranger 策略仍待现场验证。[行过滤求值](../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L5694) · [列掩码求值](../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L5817) · [规划顺序](../core/trino-main/src/main/java/io/trino/sql/planner/RelationPlanner.java#L413) · [掩码事件夹具](../testing/trino-tests/src/test/java/io/trino/execution/TestEventListenerBasic.java#L855) |
| 参数、固定常量与函数重载 | 482、485 源码均可按节点读取参数绑定、表达式类型、coercion 和已解析函数。两版实测 `EXECUTE IMMEDIATE 'SELECT ?'` 分别使用 `7`、`BIGINT '7'`、`DECIMAL '1.20'`、`DATE '2025-01-01'`、`CAST(NULL AS BIGINT)`，计划输出依次为 `integer`、`bigint`、`decimal(3,2)`、`date`、`bigint`。 | 仅允许已登记的参数位置变化。匹配固定常量、类型、转换、绑定函数签名及确定性；同函数名或 SQL 排版不能充当模板标识。逐版审批复用仍须 EN-03/CV-01 夹具。[参数绑定](../core/trino-main/src/main/java/io/trino/execution/ParameterExtractor.java#L56) · [参数类型](../core/trino-main/src/main/java/io/trino/sql/analyzer/ExpressionAnalyzer.java#L3322) · [已解析函数](../core/trino-main/src/main/java/io/trino/metadata/ResolvedFunction.java#L33) |
| connector 能力与动作 | 485 的 `ConnectorCapabilities` 未列通用过滤、投影、聚合保证；具体下推由原生规则调用 `MetadataManager.apply*` 协商。482 和 485 的 `applyJoin` 都拒绝两侧 catalog handle 不同的请求。 | 审批所依赖的源能力无法确认时保留原生。分别记录候选动作、原生协商结果、剩余算子与源端证据。部分谓词、未保证的全局限制或 TopN 仍由 Trino 执行；五源现场能力留待 QA-02。[能力枚举](../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorCapabilities.java) · [跨 catalog 边界](../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L2172) · [剩余谓词](../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushPredicateIntoTableScan.java#L273) · [TopN 保证](../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushTopNIntoTableScan.java#L116) |

## 文件与测试记法

P、S、E、T 沿用设计 §7.1。下文如写“新增 E `LocalReleases`”，文件由模块、`src/main/java/`、包路径、`LocalReleases.java` 拼成。各项测试均为同名 `.java` 文件，放在对应模块的 `src/test/java/` 加包路径下。T 的隔离验收 Runner 也位于测试源码。已有源码用链接定位；其余新增文件及方法为拟名。接口遵守 §4.2 的签名与 §4.6 的公共 SPI 边界。连接顺序、连接分布和并行度继续由原生优化器决定。[接口契约](design.md#L132) · [公共 SPI](design.md#L283) · [测试目录约定](design.md#L356)

| 记号 | 模块 | 包路径 |
|---|---|---|
| P | `lib/trino-adaptive-protocol` | `io/trino/adaptive/protocol/` |
| S | `service/trino-adaptive-control` | `io/trino/adaptive/control/` |
| E | `core/trino-main` | `io/trino/sql/planner/adaptive/` |
| T | `testing/trino-tests` | `io/trino/tests/adaptive/` |

## 阶段 I　契约与控制基础

### CT-01　版本化协议

**前置**　无

- **文件与方法**　修改根 `pom.xml` 注册模块，新增 `lib/trino-adaptive-protocol/pom.xml`。P 新增 `ObjectRef`、`QueryKey`、`TemplateRef`、`ViewRef`、`ApprovalScope`、`Condition`、`Binding`、`RewriteAction`、`Candidate`、`CandidateRef`、`EvidenceRef`、`Approval`、`ObjectPolicy`、`Ranking`、`Release`、`InstallReceipt`、`Disablement`（`WrongResult`、`RepeatedRegression`）、`Outcome`、`PlanningDecision`。在 `Release.validateForAdapter` 检查协议、适配范围与动作版本，供发布和安装入口调用。
- **调用位置**　S 按这些值写证据、发布和接收回执；E 按同一协议解包并生成决策。协议只携带稳定描述。应用候选后，`QueryKey` 能经决策、不可变代次和批准记录还原候选 ID/修订、批准 ID 及绑定的 View 修订。无有效版本的降级允许代次缺省。
- **验收**　P `TestAdaptiveProtocol`。往返保留固定常量、参数位置与类型、动作顺序、版本及两类停用范围。覆盖兼容字段和缺少必需字段；未知协议、动作版本不得安装。校验完整审计键可回查。[类型与字段](design.md#L136)

### EN-01　coordinator 默认关闭

**前置**　无

- **文件与方法**　新增 E `AdaptiveQueryConfig` 的配置映射和条件校验、`AdaptiveQueryModule` 的组件绑定。修改 `CoordinatorModule.setup` 安装该模块。`adaptive-query-optimization.enabled` 默认 `false`；显式开启时要求 `adaptive-query-optimization.control-uri` 和 `adaptive-query-optimization.cluster-id`。
- **调用位置**　节点启动时由 `ServerMainModule.setup` 选择 coordinator 模块；仅在启用时组装同步、回执和反馈组件。保留原生查询入口，无新增 session property。[角色分支](../core/trino-main/src/main/java/io/trino/server/ServerMainModule.java#L201) · [coordinator 绑定](../core/trino-main/src/main/java/io/trino/server/CoordinatorModule.java#L171)
- **验收**　E `TestAdaptiveQueryConfig`。空配置启动成功、开关为假、后台客户端与连接数为零；显式映射三项成功；开启后分别缺少 URI 或集群 ID 均配置失败。运行期不可达另由 EN-02 验证。

### CP-01　控制库、不可变包与证据

**前置**　CT-01

- **文件与方法**　修改根 `pom.xml` 注册独立服务，新增 `service/trino-adaptive-control/pom.xml`、服务的 `src/main/resources/db/schema.sql`。新增 S `AdaptiveControlServer.start`、`AdaptiveControlModule.configure`、`AdaptiveControlConfig`、`AdaptiveControlStore` 的事务提交与保留期清理、`LakeEvidenceStore` 的写入与完整性校验。数据库保存登记索引、管理角色、批准、停用、代次指针、成员与回执，湖保存包、反馈和证据。
- **调用位置**　独立进程绑定 `adaptive-control.database-url`、`adaptive-control.lake-uri`、`adaptive-control.model-uri`。生产服务启动须有控制库和湖；模型 URI 仅供离线任务。审批和发布先完成湖写入及校验，然后在控制库事务内比较预期修订或代次、提交引用。凭据由部署绑定，记录配置时脱敏。[现有服务组织](../service/trino-proxy/src/main/java/io/trino/proxy/TrinoProxy.java#L37) · [控制端配置](design.md#L269)
- **验收**　S `TestAdaptiveControlStore`、`TestAdaptiveControlConfig`。分别注入湖写不完整、数据库回滚、相同键重试，验证无正式悬空指针、无重复权威记录。可控时钟分别验证普通明细 30 天、紧凑反馈 90 天、审批证据至批准失效后 1 年；删普通明细后仍能读取有效审批证据。验证配置缺省、显式映射及生产启动约束。

## 阶段 II　语义、发布与审核界面

### SM-01　模板与 Semantic View 绑定

**前置**　CT-01、CP-01

- **文件与方法**　新增 S `SemanticCatalog.resolve(template, view)` 和 `SemanticBindingService` 的登记、修订、撤销方法。记录已解析模板、权威 View ID/修订、源、固定常量、有类型的参数位置与成立条件。
- **调用位置**　权威语义源或已授权的 `/v1/bindings` 操作进入绑定服务；离线提案按绑定读取。修订、撤销使旧绑定及其审批失效，经 PB-01 优先路径传播并逐实例收集安装回执。权威状态不可确认时对后台检查报告不可用。外部 Gravitino/OSI 映射待 B07 实物冻结。[绑定生命周期](design.md#L222)
- **验收**　S `TestSemanticBinding`。登记的日期变化可匹配，业务常量、列类型、源、View 修订变化不可复用旧审批。区分缺绑定、唯一匹配、已识别冲突与权威状态未知。真实样本到位后重放发布、修订、撤销，单列现场结果。

### AP-01　离线候选与专家审批

**前置**　SM-01

- **文件与方法**　新增 S `CandidateReview`、`CandidateReviewService`，实现 `propose(binding, input)`、`compare(request)`、`approve(expert, scope, candidate, evidence)`。
- **调用位置**　离线任务调用获准模型并校验动作目录、已解析对象和类型边界。管理员经审核 API 发起隔离对照，专家基于证据批准。AP-01 用已知证据夹具先验证审批门槛；真实 482 与候选执行由 VA-01 接上同一接口。在线 coordinator 只消费正式包。[审核与隔离对照契约](design.md#L223)
- **验收**　S `TestCandidateReview`。缺获准端点、未知动作或越界条件不能入正式包。缺 482 对照、修订过期、动作未应用、确定性结果有差异均拒绝批准；普通用户不得审批，扩大范围须复核。日志推断的唯一性不能代替专家确认。

### PB-01　发布、优先停用与回执

**前置**　CP-01、AP-01

- **文件与方法**　新增 S `ReleaseControl`、`ReleaseControlService`，实现 `publish`、`disable`、`acknowledge`、`restore`。发布及恢复比较 `expectedGeneration`，停用立即创建有效控制代次。
- **调用位置**　管理员与 LT-01 的排序晋升共用发布校验；EN-02 从后台提交 `InstallReceipt`。控制端只接受匹配 `clusterId`、`coordinatorId`、`incarnation`、`generation` 的回执确认本次生效。按仍有资格服务的登记成员核对。
- **验收**　S `TestReleaseControl`。普通发布与撤销竞争不得覆盖撤销。双实例仅一份回执仍待确认；相同回执幂等，旧进程和旧代次重放无效，回执事务失败仍待确认。实例断联保持待确认，管理员确认退出后才可摘除。[成员与恢复](design.md#L344)

### UI-01　审核 Web 与管理 API

**前置**　AP-01、PB-01

- **文件与方法**　新增 S `ReviewResource`、`ReleaseResource`、`ReviewAccess`；修改 `AdaptiveControlModule.configure` 绑定资源。新增服务内 `src/main/resources/webapp/index.html`、`review.js`，展示原 SQL、候选动作和条件、证据差异、审批历史、代次、回执与在途标记。
- **调用位置**　Web 通过 `/v1/bindings`、`candidates`、`evidence`、`approvals`、`releases`、`disablements`、`receipts` 对应资源调用 SM/AP/PB。读取用 GET，提交用 POST 并携带预期代次或修订；每次操作在服务端验证角色和范围。`feedback` 资源在 FB-01 接入。[HTTP 契约](design.md#L232) · [角色验收脚本](design.md#L383)
- **验收**　S `TestReviewAccess` 和上述浏览器脚本。专家可审阅授权证据和批准历史，缺证据提交失败，正式发布与恢复被拒。管理员发布后能查看正确代次和逐实例回执。普通用户直调同一管理或训练 API 被拒。分别断言 400 格式、401 未认证、403 无权、404 不存在、409 状态冲突、503 存储不可用。身份夹具通过后仍须用实际 LDAP/Kerberos/Ranger 验证。

## 阶段 III　引擎接入、选择与计划改写

### EN-02　本地发布版本与后台同步

**前置**　EN-01、PB-01

- **文件与方法**　修改 `core/trino-main/pom.xml` 引用 P。新增 E `LocalReleases`、`LocalReleaseManager.currentForPlanning/install`、`ReleaseSynchronizer` 的控制检查、取包与回执方法。由 EN-01 模块按总开关组装。
- **调用位置**　后台核对权威状态、协议、动作版本、支持的引擎及包完整性，原子安装后才回执。查询线程只读本地有效快照。485 从 `InternalNode.getNodeIdentifier()`、`getInstanceId()` 分别取得节点与进程标识。首次明确控制检查失败立即停止向新规划提供版本；再次确认权威状态后才恢复消费。[节点身份](../core/trino-main/src/main/java/io/trino/node/InternalNode.java#L63) · [节点实例来源](../core/trino-main/src/main/java/io/trino/server/ServerMainModule.java#L507)
- **验收**　E `TestLocalReleases`。启动无包、坏包、不兼容、首次明确检查失败、重启未同步均返回无有效快照。验证反序到达、回执失败重送、撤销 V1 后同名 V2 未获批不能命中。健康单集群普通发布从权威切换至活跃 coordinator 安装不超过 5 分钟，查询线程对控制服务的远程调用数为 0。

### EN-03　提取已授权的查询上下文

**前置**　CT-01、EN-01

- **文件与方法**　新增 E `QueryContextExtractor.extract(Session, Analysis)`、`ResolvedQuery`。修改 `StatementAnalyzer.analyzeRowFilter/analyzeColumnMask` 和 `Analysis` 的内部记录、读取方法，按每次表引用保存原用户、实际求值身份、解析所用 catalog/schema/path、策略与其已解析依赖。用 `getTableColumnReferences`、`getReferencedTables`、`getResolvedFunction`、`getParameters`、`getType/getCoercion` 及相关会话条件拼出审批所需证据。
- **调用位置**　`SqlQueryExecution` 在调用原生 `analyze` 前保留 `PreparedQuery.getStatement()` 的语句种类，成功返回后才向本次查询提供提取结果。按节点关联表、列、视图链和策略子查询；对同表的不同授权上下文分别记账。若分析或计划期重定向可能引入未能确定开关状态的目标，按对象覆盖不全处理，在语义匹配前退出。[原查询分析调用](../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L272) · [授权上下文与列](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L1252) · [扫描重定向](../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/ApplyTableScanRedirection.java)
- **验收**　E `TestResolvedAdaptiveQuery`。覆盖直接表、嵌套视图、重复引用、策略间接表、定义者与调用者、相同策略文本不同身份、掩码、重载函数及参数强制转换。拒读列须保留原生授权错误；关掉任一间接表即整条原生。单独测试预编译 SELECT、SHOW、EXPLAIN、完整 INSERT/CTAS，后面四类不因重写后含查询而进入业务候选路径。

### RW-01　受限动作解释与候选合法性

**前置**　EN-03

- **文件与方法**　新增 E `ApprovedPlanRewriter.apply(nativeRoot, candidate, context)`、`RewriteContext`；引擎侧隔离调用契约放在 E `ShadowCandidateRunner`，由 VA-01 装配。按步骤在独立候选树解释过滤、投影和预聚合。复用本次规划的 symbol 和节点 ID 分配器。保留连接、分组、排序和策略所需列；预聚合只作用于已批准的连接形态、可分解聚合和类型。
- **调用位置**　RW-02 正式选择与 VA-01 隔离 Runner 共用解释器。比较输出列次序与类型，调用 `PlanSanityChecker.validateIntermediatePlan` 检查依赖、节点 ID、类型和输出。只有整个候选均可承接且校验成功才交回；否则继续使用进入本阶段时的原根。原生授权、取消、优化及执行错误按原路径传播。[原生中间校验](../core/trino-main/src/main/java/io/trino/sql/planner/sanity/PlanSanityChecker.java#L35) · [扫描聚合接受条件](../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushAggregationIntoTableScan.java#L70)
- **验收**　E `TestApprovedPlanRewriter`。SQL 1 在事实侧按 `regionkey` 计数，连接后按名称汇总并保留排序。Q03 的获批夹具在事实侧按连接的日期键、商品键分组，保留连接重数、最终汇总和 TopN。§7.2 重复键/NULL 夹具结果为 `('A',40),('B',NULL)`。动作要求维键唯一而夹具重复、外连接、精度或溢出无保证、非确定性表达式、掩码作用域不清或组合后一步失败，均不得采用候选。[等价边界夹具](design.md#L417)

### RW-02　按一个本地版本选择并接入业务规划

**前置**　EN-02、EN-03、RW-01

- **文件与方法**　新增 E `LocalDecisionMaker.choose`、`AdaptiveQueryOptimizer.optimize`、`SemanticConflictHandler.onConflict`。修改 `PlanOptimizers` 和 `PlanOptimizersFactory` 的内部序列组装入口，使调用者可在扫描重定向前插入一个查询专属优化器，保留原 `getPlanOptimizers()`。在 `SqlQueryExecution.SqlQueryExecutionFactory.createQueryExecution`、`doPlanQuery` 传递本次已授权的上下文。`Analysis` 不存入共享优化器，也不进入公共 SPI。
- **调用位置**　`LogicalPlanner.plan(analysis, stage, ...)` 已在 `stage >= OPTIMIZED` 时遍历列表。由业务入口送入该查询的列表，保留初始校验、后续原生规则与最终校验。按 §4.3 依次判语句和有效快照、全部对象的三级开关、绑定与冲突、审批及适用条件、排序、动作可用性。对已识别冲突记录查询 ID、对象、模板、View 修订和依据再回调；回调失败保留原冲突。整个决策使用同一代次。[业务工厂取列表](../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L886) · [优化器工厂](../core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizersFactory.java#L25) · [规划循环](../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L274) · [决策顺序](design.md#L234)
- **验收**　E `TestAdaptivePlanning`。源未显式开启或任一层关闭时整条原生，与冲突并存时回调 0 次；对象全放行后确认冲突则中断。缺 View、撤销、参数或权限变化、冷启动、排序不可用或选择原生时分别核对原因。获准场景同时断言批准 ID、候选修订、动作出口及原生最终计划。验证 connector 拒绝、部分接受、未保证 TopN 和跨 catalog 最终 JOIN。对真实 SELECT 再核对结果或错误，EXPLAIN 只作辅助。

## 阶段 IV　反馈、隔离验证、停用与学习

### FB-01　决策与完成事件归并

**前置**　CP-01、RW-02

- **文件与方法**　新增 E `ExecutionFeedback.record/completed`、`AdaptiveFeedbackListener.queryCompleted`，S `FeedbackStore.accept`、`FeedbackResource` 的批量写入方法。启用时由 `AdaptiveQueryModule` 注册监听器，控制端由 `AdaptiveControlModule` 绑定 `/v1/feedback`。
- **调用位置**　RW-02 出口记录决策。在 `Server` 调用 `loadEventListeners()` 前通过 `EventListenerManager.addEventListener` 注册。`QueryMonitor` 的正常完成和早期失败分发共用有界本地交接；后台上传，服务端按 `QueryKey` 及记录种类幂等归并。记录排队/规划/执行、源与表、观测到的输入输出和失败，缺失保留未知。[监听器注册](../core/trino-main/src/main/java/io/trino/eventlistener/EventListenerManager.java#L90) · [启动时装载](../core/trino-main/src/main/java/io/trino/server/Server.java#L155) · [早期失败](../core/trino-main/src/main/java/io/trino/event/QueryMonitor.java#L188) · [正常完成](../core/trino-main/src/main/java/io/trino/event/QueryMonitor.java#L267)
- **验收**　E `TestAdaptiveFeedbackHandoff`、S `TestAdaptiveFeedback`。完成先到和重复批次只形成一条相应查询样本；满队列不阻塞分发，丢弃量及崩溃缺口可查，失败和取消可区分。缺字节保留未知；基础 `JdbcPageSource.getCompletedBytes()` 的零值不能当作远端网络测量。审批、撤销、安装回执独立持久化。[JDBC 页源计量](../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L263)

### VA-01　管理员隔离重放与 482 对照

**前置**　AP-01、RW-02、FB-01

- **文件与方法**　新增 S `ShadowComparisonService`，接入 `CandidateReviewService.compare`；在隔离验收 Runner 中实现 `ShadowCandidateRunner.evaluate(authorizedRequest, proposedCandidate)`，T 新增 `IsolatedShadowCandidateRunner`。接口按 §4.2 描述引擎侧隔离执行，控制服务通过隔离请求和证据交互。
- **调用位置**　管理员发起且每个源的 `explorationAllowed` 都为真，方可启动任一侧执行。纯开源 482 以原用户运行原 SQL；隔离研发实例在同快照、同权限下原生分析，再显式把待审候选交 RW-01。记录实际候选 ID/修订、动作、计划、类型与结果。业务 coordinator 不注册隔离执行入口。[隔离执行契约](design.md#L230)
- **验收**　S `TestShadowAccess`、T `TestAdaptiveShadowComparison`。普通用户或任一源未准探索时，两侧执行次数均为 0。比较类型、NULL、重复行、受限用户掩码结果；有确定顺序时逐行比较，否则比较多重集。动作未应用、降级原生或执行失败均不能批准，即使两次结果相同。并发业务请求只使用正式代次；并列或非确定结果单独核对。

### ST-01　停用、在途标记与人工恢复

**前置**　PB-01、EN-02、FB-01、VA-01

- **文件与方法**　新增 E `InFlightAdaptiveDecisions` 的登记、按范围标记及终态移除方法，S `AdaptiveStopService` 的停用、回执状态查询及人工恢复方法。修改 `LocalReleaseManager.install`、RW-02 候选交回处和 `SqlQueryExecution` 终态监听，使用同一套在途登记顺序。
- **调用位置**　交回候选前登记 `QueryKey`、代次、模板、源组合和候选修订。停用安装先完成则按新代次重新判定；旧决策先登记则进入受影响清单。关闭此竞态后才可回执。查询终态移出活跃集，管理员仍可核对停用时标记的查询。脱离可丢样的反馈队列，管理员决定是否取消或重跑。[终态监听](../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L229) · [切换顺序](design.md#L252)
- **验收**　S `TestAdaptiveStop`、E `TestInFlightAdaptiveDecisions`。同快照、同权限的确定性可复现差异停用该改写修订的全部批准范围；连续回退仅停涉事模板和源组合。用并发夹具逐条核对切换前后选择、在途清单和回执。回执后无新命中，缺回执仍待确认；重启、迟到普通包及通信恢复不能解除这两类停用。人工恢复须可追溯到人和新代次。

### LT-01　配对学习与条件式排序发布

**前置**　PB-01、VA-01、ST-01

- **文件与方法**　新增 S `OfflineLearning`、`RankingPromotionService`，实现 `rank(group, samples)`、`publishIfEligible(proposal, policy)`。比较组包含模板、View 修订、源表、参数范围、权限与会话、拓扑、环境及候选版本，保留样本与统计证据。
- **调用位置**　离线任务读取可比候选与原生配对数据，计算 p50 差值、波动、尾部、失败及缺口。晋升前重读当前代次、批准范围、停用状态，走 PB-01 发布；冷启动样本仅由获准隔离重放取得。
- **验收**　S `TestRankingPromotion`。无生产判据、配对数不足、条件不可比或改善不可复现时均不发布；在预设测试门槛内只允许已有获批成员之间调整排序。撤销与发布竞争时旧提案失败；新增动作或扩大范围须重新审批。普通用户不能访问训练。测试门槛只在夹具内有效。[晋升条件](design.md#L258)

## 阶段 V　原型、版本认证与现场验收

### QA-01　本地直连、开关与故障集成

**前置**　UI-01、RW-02、LT-01、ST-01

- **文件与方法**　新增 T `TestAdaptiveQueryRunner`，以 `testDisabledDirectQueries` 和 `testApprovedJoin` 覆盖关闭与命中，按 §7.2 另设冲突、权限、控制失效及停用恢复用例。使用现有 `TpchQueryRunner.builder()` 建立 `tpch.tiny`，另起无控制服务的关闭配置实例并从直连客户端提交。[Runner 入口](../testing/trino-tests/src/test/java/io/trino/tests/tpch/TpchQueryRunner.java#L32) · [三条 SQL 与全部夹具](design.md#L385)
- **调用位置**　相同构建、用户、JDK、插件和原生设置下，分别调用关闭、开启的业务入口。将查询 ID 关联决策、动作出口、最终计划及实际结果。用完整 INSERT/CTAS 验证原生路径。
- **验收**　SQL 1 按序返回 `(AFRICA,5)`、`(AMERICA,5)`、`(ASIA,5)`、`(EUROPE,5)`、`(MIDDLE EAST,5)`；SQL 2 返回 `(5,35)`；SQL 3 返回 `(24,1),(23,2),(22,3)`。对 `nationkey BETWEEN 0 AND 4` 的受限用户，SQL 2 返回 `(0,NULL)`。关闭时三次 CLI 退出码均为 0，无新增选择、连接、回执或反馈。开启时分别核对批准 ID、缺 View、关表优先于冲突、冲突中断无结果行、控制故障零远程调用、V1 撤销与 V2 未批、隔离候选及在途停用。原有八类回归全部通过。

### CV-01　482、483、484 及开发基线认证

**前置**　QA-01

- **文件与方法**　在各自版本分支移植 EN-01/02/03、RW-01/02、FB-01、ST-01 所列 E 文件及 coordinator 接线，复用 E/S/T 契约测试。逐版核对 `SqlQueryExecution.doPlanQuery`、`LogicalPlanner.plan`、`PlanOptimizers` 组装、分析器证据和进程标识。协议共用稳定值类型，各版自行适配引擎对象。
- **调用位置**　按对应 tag 构建并用该版业务入口验证，滚动升级时各实例重验协议、动作和当前停用代次。源码核对可用 `git show 482:core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizers.java`，替换 tag 复核中间版。482 的谓词规则直接入组，485 通过 `PushPredicateIntoTableScan.rules()` 入组；482 的 `InternalNode` 也没有 485 的 `getInstanceId()`。移植时须提供该进程的独立标识，不能只用稳定节点 ID。[485 谓词规则](../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushPredicateIntoTableScan.java#L92) · [认证要求](design.md#L350)
- **验收**　每版构建成功并通过 `TestResolvedAdaptiveQuery`、`TestAdaptivePlanning`、`TestLocalReleases`、`TestAdaptiveStop`、`TestInFlightAdaptiveDecisions` 及行列权限回归。不兼容包使实例继续提供原生查询，旧进程回执不能代替新实例确认；降级或回滚保留当前停用范围。纯开源 482 单独作为结果对照。482 **适配版**与 485 **开发基线适配版**分别执行完整五源契约及 QA-02 代表性验收，483、484 逐版执行规划、权限、发布、停用与降级契约。

### QA-02　五源三组实验与容量验证

**前置**　CV-01

- **文件与方法**　新增 T `TestAdaptiveBenchmarkEvidence`，用 `testPairedRuns` 验证三组输入清单、命中凭证和计时条件，用 `testNetworkAttribution` 区分可归属与未知流量。复用 `testing/trino-benchmark-queries/src/main/resources/sql/trino/tpcds/q03.sql`；现场以批准的 catalog/schema 实例化 SQL。工程团队提名、负责人批准后，冻结模板、事实/维表布局、快照、参数、View、重复次数及采样条件。[五源实验步骤](design.md#L419)
- **调用位置**　在同一数据、权限、参数、并发、缓存和拓扑条件下，交错执行纯开源 482、同一研发构建关闭、同一研发构建开启三组。从提交计时至结果返回，记录排队和规划；按实际 connector、驱动、源端请求或文件/分区读取、返回行数或字节、Trino 剩余算子和实验端点关联证据。
- **验收**　合计覆盖 Hive、Iceberg、Doris、MySQL、StarRocks 及同机房、跨机房。至少一条登记的跨源查询实际命中批准候选，逐模板/拓扑验证结果类型、行数、行值等价，研发开关的端到端 p50 改善可复现且搬运减少。另报 482 至研发关闭的差异、波动、尾部、超时与失败分母。两侧下推后由 Trino 最终 JOIN 可以达标；无法归属的跨机房字节标“未验证”，单列 Trino 内部交换字节。另做每分钟 10,000 次提交、约 10,000 在途的容量实验，报告吞吐、源负载、可取得的费用指标、安装尾延迟、反馈积压与丢失。

## 待裁决与现场材料

| 裁决时点 | 责任方与需要的决定或实物 | 影响 |
|---|---|---|
| 各新模块声明三方直接依赖前 | 负责人逐行确认 §4.6 记载的制品、版本、用途和作用域，涉及 PostgreSQL JDBC、Airlift、Jakarta REST、JUnit、AssertJ、配置测试库。HDFS 客户端取决于实际湖协议。未列出的 SDK 或前端包须另提具体制品。 | CT-01、CP-01、UI-01 及测试。仓库托管版本和引入新模块的批准分别记录。[逐项清单](design.md#L297) |
| B07 语义接口冻结前 | 元数据负责人提供 Gravitino 1.3.1 / OSI 0.1.1 对应的一份真实业务 View、稳定 ID、修订语义，以及权威发布、修订和撤销示例；项目负责人确认映射。 | SM-01、QA-02 真实绑定。技术 View 和合成样本不能替代现场契约。 |
| 数据与控制服务联调前 | 数据平台提供 PostgreSQL 部署版本、HDFS/Ozone URI、协议、位置分工、凭据来源、容量及备份恢复演练。Trino 团队和数据平台分别指定值守人；取得峰值样本后再裁决额外消息系统。 | CP-01、PB-01、FB-01、ST-01 持久化、值守与容量实测。 |
| 审核角色与重放联调前 | 身份与安全负责人提供 LDAP 专家/管理员组、Kerberos、Ranger 入口、同一受限用户与行列策略样本，确认隔离 Runner 如何取得原用户有效权限。平台管理员提供可接收 SQL/schema/样本的模型端点、版本、预算及凭据。 | UI-01、EN-03、AP-01、VA-01、QA-01。真实身份覆盖与测试夹具分别登记。 |
| 首次自动晋升、连续回退停用前 | B16 由项目负责人和学习负责人在取得配对样本后确定最少样本、重复试验及波动界限。另由项目负责人基于同模板、同拓扑基线决定回退幅度、连续次数、观察窗口。 | LT-01、ST-01。空阈值不能触发自动操作，已确认的错误结果仍按独立准则停用。 |
| 五源现场实验前 | 工程团队与各源负责人提交模板、catalog/表/快照、机房布局及实际加载的插件/驱动，经负责人批准冻结。Doris、StarRocks 已指定 MySQL Connector/J 26.7.0，仍需核实各实例的 Trino 插件。原生 485 POM 为 26.10.0，482 为 9.7.0；研发开/关使用相同驱动。网络团队提交方向、窗口和按实验连接或端点归属的样例。 | CV-01、QA-02。Q03 仍是候选，现场独立收益和跨机房流量尚未验证。[驱动口径](design.md#L301) |
| 正式版本认证及收益签字前 | 项目负责人独立复跑原八类 122 项并登记结果，工程团队预登记各组重复次数与条件，Docker 服务可用时复验全量构建。 | CV-01、QA-02。[风险登记与确认节点](design.md#L455) |

## 证据与复验

**2026-12-01 已核实**　上文两版原生计划和参数检查验证了输入计划形态与类型。485 对现有 `TestEventListenerBasic` 运行 6 项，**6 通过、0 失败、0 错误、0 跳过**。可在已构建依赖的仓库使用以下命令复验，报告位于 `testing/trino-tests/target/surefire-reports/TEST-io.trino.execution.TestEventListenerBasic.xml`。[已有业务查询夹具](../testing/trino-tests/src/test/java/io/trino/execution/TestEventListenerBasic.java#L539)

```sh
./mvnw -o -B -ntp -pl testing/trino-tests \
  '-Dtest=TestEventListenerBasic#testReferencedTablesWithViews+testReferencedTablesWithNestedView+testReferencedTablesWithRowFilter+testReferencedTablesWithRowFilterAndView+testReferencedTablesWithColumnMask+testReferencedTablesWithViewsAndRedirection' \
  -Dsurefire.runOrder.random.seed=485 test
```

**基线记录**　原报告记载核心构建 47 个模块成功，八类 122 项通过，全量构建在 `trino-docs:run-sphinx` 遇 Docker 服务不可达。122 项是既有基线结果，本次核实的 6 项单独计数。原参数、八类类名和复跑命令见设计 §7.3。[基线记录与命令](design.md#L419)

**实施后的验收**　按所属模块及上列测试类运行，例如 `./mvnw test -pl core/trino-main -Dtest=TestApprovedPlanRewriter,TestAdaptivePlanning`。规划项分别留存原生计划、候选命中与未命中、合法性校验、原身份运行结果。本文未将拟新增套件、483/484 运行认证、真实身份与湖存储联调、五源性能或容量实验登记为通过。
