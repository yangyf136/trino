# Trino 485 智能自适应查询优化设计

## 0. 文档定位

本文档是本次 Trino 485 深度改造的唯一权威设计来源。
后续实现阶段中，任何与本文档不一致的行为都是缺陷——要么改实现，要么先经过我批准后修订本文档。
实现者（包括你自己）不得基于会话记忆或个人理解偏离本文档。

## 1. 选定方案复述

**控制服务负责把可用的语义、批准条件和学习结果发布出去；Trino coordinator 负责在本地判断当前查询能否重写、采用哪个候选。** JDBC、BI 和 ETL 保留直连 Trino 的方式。开发基线是本地 `485-SNAPSHOT@17328825f46`，最低兼容版本和生产对照是开源 Trino 482。[方案 B 评审稿](/Users/yangyf/Documents/Codex/trino/docs/design/adaptive-query-optimization.md:80)

### 1. 从语义登记到候选放行

业务专家显式登记查询模板、Semantic View 及版本、数据源组合、可变化的参数和改写成立条件。控制服务的离线任务调用获准的模型服务，在已实现的过滤、投影、预聚合等动作范围内提出单步或组合改写。新增底层动作仍需升级 Trino 适配器。

专家通过专用 Web 界面查看原 SQL、候选改写、适用条件，以及同一份数据上原生 482 与候选的结果对照。验证覆盖相关的空值、重复行、类型精度和权限边界。批准后，仅可在**同一模板、相同 View 版本、相同源且条件仍成立**时复用。权限、会话语义或 connector 能力发生相关变化且无法确认仍符合条件时，走原生计划并等待复核。日志中学到的规律可以参与成本排序；涉及结果正确性的推断仍需专家确认。

### 2. 一条业务查询怎样执行

Trino 沿用现有 SQL 语法和原用户身份分析，在 **analyzer / planner** 取得已解析的引用对象和权限信息，主要内核改造位于 **coordinator 的逻辑计划优化阶段**。

检查顺序已经确定：**先看对象开关，再做新增语义匹配。** 只有显式开启的源参与优化，库和表继承源配置。任一涉及对象明确关闭时，整条查询直接走原生计划。进入语义匹配后，缺少登记的 View 则走原生；已识别出语义歧义或与原 SQL 冲突则中断、记录原因并提供处理回调。原生 SQL 分析错误和 Ranger 授权错误保留原有处理。

通过检查后，coordinator 使用同一份本地发布版本选择已批准候选，改写逻辑计划，再交给原生优化器和 connector 协商下推。connector 只接受部分计算时，Trino 完成剩余计算。**两侧先过滤或聚合，最终由 Trino 做 JOIN，可以通过首期验收。**

首期面向独立提交或提取出来验收的只读 `SELECT`。完整 `INSERT`、`CTAS` 走原生。连接顺序、连接分布和并行度继续由原生优化器决定。首期利用反馈改善**下一次相似查询**；执行中重新规划、UDF、跨模板复用、近似结果和数据集替代保留在后续阶段。

### 3. 学习、存储与自动发布

PostgreSQL 保存审批、控制状态、版本和回执。湖存储保存执行反馈、对照证据和不可变发布包。紧凑反馈保留 **90 天**，详细计划和对照明细保留 **30 天**，审批证据保留至批准失效后 **1 年**。普通学习样本允许可计量地丢失，并须标出缺口；正式审批、撤销和发布回执必须持久化后才算完成。Trino 团队负责控制服务和引擎适配器，数据平台负责数据库、湖存储及备份，双方分别指定值守人。

首期从零积累数据，按模板、源组合、参数范围和拓扑比较已批准候选与原生执行。冷启动或缺少可比样本时采用原生计划。**探索仅在获准数据源上进行管理员影子验证或隔离重放**，业务请求使用当前正式版本。达到 B16 条件后，新的排序版本可自动进入正式发布流程，coordinator 后台拉取、校验并原子安装。每条查询的规划只使用一个一致版本。

### 4. 故障、停用与恢复

- **控制状态首次明确检查失败**，该实例立即对新规划停用新增优化。重新确认有效状态后，才可继续使用有效发布版本。
- **同快照、同权限、确定性结果出现可复现差异**，即可确认错误结果，停用涉事改写在全部批准范围内的使用。业务口径争议交给专家判定。连续性能回退则只停用受影响的模板与源组合，幅度、次数和观察窗口在取得基线后裁决。
- 登记在册且仍有服务资格的 coordinator 必须回执。断联实例保持待确认，直到管理员确认其已退出服务并移除。已使用涉事改写的在途查询会被标识，由管理员决定取消或重跑。**错误结果或性能回退导致的停用均须人工确认恢复。**

评审稿中关于控制服务运维、版本切换、撤销、断网及 coordinator 重启一致性的风险，后续风险章节仍逐字保留。5 分钟目标和运维分工属于已作出的裁决，不能代替一致性验证。[风险原文](/Users/yangyf/Documents/Codex/trino/docs/design/adaptive-query-optimization.md:90)

### 5. 怎样验收独立收益

开发完成、实际五源环境选定后，由工程团队提名代表性 TPC-DS 模板和布局，**经你批准后冻结**。Q03 是首个待考察的候选。用例合计覆盖五源、同机房与跨机房两种拓扑，并为部分查询登记 Semantic View、实际启用重写。

在相同数据、参数、权限、并发及缓存条件下，按模板和拓扑预先登记重复次数，交错运行**纯开源 482、研发版关闭优化、研发版开启优化**三组。以端到端 p50 的可复现改善为首要指标，同时报告波动范围、尾部耗时、超时率、源端返回量，以及可按实验连接或端点归属的跨机房流量。每分钟 10,000 个任务、约 10,000 个在途任务用于容量评估和负载测试。482 与开发基线完成五源契约及代表性验收，中间目标版本逐版构建并执行规划、权限、发布和降级契约测试。

## 2. 目标与 Non-goals

本节按[研发需求](requirements.md)的原有主题列出首期目标。方括号中的改动 ID 对应第 5 节的交付记录，第 7 节给出测试位置和实验口径。

| 需求出处 | 首期目标 | 验证方式 |
|---|---|---|
| 目标与业务背景、首期验收 2–4 | 在结果等价的前提下，新增重写独立缩短取得结果的时间，减少源端返回量及跨机房传输。优先处理下推不足，其次利用已有统计观察估计偏差。 | [QA-02] 在固定快照上交错运行三组，对比开与关的 p50、源端请求、扫描、返回量及可归属链路流量；计划中出现聚合仅是中间证据。 |
| 目标与业务背景 | 指标优先级依次为单查询耗时、集群吞吐、源负载、费用。首指标为端到端 p50，另报告尾部和超时失败率。 | [QA-02] 按模板和拓扑报告各组耗时、排队和规划、吞吐、可取得的源负载及资源成本；披露缺测项目。 |
| 目标与业务背景、工程约束 | 面向直连的探索查询、报表和 ETL 只读部分；现网三者约 1∶1∶1，跨源超过 90%，模板重复约 70%–80%，短交互和长批处理各约一半。 | [QA-01] 覆盖直连和写语句原生路径；[QA-02] 分层报告短、长查询，在单生产集群默认流水线情形评估约 10,000 次提交/分钟与约 10,000 个在途任务。该规模用于容量实验。 |
| 首期查询理解与重写 | 专家显式登记模板与有版本的 Semantic View。覆盖所选只读 SELECT 的过滤、投影、连接、聚合、排序及行数限制。 | [SM-01] 核对真实元数据定义及修订；[RW-01]、[QA-02] 对照 Q03 等经批准用例的结果、动作、剩余计算。 |
| 首期查询理解与重写，查询情形 | 缺 View 走原生；已进入匹配并识别语义冲突则中断、记录并通知预留回调；有 View 且通过条件才可使用获批候选。 | [RW-02] 对同一 SQL 切换绑定及开关，核对结果、错误原因、回调和候选 ID。 |
| 首期查询理解与重写，候选与复用 | 离线模型可以排序或提出已实现动作的新组合。业务使用前须由专家审核同快照 482 对照、空值、重复及类型边界；仅同模板、View 版本、数据源及适用条件内复用。 | [AP-01]、[VA-01] 验证证据缺失不能批准；变更参数、权限、绑定版本、源或约束，核对重用与失效。日志推断的唯一性单独测试。 |
| 执行反馈与运行控制，跨查询学习 | 从零积累计划和执行样本，按源、表和模板改善下一次选择。冷启动、无可比样本或本地决策所需模型不可用时使用原生。 | [FB-01]、[LT-01] 按键归并完成事件，输入已配对与不完整样本，断言排序发布范围及下一条查询的选择。 |
| 执行反馈与运行控制，启停与探索 | 源、库、表三级开关；任一涉及对象显式关闭即整条原生。探索另由各源授权，仅管理员可作影子验证或隔离重放。 | [RW-02]、[VA-01] 覆盖直接表、视图间接表、混合开关及多源仅一源准许探索。 |
| 执行反馈与运行控制，停用与恢复 | 错误结果停用改写全部批准范围；连续回退停用受影响模板与源组合；追踪在途查询，人工恢复。 | [ST-01] 注入可复现错误和连续回退，核对作用域、回执、在途标记以及恢复人。 |
| 执行反馈与运行控制，授权与训练 | 原用户 Ranger 授权、行过滤、列掩码继续生效；管理员可跨租户使用历史、统计及缓存训练，普通用户可受益，训练过程仅管理员可见。 | [UI-01]、[VA-01]、[LT-01] 用普通用户、受限用户、专家及管理员分别检验授权、对照数据和训练可见性。 |
| 首期验收 1–5 | 五源代表性事实表/维表布局、同机房和跨机房；部分跨源 TPC-DS 有真实 View 且实际触发重写。 | [QA-02] 由负责人在选定实际环境后批准并冻结清单；逐例关联三组结果、实际下推与 B19 流量记录。 |
| 工程约束与后续事项 | 基于本 fork 的 485 开发，从 482 起兼容，支持独立启停、降级、平滑升级，保留长期维护和向上游贡献的边界。12 个月先交付研究原型。 | [EN-01]、[CV-01] 以原生分支、控制协议契约及分版本认证检查。阶段依赖见第 5 节，排期风险见第 8 节。 |
| 工程约束与后续事项 | 首期使用已有 connector 统计、执行反馈和 CPU；允许离线向获准模型发送查询文本、schema 和数据样本。规划计入总耗时，首期未设独立资源门槛。 | [AP-01]、[FB-01]、[QA-02] 验证模型调用位于离线任务，报告缺失统计、规划时间及训练资源。具体信号缺口进入第 8 节。 |

**Non-goals。** 方案 A 的内核审批、训练和发布，方案 C 的逐查询远程排序，以及强制 SQL 网关均在选定架构之外。用户继续通过原有客户端提交 SQL。首期排除无 View 的新增重写、UDF、完整 INSERT/CTAS 优化、在真实用户请求上探索、强制跨 catalog 整项 JOIN 下推、执行中重规划、自动取消或自动重跑。连接顺序、分布与并行度沿用原生选择。

跨模板审批、跨源或跨表迁移经验、计划固定、源过载停用、近似结果、新鲜度放宽、明细与副本或物化结果替代、多租户部署治理另行讨论。复杂 SQL 可通过新增经评审的底层动作扩展；候选描述不能自行引入新算子或改变业务口径。

## 3. 架构插入点

本节的源码依据均定位到本地 `485-SNAPSHOT@17328825f46`。第 1 节逐字引文中的机制说明由下表定级。第 4–7 节标作“拟新增”的签名、测试、路径及协议均为设计约定。482 或中间版本的同名类不能直接沿用 485 的结论。

| 环节 | 本仓库事实与证据 | 方案 B 的介入方式和理由 |
|---|---|---|
| 解析、分析、授权 | [确定] `Analyzer.analyze` 分析重写后的语句并按授权上下文调用 `checkCanSelectFromColumns`。`Analysis` 分别保留表列引用、行过滤、列掩码及含授权、直接引用标志、引用链的表信息。[Analyzer](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analyzer.java#L91) · [Analysis](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L1252) · [引用表构造](../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L1349) | 保持原语法和用户身份，分析成功后提取本次查询的已解析对象、类型和适用条件。Parser 无法从 SQL 文本单独还原这些信息；在优化后的扫描上再取对象会遗漏已被消去的引用。 |
| 初始逻辑计划 | [确定] `RelationPlanner` 在表规划中先调用 `addRowFilters`、再调用 `addColumnMasks`。`LogicalPlanner.plan(Analysis, Stage, boolean)` 调用 `planStatement`、校验初始计划，到优化阶段才遍历优化器，最后按 stage 执行最终校验。[行过滤与列掩码](../core/trino-main/src/main/java/io/trino/sql/planner/RelationPlanner.java#L413) · [LogicalPlanner](../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L256) | 在已分析、具备原生权限表达式的逻辑树上工作。读语义、开关、候选仅一次快照。保留原生根节点，以便候选不适用时直接继续原流程。只在原生请求优化的 stage 启动新增阶段。 |
| 计划改写与下推 | [确定] 普通 `PlanOptimizer.Context` 提供 session、分配器、统计等，没有完整 `Analysis`。`PlanOptimizers` 组装扫描下推规则，后续还有原生部分聚合穿过 JOIN 的规则。[上下文](../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/PlanOptimizer.java#L31) · [扫描下推](../core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizers.java#L643) · [部分聚合](../core/trino-main/src/main/java/io/trino/sql/planner/PlanOptimizers.java#L1029) | 查询级上下文由 planner 显式传给本地适配器。候选必须在后续仍可做原生下推的位置产生。[待核实] 485 首选在初始合法性校验之后、适用的原生扫描下推之前插入；是否需要等符号和表达式归一化后再执行，按实际计划匹配及 482/485 测试固定到 change-map。 |
| Connector 协商 | [确定] `ConnectorMetadata` 有可选的过滤、投影、聚合、JOIN、TopN 应用方法；原生 `MetadataManager.applyJoin` 在两侧 catalog handle 不同时返回空。[ConnectorMetadata](../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L1449) · [跨 catalog 边界](../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L2172) | 改写产生等价的原生算子树，由各 connector 协商可执行部分。未接受的谓词、投影、聚合或未保证的全局排序/限制保留在 Trino。Hive/Iceberg 的文件或分区裁剪、JDBC 源端计算分别取证。单个 connector 不能完成跨源权限和模板判定。 |
| 执行与反馈 | [确定] `QueryMonitor.queryCompletedEvent` 构造完成事件，`EventListenerManager` 在分发循环中调用监听器。SPI 允许注册事件监听器，未提供注册通用逻辑计划优化器的入口。[QueryMonitor](../core/trino-main/src/main/java/io/trino/event/QueryMonitor.java#L267) · [事件分发](../core/trino-main/src/main/java/io/trino/eventlistener/EventListenerManager.java#L152) · [Plugin](../core/trino-spi/src/main/java/io/trino/spi/Plugin.java#L37) | 在 coordinator 内记录查询级决策，用现有完成事件补齐结果，回调只做有界的本地交接。调度及 worker 沿用原生执行路径。完成事件可指导下一次查询，无法承担本次规划改写。 |

[确定] 485 的业务查询入口 `SqlQueryExecution.doPlanQuery` 将分析结果交给 `LogicalPlanner.plan`，之后才将计划分片。482 标签的 `LogicalPlanner.plan` 同样遍历优化器，`MetadataManager.applyJoin` 同样检查 catalog；可用 `git show 482:core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java` 和 `git show 482:core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java` 在本仓库核对。[485 业务入口](../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L491)

[待核实] 各版本对视图展开、安全策略内间接引用、参数类型、connector 能力与候选动作的完整可观测性，须通过对应适配器夹具复核。无法建立完整适用条件时保留原生路径。仅对 EXPLAIN 的断言还须以业务查询入口复验。

## 4. 核心设计与接口契约

### 4.1 已批准的选项及环境答复

以下引文保留项目负责人的最终答复。表中摘录每道题所选的原选项及其紧随说明。B08 的“相同角色分工”指专家批准正确性、平台管理员发布、停用及恢复；B10 的五分钟仅适用于健康单集群的普通发布。

> B08、B10、B16选择②，其余均选择①；
>
> Gravitino和OSI均为目前社区发布的最新版本；
>
> Doris、StarRocks 的 connector 和驱动是MySQL Connector/J，版本是 26.7.0；
>
> 五源的catalog与机房布局暂时无法确定，要按照开发完成后选定的实际环境为准；
>
> 可用的湖存储位置暂时不确定，但是计划使用HDFS和Ozone存储；
>
> 用户管理使用LDAP，授权管理使用Ranger，身份认证使用Kerberos，由于系统还未开发，现在均无入口。

| 决策 | 原问题 | 选定原文 |
|---|---|---|
| B01 | **首批验收 SQL 和五源布局由谁定？** | **① 工程团队据实际表布局提名，你批准后冻结。** 以 Q03 作首个候选，并补足覆盖五源、两种拓扑的代表性模板。需要一轮计划勘查，但能排除 485 已经执行同样下推的用例。 |
| B02 | **首版允许模型提出多复杂的改写？** | **① 限于已实现动作的单步或组合，例如过滤、投影、预聚合。** 能验证“模型提出新组合”，也能逐项审核动作和类型前提。 |
| B03 | **ETL 的“只读查询部分”是否要求在写语句内部启用？** | **① 只对独立提交或提取出来验收的 SELECT 启用；完整 INSERT/CTAS 走原生。** 最贴近已定只读边界。 |
| B04 | **新接入对象没有显式开关时，默认如何处理？** | **① 仅显式开启的源参与，库和表继承源配置，任何一级显式关闭仍整条走原生。** 首批效果可归属到已知用例。 |
| B05 | **对象关闭与业务语义冲突的检查谁优先？** | **① 先检查对象开关；整条已退出新增优化，就不启动新增语义匹配；进入匹配后已识别冲突必须中断。** “关闭即原生”容易验证。 |
| B06 | **权限或执行条件变化后，原审批如何复用？** | **① 严格按审批时声明的条件匹配。** 相关行过滤、列掩码、会话语义或 connector 能力变化且无法证明仍符合条件时，走原生并等待复核。证据最清晰，复核次数较多。 |
| B07 | **语义发布契约何时冻结？** | **① 由元数据负责人在接口冻结前提供真实样本、Gravitino/OSI 版本和发布、修订、撤销入口，再定适配契约。** 可以避免把技术 View 当业务 Semantic View。 |
| B08 | **专家如何操作，谁有发布和撤销权限？** | **② 相同角色分工，首期另交付专用审核 Web 界面。** 便于查看结果差异与审批历史，增加前端和身份集成工期。 |
| B09 | **谁负责控制服务、PostgreSQL、湖存储和故障值守？** | **① Trino 团队负责控制服务与适配器，数据平台负责数据库、湖存储及其备份，双方各指定值守人。** 贴近组件职责，但需跨团队协调。 |
| B10 | **正常发布要多快可用？** | **② 5 分钟内。** 成本更低，业务更新等待更长。 |
| B11 | **谁有权把断联的 coordinator 从“必须回执”的集合中移除？** | **① 以登记的、仍有服务资格的 coordinator 为准；断联保持待确认，管理员确认实例已退出服务后才能移除。** 适合当前单集群，代价是故障时可能长期显示待确认。 |
| B12 | **怎样判定本地控制状态已未知？** | **① 独立控制检查首次明确失败，实例即对新规划停用新增优化，重新确认有效状态后恢复使用。** 行为简单，网络抖动会造成较多原生降级。 |
| B13 | **上线后保留多少反馈和审批证据？** | **① 紧凑反馈 90 天，详细计划和对照明细 30 天，审批证据保留至批准失效后 1 年。** 能覆盖跨月报表，容量可估。 |
| B14 | **反馈异步上传遇到满队列或进程崩溃时，允许损失什么？** | **① 普通学习样本允许可计量丢失并标记缺口；用于正式审批、撤销及发布回执的记录必须持久化后才算完成。** 查询链路负担较小，学习覆盖率会波动。 |
| B15 | **首期由谁运行候选生成模型？** | **① 控制服务的离线任务调用已获准的模型服务，结果进入审核队列。** 能验收完整的生成到批准流程，需要模型端点和调用预算。 |
| B16 | **只调整已批准候选之间的排序，需要谁放行？** | **② 满足双方约定的最小样本和可复现改善条件后自动发布排序版本。** 迭代更快，但须交付自动发布证据和回归验证。任何新增动作或扩大正确性适用范围仍须专家审批。 |
| B17 | **低峰探索能否改变真实用户收到的执行结果所用的计划？** | **① 首期仅在获准数据源上进行管理员影子验证或隔离重放，线上用户仍使用当前正式版本。** 样本获取较慢，但便于公平配对。 |
| B18 | **谁可以宣布“错误结果已确认”，从而触发全批准范围停用？** | **① 同数据快照、同权限、确定性结果的自动对照发现可复现差异，即视为已确认；业务口径争议交给专家。** 已有明确证据时可以及时停用。 |
| B19 | **跨机房收益采用哪种主要取证方式？** | **① 采用能按实验连接或端点归属的网络流量记录。** 能直接核对跨机房字节，需要网络团队提供采集和归属能力。 |
| B20 | **怎样认定 p50 改善可复现？** | **① 按模板和拓扑分组，交错执行三组对照，预先登记重复次数，报告每组 p50、差值及波动范围。** 可定位收益或回退，试验时间较长。 |
| B21 | **“从 482 起兼容”需要怎样的发布认证？** | **① 482 和开发基线做完整五源契约与代表性验收，中间目标版本逐版构建并执行规划、权限、发布与降级契约测试。** 能发现中间版本破坏，成本低于每版完整性能复测。 |
| B22 | **每分钟 10,000 个任务、约 10,000 在途任务在首期属于哪类指标？** | **① 作为容量输入和负载测试情形，业务收益仍按代表性 TPC-DS 及三组对照验收。** 与现有需求表述直接对应。 |

### 4.2 模块、数据与 Java 契约

拟新增的独立服务位于 `service/trino-adaptive-control`。跨模块的版本化数据契约位于 `lib/trino-adaptive-protocol`。两者仅交换稳定标识、类型描述、条件、批准记录、版本和证据。各版 `Analysis`、`PlanNode`、symbol、connector handle 仅由本版 coordinator 的 `core/trino-main` 适配。下列为签名草案，形参及返回值是 change-map 的锚点。

```java
// lib/trino-adaptive-protocol：协议值对象；不序列化引擎节点。
record ObjectRef(String catalog, String schema, String name) {}
record QueryKey(String clusterId, String queryId) {}
record TemplateRef(int formatVersion, String templateId) {}
record ViewRef(String viewId, String revision) {}
record ApprovalScope(TemplateRef template, ViewRef view, Set<ObjectRef> objects,
        List<Condition> conditions) {}
record Candidate(String id, String revision, List<RewriteAction> steps) {}
record Approval(String id, ApprovalScope scope, Candidate candidate, EvidenceRef evidence) {}
record Release(long generation, String protocolVersion, Set<String> supportedAdapters,
        List<Binding> bindings, List<Approval> approvals, ObjectPolicy switches,
        Ranking ranking, Set<Disablement> disabled) {}
record InstallReceipt(String clusterId, String coordinatorId, String incarnation,
        long generation) {}
record CandidateRef(String id, String revision) {}
sealed interface Disablement permits WrongResult, RepeatedRegression {}
record WrongResult(CandidateRef rewrite) implements Disablement {}
record RepeatedRegression(TemplateRef template, Set<String> sourceCatalogs)
        implements Disablement {}
record PlanningDecision(QueryKey query, OptionalLong generation, Outcome outcome,
        Optional<String> approvalId, Optional<String> candidateId, String reason) {}
```

`Condition` 描述有类型的参数范围、固定业务常量、权限及会话条件、源能力和经专家确认的约束。`Binding` 关联已解析模板、View 修订及适用源；未登记、唯一匹配、已识别歧义/冲突是不同结果。`RewriteAction` 是有版本的匹配形态、目标子树、受支持动作及类型前提。稳定 ID 不依赖计划 JSON、节点编号和 SQL 排版。解析标识符、函数重载、输入/输出类型及固定业务条件须一致；只有显式登记为参数的位置可以变化。对象范围包含条件涉及的表，源组合及确定性信息由审批范围给出。

`Outcome` 区分原生、应用候选、语义冲突。`PlanningDecision` 用于已进入新增管理路径的决策；未取得版本时通过可缺省的版本上下文记录降级原因。正式应用候选时，完整审计键为发布代次、批准 ID、候选 ID/修订和绑定的 View 修订，查询 ID 可还原这些值。`Ranking` 只在同一批准范围内给出有历史证据的候选次序，包含原生选择。`Disablement` 分别标识全批准范围内的涉事改写，或受影响模板与源组合。

```java
// service/trino-adaptive-control：管理 API 和离线任务共用相同的授权及发布校验。
interface SemanticCatalog {
    BindingResult resolve(TemplateRef template, ViewRef view);
}
interface CandidateReview {
    List<Candidate> propose(Binding binding, ModelInput input);
    EvidenceRef compare(ShadowRequest request);
    Approval approve(Actor expert, ApprovalScope scope, Candidate candidate, EvidenceRef evidence);
}
interface ReleaseControl {
    Release publish(Actor actor, long expectedGeneration, ReleaseChange change);
    StopStatus disable(Actor actor, long expectedGeneration, Disablement scope);
    StopStatus acknowledge(InstallReceipt receipt);
    Release restore(Actor administrator, long expectedGeneration, Disablement scope);
}
interface FeedbackStore {
    IngestResult accept(List<FeedbackRecord> batch);
}
interface OfflineLearning {
    RankingProposal rank(ComparisonGroup group, List<PairedObservation> samples);
    PublishResult publishIfEligible(RankingProposal proposal, PromotionPolicy policy);
}
```

```java
// core/trino-main：仅 coordinator 内部可见，每个引擎版本有独立适配实现。
interface LocalReleases {
    Optional<Release> currentForPlanning();
    InstallResult install(Release verifiedRelease);
}
interface QueryContextExtractor {
    ResolvedQuery extract(Session session, Analysis analysis);
}
interface LocalDecisionMaker {
    Decision choose(Release release, ResolvedQuery query);
}
interface ApprovedPlanRewriter {
    Optional<PlanNode> apply(PlanNode nativeRoot, Candidate candidate, RewriteContext context);
}
interface SemanticConflictHandler {
    void onConflict(QueryKey query, SemanticConflict conflict);
}
interface ExecutionFeedback {
    void record(PlanningDecision decision);
    void completed(String clusterId, QueryCompletedEvent event);
}

// 仅隔离验证 Runner 组装此入口，独立于业务查询的本地选择接口。
interface ShadowCandidateRunner {
    ShadowExecution evaluate(ShadowRequest authorizedRequest, Candidate proposedCandidate);
}
```

`ResolvedQuery` 携带语句种类、原查询表列及视图链、函数与类型、参数位置、原用户的有效授权条件和适用会话条件。`Decision` 表达原生原因、语义冲突明细或一个批准 ID 与候选。`RewriteContext` 提供本版类型信息、符号与节点 ID 分配能力，不向控制服务传递引擎对象。`EvidenceRef` 定位同一数据快照上的原查询和候选结果、差异、权限与环境清单。`ShadowRequest` 仅供管理员隔离重放或影子验证。拟新增的这些接口均为内部接口。

| 边界与调用者 | 输入 → 输出 | 错误、权限和重试契约 |
|---|---|---|
| 元数据负责人 → 控制服务 | 权威 View 定义、修订、撤销 → 模板绑定及成立条件 | B07 样本和入口到位后冻结外部映射。技术视图 SQL 本身不足以证明业务口径。已发布的 View 被修订、撤销时，控制端使旧绑定及其审批失效，通过优先控制路径向已安装旧包的实例发布失效范围，并跟踪安装回执；新修订需重新验证绑定与审批。权威状态不可确认时，控制端须明确报告不可用；coordinator 首次明确检查失败即对新规划走原生。恢复后先核对当前有效代次。 |
| 离线模型任务 → 审核服务 | 获准端点、SQL/schema/样本及已实现动作目录 → 带条件的候选 | 返回未知动作、未解析的对象或越界类型条件，记为不可发布；调用失败记录到离线任务。新候选进入验证队列，模型输出必须经过专家批准。 |
| 专用审核 Web → 管理 API | 专家查看原 SQL、候选、差异、重复/空值及类型边界、适用范围与证据，提交批准；管理员查看发布、停用、回执和在途标记 | 服务端按 LDAP 用户身份、Kerberos 认证和 Ranger 授权实施角色检查。按原用户权限重放，对比保留重复行、空值与输出类型；存在业务争议交专家。证据缺失或已失效的批准请求被拒绝。普通用户无训练和管理入口。 |
| 控制服务 → PostgreSQL 与湖 | 控制库保存登记索引、审批、停用、版本指针、成员与安装回执；湖保存不可变包、原始样本、计划及对照证据 | 先写完并校验包与证据，再在控制库事务中比较预期代次、提交指针。并发更新须重读最新状态，不能覆盖撤销。重复相同回执只记一次，旧进程或旧代次的回执不能满足新停用。 |
| 服务 → coordinator 后台 | 取得目标代次、普通发布包、优先停用状态 → 校验协议、动作版本、完整性和引擎适配范围，原子安装后回执 | 处于新实例、控制检查首次明确失败、目标版本无法验证或撤销状态未知时，对新规划返回无有效版本。重新取得有效状态后恢复消费正式版本。查询线程不发远程请求。 |
| coordinator → 引擎优化器 | 原生根、已批准动作和一致上下文 → 原根或等价候选根，保持输出列次序、类型、语义与权限 | 条件不成立、节点形态不符或动作不可承接时保留原根。候选独立构造并验证，失败时丢弃候选。原查询分析、授权、取消及原生执行错误按原路径传播。 |
| coordinator → 控制服务 → 学习任务 | 决策记录与完成事件按集群、查询 ID 关联；分批接收执行、排队及规划时间、源/表、输入输出、可测行数/字节、拓扑、失败或取消 → 配对样本及排序提案 | 接收端按同一查询及记录种类幂等归并，支持乱序。缺失字段保留未知。普通样本积压、丢弃计量，崩溃造成的观测缺口标明范围；审批、撤销、安装回执须持久化成功才确认。 |

`CandidateReview.compare` 仅接受管理员发起且通过逐源探索许可校验的隔离请求。先以原用户的有效身份在纯开源 482 上执行原 SQL，再由隔离 Runner 在同快照、同权限下完成原生分析，并把待审候选显式交给与生产相同的本版动作解释器。Runner 返回实际执行的候选 ID/修订、应用的动作、计划及结果；动作未应用、降级原生或执行失败时将证据标为不可批准。校验不向正式发布包写入候选，业务 coordinator 不注册该隔离入口。这样能在首个正式批准之前取证，也能排除把两次原生执行误作等价证明。

拟定的管理 HTTP/JSON 资源使用版本前缀 `/v1`，协议字段对应上述类型。`bindings` 登记和修订绑定；`candidates`、`evidence`、`approvals` 支持列出、查看、提交相应记录；`releases` 提交发布和读取当前代次及完整包；`disablements` 提交优先停用、查询待回执实例、提交人工恢复；`receipts` 接收安装确认；`feedback` 接收批次。读操作使用 GET，提交使用 POST。修改附当前预期代次或对象修订。格式错误返回 400，身份未认证或无权操作分别返回 401/403，对象不存在返回 404，过期修订、证据或状态冲突返回 409，存储暂不可用返回 503。持久化的停用请求可返回“待确认”；确认生效需要全部应答成员的有效回执或管理员确认摘除。具体 Gravitino、身份及存储地址待实际环境提供。

### 4.3 一条查询的决策表

按表从上向下判定。节点总开关在新增代码入口生效，原生解析与授权在所有路径都按原语义执行。开关关闭时不启动新增后台任务，不向外传输查询，不要求控制服务可达。

| 条件 | 计划、错误及可观察结果 |
|---|---|
| 原生分析或授权失败 | 原错误返回，保留原错误类别；不以业务冲突或原生降级掩盖错误。 |
| 节点总开关关闭；或请求不是范围内的独立只读 SELECT | 原生计划。完整 INSERT/CTAS 即使含已登记的 SELECT，仍沿用原生路径。 |
| 首次启动尚无有效快照、控制检查首次明确失败、重启未确认最新状态 | 新规划走原生；新加入或重启实例先同步有效版本。停用回执与有效性检查在后台完成。 |
| 涉及任一未显式开启的源、任一级显式关闭、对象覆盖无法确认 | 整条原生，跳过新增语义匹配。即使登记中存在冲突，本分支也优先。 |
| 开关许可，查询无绑定的 View 或当前查询形态未获支持 | 原生；记录无绑定或不支持。已进入语义匹配且识别出的歧义或冲突按下一行处理。 |
| 已识别出多个相互冲突的语义，或已知业务语义与原 SQL 不一致 | 中断规划；记录查询 ID、对象、模板、定义版本和冲突依据，触发处理回调。回调失败也保留原冲突。 |
| 批准缺失或已撤销，权限、会话、源组合、版本、参数条件不符，或无法确认其仍成立 | 原生，记录相应原因，条件变化的候选等待复核。计划动作不得跨过行过滤和列掩码改变授权效果。 |
| 无可比经验、当前本地排序所需模型超时或不可用，或排序选择原生 | 原生。离线生成服务故障另记在生成任务；已发布排序可独立使用，查询线程不调用该服务。 |
| 候选在已批准集合中且局部形态匹配 | 保留原根，在候选树实施动作，检查输出及合法性，再交给原生下推。记录候选、批准、代次及原因。未能生成合法候选则继续原计划。 |

**动作边界。** 过滤动作只移动已确认等价的确定性谓词，保留原类型、空值语义和安全谓词的作用域。投影保留 JOIN 键、分组、排序和安全表达式所需列。预聚合只适用于已批准的可分解聚合、类型精度及连接形态。以 Q03 为例，事实侧可按实际连接的日期键、商品键先分组，在保留连接重数的条件下汇总金额；在 JOIN 后做最终汇总，保留最终排序和限制。重复维键、空值、溢出或舍入、外连接、非确定性表达式、掩码位置缺乏对应批准条件时不采用该动作。记录变换前后形态和原生协商结果，原生 485 已产生相同执行时不归入新增收益。

### 4.4 发布、停用与学习

普通发布包完整且不可变，控制库代次单调前进。一次规划固定同一代次的开关、绑定、批准范围、排序和停用记录。优先停用可独立提交，触发新的有效控制版本，不等待普通发布批次或训练。已开始规划的查询按所用代次和候选登记。安装切换和登记在途决策须能确定先后，停用回执发出后新进入规划的请求不得使用涉事范围；在途清单覆盖切换前已选中及并发选中的涉事查询。管理员决定取消或重跑。迟到的普通版本、回执重放、服务重启均不得撤销已提交的停用。显式人工恢复创建可追踪的新代次。

在途追踪在本地选中候选且将其交回执行前登记 `QueryKey`、代次、模板、源组合及改写修订，查询终结时移出活跃集合。停用处理按当前受到影响的查询生成管理员可查看的标记；该清单独立于允许丢样的学习上传队列。一次安装与决策登记之间必须有明确顺序：若先安装则按新代次复核；若决策先登记则纳入旧代次查询核对。实例失联且无法核对时保留待确认，管理员可以看到哪些实例仍缺回执。

比较组包含模板、View 修订、源/表、参数范围、权限及会话条件、拓扑、环境与候选版本。离线任务仅对可比样本比较候选和原生的配对耗时，记录样本量、p50 差值、波动、尾部、失败和缺失，留下可重放的排序证据。普通请求使用正式版本；冷启动样本来自管理员在获准源上对相同输入的隔离重放。未获正式批准的候选只能在针对其正确性的隔离验证上下文中评估。批准后的候选仍须有可比经验才可优先选择。自动发布比较新旧候选成员、修订及批准范围：仅排序变化且双方已确认的判据均满足才提交；判据尚未填写时无自动晋升。并发撤销有优先权，发布时重新校验当前代次。

保留期按 B13 执行。详细对照中的正式审批证据按证据保留期管理，清理普通明细不能令仍有效的审批失去依据。普通反馈允许计量丢失；停用记录、审批、恢复、正式发布及回执保存在权威控制库，审核证据在湖中持久化后才可引用。数据平台负责备份，两方值守按 B09 执行。

### 4.5 开关与配置

以下名称为本设计拟新增的配置契约。首期不新增 session property。用户无法通过 SET SESSION 扩大管理员授权的对象范围。总开关用于研发版开/关对照；对象及探索策略是控制服务管理的数据，不要求逐表改 Trino 配置。

| 所属模块与 config property | 类型 | 默认值 | 生效范围、约束与验收 |
|---|---|---|---|
| coordinator：`adaptive-query-optimization.enabled` | boolean | `false` | 节点启动配置；关闭时完全沿用原路径。TestAdaptiveQueryConfig、TestAdaptiveQueryRunner 验证默认无后台连接、三条 SQL 与基线一致。 |
| coordinator：`adaptive-query-optimization.control-uri` | URI，可缺省 | 未设置 | 只供后台同步、回执与反馈传输使用。开启总开关时必须明确配置；不可达的运行时场景走原生。TestAdaptiveQueryConfig 验证映射及条件校验。 |
| coordinator：`adaptive-query-optimization.cluster-id` | String，可缺省 | 未设置 | 开启总开关时由部署方配置稳定集群标识；和原查询 ID 构成幂等键。TestAdaptiveQueryConfig、TestAdaptiveFeedback 验证。 |
| 独立服务：`adaptive-control.database-url` | JDBC URL 字符串 | 未设置 | 部署服务时提供 PostgreSQL 连接配置，凭据使用部署环境的凭据绑定；敏感值脱敏。TestAdaptiveControlConfig 验证。 |
| 独立服务：`adaptive-control.lake-uri` | URI，可缺省 | 未设置 | 部署时指定对发布包、证据及明细可用的湖位置；实际 HDFS/Ozone 访问方式及位置见第 8 节。TestAdaptiveControlConfig 验证缺省与显式映射。 |
| 独立服务：`adaptive-control.model-uri` | URI，可缺省 | 未设置 | 仅离线提案任务使用。未配置时该任务报告缺少已获准端点；不影响已有发布包的消费。TestCandidateReview 验证。 |

独立服务是单独启动的进程。启动正式控制服务时须有控制库和湖位置；关闭引擎功能的 Trino 安装不加载其配置。角色绑定和实际认证入口在安全环境就绪时配置，复用部署所选机制；新增认证库或配置契约须按第 8 节确认。

| 已发布的策略字段 | 类型与默认值 | 生效范围 |
|---|---|---|
| `automaticOptimization` | 源级 boolean，默认 false；库/表为可缺省 boolean，默认继承 | 源须显式开启。任一级 false 优先于下级 true，查询所有涉及对象均须通过。 |
| `explorationAllowed` | 源级 boolean，默认 false | 涉及的每个源均授权且为管理员隔离重放/影子场景时方可探索。 |
| 排序晋升和回退判据 | 按批准的模板、拓扑及对照政策配置；未确认数值为空 | 空值不能触发基于该阈值的自动操作。已确认的错误结果走独立的停用路径。 |

### 4.6 公共 SPI 与第三方依赖

公共 `trino-spi` 无签名变更。已发布 connector 和事件监听器继续使用该引擎版本原有契约；拟新增服务与引擎以版本化数据交互。[确定] 现有完成事件可读取 metadata、statistics、IO metadata 及可缺省的 failure info。[QueryCompletedEvent](../core/trino-spi/src/main/java/io/trino/spi/eventlistener/QueryCompletedEvent.java#L82)

| 已选组件或运行环境 | 版本口径 | 使用方、批准范围及注释 |
|---|---|---|
| Apache Gravitino | 最终复核记录中的正式版 1.3.1 | 控制服务对接权威元数据；已选系统，B07 外部契约待冻结。 |
| Open Semantic Interchange | 最终复核记录中的已发布规范 0.1.1 | 语义建模和交换；批准规范口径，不构成对开发版或某 SDK 的批准。 |
| PostgreSQL | 部署版本待数据平台提供 | 已选为控制库。服务端操作范围为审批、状态、版本与回执等。 |
| HDFS；Ozone | 两者的部署版本、位置待定 | 负责人指定的计划湖存储。两者的实际布局与访问方式按选定环境验证。 |
| LDAP；Kerberos；Ranger | 现场版本和入口待提供 | 分别用于用户管理、身份认证、授权；实际身份接入单独验收。 |
| MySQL Connector/J | **26.7.0** | 负责人明确指定用于 Doris/StarRocks 的 JDBC 驱动。真实环境另记 Trino connector 插件名称、版本、加载的驱动包与版本。不得据此直接修改纯开源对照的依赖。 |
| 获准的外部模型服务 | 端点、模型版本及调用预算待提供 | 仅 CPU 离线任务调用；查询路径不加载模型 SDK。 |

**三方软件包的逐项批准清单。** 仓库已有依赖和“正式允许新增引用”分开登记。下表中待批准行只用于估算或对接；实施者须取得对应行的明确批准后再改依赖声明。初版没有已逐项获准的新 SDK 或前端库。

| 拟使用的三方软件包 | 版本 | 用途与模块 | 状态与注释 |
|---|---|---|---|
| `com.mysql:mysql-connector-j` | 指定 26.7.0；485 POM 为 26.10.0，482 标签 POM 为 9.7.0 | Doris、StarRocks 的 JDBC 接入环境 | **已明确指定 26.7.0 驱动**。三组记录实际加载版本，研发版开/关须使用同一套插件及驱动；482 保留原生基线，披露差异。[485 POM](../pom.xml#L512) |
| `org.postgresql:postgresql` | 仓库管理 42.7.15 | 拟供新控制服务通过 JDBC 访问控制库 | **待负责人逐项批准新模块直接引用**。仓库已有插件使用；服务端版本另记。[依赖管理](../pom.xml#L2147) |
| `io.airlift:bootstrap` | 462 | 控制服务启动及生命周期 | 仓库已有；新服务直接引用待批。 |
| `io.airlift:configuration` | 462 | 控制服务配置校验 | 仓库已有；新服务直接引用待批。 |
| `io.airlift:guice` | 10 | 控制服务依赖注入 | 仓库已有；新服务直接引用待批。 |
| `io.airlift:http-server` | 462 | 控制服务提供管理 API 和后台同步入口 | 仓库已有；新服务直接引用待批。 |
| `io.airlift:jaxrs` | 462 | 绑定控制服务 HTTP 资源 | 仓库已有；新服务直接引用待批。 |
| `jakarta.ws.rs:jakarta.ws.rs-api` | 4.0.0 | 声明管理资源、方法及响应 | 仓库已有；新服务直接引用待批。 |
| `io.airlift:json` | 462 | 控制服务读写协议与管理 API 的 JSON | 仓库已有；新服务直接引用待批。 |
| `org.junit.jupiter:junit-jupiter-api` | 6.1.3 | 控制服务、协议模块测试 | 仓库已有；新模块 test 范围直接引用待批。 |
| `org.assertj:assertj-core` | 3.27.7 | 控制服务、协议模块测试断言 | 仓库已有；新模块 test 范围直接引用待批。 |
| `io.airlift:configuration-testing` | 462 | 控制服务配置映射测试 | 仓库已有；新服务 test 范围直接引用待批。 |
| `io.trino.hadoop:hadoop-apache` | 3.4.3-1 | 仓库 HDFS 模块使用；控制服务访问湖的路径待环境确认 | 是否需在新服务直接引用待定，如需引用须逐项批准。[现有 HDFS 模块](../lib/trino-hdfs/pom.xml) |

以上仓库版本对应 485 的依赖管理及父 POM。独立服务沿用仓库已有服务的组织惯例。Ozone 客户端、额外 Web 框架、模型、Gravitino 或身份 SDK 均无选定的软件包；实际协议确定后如需增加，须列出具体制品及版本再申请。[485 父 POM 与依赖版本](../pom.xml#L5) · [既有服务直接依赖示例](../service/trino-proxy/pom.xml#L22)

版本数值作为本次评审的取值保存。后续社区发行和部署环境变化须记录新版本、差异及批准记录，不能隐式更改本次基线。

## 5. 改动清单

ID 在本设计、change-map、测试与修订中保持稳定。下表按依赖排序。各行测试均为拟新增或拟移植的验收目标；已有测试与实测结果另见第 7 节。

| 改动ID | 内容摘要 | 涉及Trino模块 | 前置依赖改动ID | 验收标准 | 所属实现阶段 |
|---|---|---|---|---|---|
| [CT-01] | 定义版本化模板、绑定、动作、批准、发布包、停用与回执值对象 | lib/trino-adaptive-protocol | 无 | TestAdaptiveProtocol：往返后保留固定常量、参数类型、版本与动作；不支持的协议或动作不能安装。 | I 契约 |
| [EN-01] | 增加 coordinator 默认关闭配置及可跳过入口 | core/trino-main | 无 | TestAdaptiveQueryConfig：空配置启动、无后台客户端；显式映射为 true，缺 cluster-id 或 control-uri 时配置校验失败。 | I 契约 |
| [CP-01] | 持久化控制状态、管理角色、不可变证据、保留期与幂等写入 | service/trino-adaptive-control | [CT-01] | TestAdaptiveControlStore、TestAdaptiveControlConfig：事务失败不出现正式指针；删除过期的 30 天明细后仍可读取有效审批证据；90 天反馈和失效后一年证据分别按期清理。 | I 控制基础 |
| [SM-01] | 适配 Gravitino/OSI，登记模板、修订及撤销，保留业务常量和有类型的参数 | service/trino-adaptive-control | [CT-01]、[CP-01] | TestSemanticBinding：同模板合法日期变更可匹配，业务常量、列类型、View 修订变化不能复用旧批准；拿到真实样本后重放发布、修订和撤销。 | II 语义 |
| [AP-01] | 离线生成候选、核对证据并记录专家批准；区分审批、训练和管理员操作 | service/trino-adaptive-control | [SM-01] | TestCandidateReview：未获准端点或未知动作不能入正式发布，缺 482 对照或有确定性差异不能批准，普通用户不得审批。 | II 语义 |
| [PB-01] | 普通发布、优先停用、成员资格、回执与代次竞争的控制服务契约 | service/trino-adaptive-control | [CP-01]、[AP-01] | TestReleaseControl：并发发布和撤销不覆盖撤销；两实例仅一份回执时状态待确认；旧进程重复回执无效；写入回执事务失败后仍待确认。 | II 发布 |
| [UI-01] | 交付管理 API 与专用审核 Web 界面，支持查看证据、批准及管理员操作 | service/trino-adaptive-control | [AP-01]、[PB-01] | TestReviewAccess：专家可看授权的对照与批准历史，调用正式发布/恢复被拒；普通用户看不到训练或管理数据；管理页交互验收通过第 7 节角色脚本。 | II 审核界面 |
| [EN-02] | 后台取包与控制检查、原子安装、回执、重启与失联降级 | core/trino-main | [EN-01]、[PB-01] | TestLocalReleases：健康单集群普通代次在 5 分钟内安装；不完整包、首次明确检查失败及重启未确认时新规划无有效快照；查询线程远程调用数为 0。 | III 引擎接入 |
| [EN-03] | 从已完成原生授权的 Analysis 建立查询上下文和完整对象集 | core/trino-main | [CT-01]、[EN-01] | TestResolvedAdaptiveQuery：视图及其间接基表均被识别，原用户行过滤和列掩码上下文可区分，拒绝读列时保留原错误。 | III 引擎接入 |
| [RW-01] | 实现受限过滤、投影与预聚合动作解释；保留原树、输出和权限表达式 | core/trino-main | [EN-03] | TestApprovedPlanRewriter：认可的内连接输入出现按键预聚合，剩余汇总、排序及 LIMIT 保留；不满足空值、类型或权限前提的树返回不适用。 | III 计划 |
| [RW-02] | 接入本地选择，将获批候选交给原生优化；冲突中断及回调 | core/trino-main | [EN-02]、[EN-03]、[RW-01] | TestAdaptivePlanning：关表与冲突并存时原生且回调 0 次；启用且有冲突时中断；缺 View、冷启动及不符条件时原生；获准场景输出批准 ID 和变换。 | III 计划 |
| [FB-01] | 将决策和原生完成事件异步归并，标明丢失、未知统计与查询失败 | core/trino-main；service/trino-adaptive-control | [CP-01]、[RW-02] | TestAdaptiveFeedback：先到完成事件、重复批次均只形成一个相应查询样本；队列满不阻塞回调，缺失字节保持未知，丢弃计数可核对。 | IV 反馈 |
| [VA-01] | 管理员用原用户授权上下文进行隔离重放、收集 482 与候选证据 | service/trino-adaptive-control；testing/trino-tests | [AP-01]、[RW-02]、[FB-01] | TestAdaptiveShadowComparison：一源不准探索则不执行；同快照重复行差异产生不等价证据；受限用户掩码结果单独比对，业务请求继续用正式代次。 | IV 验证 |
| [ST-01] | 错误结果及连续回退按各自范围停用，标识在途，人工恢复 | service/trino-adaptive-control；core/trino-main | [PB-01]、[EN-02]、[FB-01]、[VA-01] | TestAdaptiveStop：同快照可复现差异停用全部批准范围，连续回退仅停涉事模板与源组合；并发查询逐条归属，回执后无新命中；无人工恢复不得重启涉事范围。 | IV 停用 |
| [LT-01] | 按模板、源表、参数和拓扑离线比较仅已获批候选，达到 B16 判据自动发布排序 | service/trino-adaptive-control | [PB-01]、[VA-01]、[ST-01] | TestRankingPromotion：固定配对数据低于测试门槛不发布，满足门槛只更改排序；启动发布后撤销候选则拒绝旧提案；普通用户无训练访问权。 | IV 学习 |
| [QA-01] | 集成本地开/关、权限和故障验证，核对直连行为 | testing/trino-tests | [UI-01]、[RW-02]、[LT-01]、[ST-01] | TestAdaptiveQueryRunner：第 7 节 SQL 1–3 的结果逐行一致；批准和冲突夹具有不同的决策记录；关闭时保留全部原生测试结果。 | V 原型验收 |
| [CV-01] | 将薄适配器移植至 482 及中间目标版本，验证版本协商、滚动升级与回退 | 各版本 core/trino-main；testing/trino-tests | [QA-01] | 每版构建成功，TestResolvedAdaptiveQuery、TestAdaptivePlanning、TestLocalReleases、TestAdaptiveStop 和权限回归通过；不兼容发布包保留原生，旧实例回执不能确认新实例。 | V 版本认证 |
| [QA-02] | 冻结五源代表性用例与拓扑，执行三组性能、正确性及容量验证 | testing/trino-benchmark-queries；testing/trino-tests；现场五源 | [CV-01] | 执行第 7 节冻结清单，至少实际命中已登记的跨源查询，逐模板/拓扑证明开关独立 p50 改善、数据搬运减少、结果等价；不可归属的跨机房字节明确标未验证。 | V 现场验收 |

## 6. 兼容性与渐进策略

1. **先验旧路径。** 在 485 开发版保持总开关默认关闭，以相同客户端、用户、catalog 和 session 运行第 7 节八类回归及三条 SQL。控制服务可以尚未部署。比对结果、输出类型、授权错误、原生优化路径，检查新增后台连接、回执和反馈均未启动。开与关仅改变新增功能；测试环境的驱动、原生优化参数及其他插件保持一致。
2. **部署并确认控制状态。** 建立控制库、湖位置、实例身份和角色，完成权威绑定、证据与批准。先登记 coordinator、发布完整版本，再对指定节点开启总开关。新实例与重启实例在确认当前有效状态之前使用原生路径。不兼容版本不能部分安装；确认回执须对应当前有资格服务的具体实例及进程。
3. **按对象放行。** 仅显式开启的源参与，库表继承，任一级关闭优先。先以管理员身份在所有相关源获准探索的隔离环境验证，再发布业务版本。通过受限用户核对行过滤和列掩码，用正式直连客户端核对批准 ID、实际计划和返回结果。正式用户无法选用未发布版本。
4. **切换、停用与恢复。** 健康单集群的普通发布时间从切换权威版本到活跃 coordinator 安装衡量，目标 5 分钟内，回执另行留存。优先停用要取得每个仍有服务资格的实例持久化回执才能宣告生效。断联保留待确认，管理员确认已退出服务后可摘除。恢复控制连通性可以解除“状态未知”引起的原生降级；恢复错误或性能停用的改写仍需要人工操作。
5. **逐版认证。** 开源 482 是不带研发修改的生产对照，另建 482 适配版验证最低兼容点。482 适配版和开发基线各做完整五源契约与代表性验收；483、484 等中间目标版分别构建并执行规划、权限、发布、停用和降级测试。滚动升级时按包的支持版本独立安装与回执，未兼容的实例继续服务原生查询。保留上一代可追溯制品，任何恢复发布须继承当前有效的停用范围。

已有 SQL 文本、入口及原用户授权继续适用。显式启用后，已识别的业务语义冲突会产生新增的中断行为。现有 connector 通过第 3 节的原生协商接口选择接受的运算；只接受部分过滤、无法保证全局 TopN、或源类型比较语义不符时，保留剩余运算或退出候选。Trino 插件仍随对应引擎版本验证；真实五源测量与各版兼容性声明须有各自证据。

## 7. 测试与验证策略

### 7.1 单项测试位置与执行方式

下表给出拟新增测试源码根及类名。P 为 `lib/trino-adaptive-protocol/src/test/java/io/trino/adaptive/protocol/`；S 为 `service/trino-adaptive-control/src/test/java/io/trino/adaptive/control/`；E 为 `core/trino-main/src/test/java/io/trino/sql/planner/adaptive/`；T 为 `testing/trino-tests/src/test/java/io/trino/tests/adaptive/`。B 表示输入 SQL 来自 `testing/trino-benchmark-queries/src/main/resources/sql/trino/tpcds/`。多位置按顺序对应测试类。集成与现场项沿用前置项的单元测试，并另验进程、插件或真实环境边界。每项通过条件在第 5 节同 ID 行。

| 改动 ID | 位置 | 测试名 | 测试形态 |
|---|---|---|---|
| [CT-01] | P | TestAdaptiveProtocol | 协议夹具，兼容字段、缺字段及不支持版本 |
| [EN-01] | E | TestAdaptiveQueryConfig | 配置映射、条件校验、未触发控制服务调用 |
| [CP-01] | S | TestAdaptiveControlStore / TestAdaptiveControlConfig | 可控时钟、数据库事务与湖写失败，重试相同键 |
| [SM-01] | S | TestSemanticBinding | 样本映射与权威 API 契约；测试夹具和真实样本分别登记 |
| [AP-01] | S | TestCandidateReview | 模型端点替身、证据缺失/差异、修改范围需重新审批 |
| [UI-01] | S | TestReviewAccess | 服务端角色测试与浏览器界面脚本 |
| [PB-01] | S | TestReleaseControl | 双实例时序、代次冲突、断联后人工确认摘除 |
| [EN-02] | E | TestLocalReleases | 假时钟、阻塞安装、反序送达、回执失败重送及重启再同步 |
| [EN-03] | E | TestResolvedAdaptiveQuery | analyzer 与 planner 集成夹具，视图、间接引用、重复引用及受限用户 |
| [RW-01] | E | TestApprovedPlanRewriter | 规则或计划树断言、类型及输出顺序、拒绝不安全形态 |
| [RW-02] | E | TestAdaptivePlanning | 第 4.3 节决策表与真实原生下推规则协商 |
| [FB-01] | E/S | TestAdaptiveFeedbackHandoff / TestAdaptiveFeedback | 引擎端满队列交接、控制端乱序归并与缺失标注 |
| [VA-01] | S/T | TestShadowAccess / TestAdaptiveShadowComparison | 权限与源许可单测、隔离候选与 482 对照，重复行和空值夹具 |
| [LT-01] | S | TestRankingPromotion | 可比样本、临界值、无阈值、配对缺口及发布竞争 |
| [ST-01] | S/E | TestAdaptiveStop / TestInFlightAdaptiveDecisions | 停用范围、状态持久化、切换竞态与人工恢复 |
| [QA-01] | T | TestAdaptiveQueryRunner | 本地集成、独立进程关闭配置、无控制服务及三条基线回归 |
| [CV-01] | E/S/T | 对应版本复用前述契约套件 | 逐版构建、混合版本回执和降级；482 与开发基线另做 QA-02 |
| [QA-02] | T/B | TestAdaptiveBenchmarkEvidence | 验收报告字段与归因校验单测，另附五源真实实验及签字清单 |

在目标版本构建所需依赖后，按模块、类名运行相应测试，例如 `./mvnw test -pl core/trino-main -Dtest=TestApprovedPlanRewriter,TestAdaptivePlanning`。保留原生计划形态、候选命中及不命中、合法性、原身份读取结果的四份证据；计划断言使用稳定的算子与符号关系，忽略查询内临时编号。测试夹具可使用确定的虚拟时钟、阈值和权限集合，这些值仅在对应测试内有效。

**审核界面验收脚本。** 管理员提交隔离对照，专家打开同一候选，检查原 SQL、动作/成立条件、空值和重复行差异、数据快照与有效身份；缺证据时提交批准被拒。补齐等价证据后专家批准，管理员发布并在界面看到正确代次和各实例回执。用普通用户直接访问相同 API 应被拒绝。分别在测试身份夹具及具备 LDAP/Kerberos/Ranger 的实际环境执行；只有后者能验收真实接入。

### 7.2 TpchQueryRunner 与本地实例的 SQL 清单

采用 `tpch.tiny`，保持默认用户、同一 JDK、同版 connector 和相同原生设置。以下三条可直接在设置了 catalog/schema 的 CLI 执行。启动与连接命令见[基线报告](../../trino-baseline/docs/baseline.md)。[确定] 基线 Runner 安装 TPCH 插件并创建测试 catalog。[TpchQueryRunner](../testing/trino-tests/src/test/java/io/trino/tests/tpch/TpchQueryRunner.java#L57)

```sql
-- SQL 1
SELECT r.name, count(*) AS nations
FROM nation n JOIN region r ON n.regionkey = r.regionkey
GROUP BY r.name ORDER BY r.name;

-- SQL 2
SELECT count(*) AS matched, sum(nationkey) AS key_sum
FROM nation WHERE nationkey BETWEEN 5 AND 9;

-- SQL 3
SELECT nationkey, rn
FROM (SELECT nationkey, row_number() OVER (ORDER BY nationkey DESC) AS rn FROM nation) ranked
WHERE rn <= 3 ORDER BY rn;
```

| 夹具与开关 | SQL | 预期结果及可执行断言 |
|---|---|---|
| 总开关 false，控制服务未部署 | 1、2、3 | SQL 1 按序为 (AFRICA,5)、(AMERICA,5)、(ASIA,5)、(EUROPE,5)、(MIDDLE EAST,5)；SQL 2 为 (5,35)；SQL 3 为 (24,1)、(23,2)、(22,3)。退出码均为 0；无新增选择或控制服务调用。 |
| 总开关 true，显式开启 tpch；SQL 1 有已批准的 View、按 regionkey 预聚合计数再连接的动作、可比样本及优先选择该候选的已安装版本 | 1 | 返回相同五行。决策记录命中夹具的批准 ID、候选 ID 和版本；在新增阶段出口断言事实侧按 regionkey 分组、连接后按名称汇总计数，保留最终排序。完成后核对原生最终计划。此例证明选择与变换；TPCH 本地结果不用于判定真实 JDBC 下推。 |
| 开启 tpch；无 SQL 2/3 的 View | 2、3 | 分别返回 (5,35) 与上述三行；决策为缺 View 或对窗口形态不适用，未应用动作。 |
| SQL 1 有冲突定义，但 region 表明确关闭，然后重新开启该表 | 1 | 关闭时五行且无语义冲突回调；开启且进入匹配时中断，产生带对象、修订及查询 ID 的冲突记录与回调，业务客户端未收到结果行。 |
| SQL 1 审批范围与原权限不一致，测试权限将 nation 行限定为 nationkey BETWEEN 0 AND 4 | 1，以及 SQL 2 | 与同一受限用户在原生路径下的结果逐行一致；SQL 2 返回 (0,NULL)。SQL 1 的旧批准不能复用。另设 nationkey 的拒读、列掩码及间接引用关闭夹具，核对原错误或掩码后的结果。 |
| 已成功安装后注入首次控制检查失败，或令 SQL 1 的本地排序不可用 | 1 | 新规划返回五行，记录相应原生原因；故障时查询线程对服务的 RPC 为 0。 |
| SQL 1 已使用 View 修订 V1；权威源撤销 V1，随后发布同名 V2 | 1 | TestLocalReleases 核对旧实例收到失效代次并回执后，查询返回五行且不再命中 V1；V2 尚未获批时仍走原生。另使权威状态不可确认，断言控制检查明确失败后停用新规划的新增优化。 |
| SQL 1 的候选已提出但未批准，管理员在全部涉及源获准的隔离环境比较 | 1 | TestAdaptiveShadowComparison 核对隔离记录的实际候选 ID、修订、动作及五行结果；故意令动作不匹配，即使五行与 482 一致，也不能批准。同期正式业务请求无该候选命中。 |
| 停用版本安装期间并发执行，核对回执和恢复 | 1 | 已选中旧版本的查询出现在涉事清单；某实例尚未回执时状态待确认。生效后新查询保持五行且无涉事改写。管理员显式恢复后可再次命中。 |

**边界对照。** 在可写测试 catalog 的隔离快照上构造事实行 `(1,10),(1,10),(2,NULL),(NULL,99)` 和维度行 `(1,'A'),(1,'A'),(2,'B')`，字段为 `f(k,x)` 与 `d(k,g)`。执行 `SELECT d.g, sum(f.x) FROM f JOIN d ON f.k=d.k GROUP BY d.g ORDER BY d.g`，原生及合法预聚合应同为 `('A',40),('B',NULL)`。将依赖维键唯一的动作提交审核时须拒绝。小数精度、溢出、比较排序规则、列掩码、参数超界及空输入另设同快照对照；无 ORDER BY 比较行多重集，有确定顺序时比较有序结果，LIMIT 边界存在并列或非确定性时先核对可判定性，不能据一次并列行次序差异自动宣布错误。

### 7.3 基线与五源实验

[改造前基线](../../trino-baseline/docs/baseline.md)使用 `17328825f46ce6f757c5b09f69498cd2b9db35f6`。全量构建曾在 `trino-docs:run-sphinx` 因 Docker 服务不可达而失败；核心构建 47 个模块成功。定向测试八类 **122 项通过**（121 + 1），失败、错误和跳过均为 0。负责人独立复跑尚待登记。研发版保留相同参数、范围和种子，先独立复跑原八类，再单列新增测试；原基线中的 36.27 秒是测试命令耗时，不能用作查询 p50。

```sh
./mvnw test -pl core/trino-main,testing/trino-tests -Dsurefire.runOrder.random.seed=485 -Dtest=TestPushPredicateIntoTableScan,TestPushProjectionIntoTableScan,TestPushJoinIntoTableScan,TestPushPartialAggregationThroughJoin,TestRowFilter,TestColumnMask,TestEventListenerManager,TestQueryCompletedEvent
```

1. 工程团队在实际五源环境盘点 catalog、表与机房、版本、加载的 connector/驱动、源端查询或扫描观测、网络采集端点。按 B01 提名，负责人批准后冻结模板、事实/维表布局、数据快照、可变参数及 View；用例合计覆盖 Hive、Iceberg、Doris、MySQL、StarRocks 和两种拓扑。首个候选 [TPC-DS Q03](../testing/trino-benchmark-queries/src/main/resources/sql/trino/tpcds/q03.sql) 保留原过滤、汇总、排序与 LIMIT。以冻结布局替换表的 catalog/schema，真实源上需实际登记并命中 View。
2. 按模板、参数范围和拓扑预登记重复次数、缓存方式、权限、会话、并发、计时起止、超时与失败归类。在相同条件下交错运行纯开源 482、同一研发构建关闭、同一研发构建开启。记录每次从提交到结果返回的时长，包含排队与规划。失败或超时单列分母、次数及等待时间；分开报告亚秒交互和长批处理，披露尾部分位数、样本数与波动，避免仅报告成功的快查询。
3. 以纯开源 482 核对快照、结果类型、行数和行值。将研发版开与关的端到端 p50 配对比较并重复验证，单列 482 到研发版关闭的差异。报告可复现改善、实际源端返回行数/字节及搬运变化，保留端到端原始耗时；首期没有预设改善百分比。两侧分别下推、Trino 完成最终 JOIN 可以达标。
4. 记录源端请求或执行计划、Trino 剩余算子、实际读取分区/文件或返回行数。跨机房按 B19 用实验连接或端点归属流量，记录方向、取样区间和关联依据；另列 Trino 内部交换字节。没有可归属链路时该项保持未验证。[确定] 基础 JDBC 页源的 `getCompletedBytes()` 返回零，`getCompletedPositions()` 可报告已读行数；具体插件是否走该页源仍须实测。[JdbcPageSource](../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L263)
5. 以现网提交量和在途量另做容量测试，观察吞吐、源端负载、费用或可用代理量，测量协调节点安装/加载时的尾部耗时、反馈队列积压与丢失。现场缺少实测时明确留空。一次本地计划命中、吞吐负载测试、或原生版本升级带来的加速均不能单独完成新增跨源重写的收益验收。

## 8. 风险与待确认

### 8.1 方案 B 的已知风险原文

下列文字来自[选型评审稿](design/adaptive-query-optimization.md)。按选型时的原文保留。后续已作出的裁决见 8.2，仍须逐项取得相应实测证据。

> 代价是需要建设控制服务，并保证版本同步和停用确认可靠。

> 需运维控制服务、存储及同步协议。版本切换、撤销、断网和 coordinator 重启时的状态一致性，需要在排序算法投入使用前验证。

> 控制服务、审批数据和湖中反馈的运维归属，以及可接受的常规发布时延。保留期、明细大小和峰值写入量决定是否需要引入消息系统。

> Doris、StarRocks 的 connector、驱动、版本，代表性事实表与维表布局，以及能否按隔离用例或时间窗口取得链路流量。已确认为验证前置条件。

> Gravitino 与 OSI 目标版本、权威发布接口、一个真实定义样本，以及修订或撤销如何暴露。显式登记绑定已确认。

> 谁负责控制库、湖中反馈和故障值守，明细与审核证据分别保留多久，以及正常发布可接受多大延迟。

> 回退阈值在首批同模板、同拓扑基线完成后由负责人裁决。计划固定、跨模板审批、数据集替代和查询内重优化保留专项。

评审稿的排期判断为“B 的主要依赖是语义发布接口和五源环境”。首期 22–35 人月、产品化后年度维护 9–16 人月均为评审估算。B08 已选择专用审核界面；在实际接口、身份入口和五源环境到位前，这些估算不能作为确定交付工期。

### 8.2 风险现状、需提供的材料与裁决时点

| 项目及当前状态 | 责任人与确认时点 | 待回答的问题或需提交的实物 | 影响的改动或验收 |
|---|---|---|---|
| B09、B10、B13 已裁决；版本同步、撤销及故障值守仍有实操风险 | Trino 团队和数据平台在控制服务联调前分别指定值守人 | 提供岗位/联络入口、备份及恢复演练结果；按 5 分钟普通发布、优先停用真实回执和 90 天/30 天/失效后 1 年三类保留期复验。 | [CP-01]、[PB-01]、[ST-01] |
| Gravitino 与 OSI 已明确社区发布口径；权威定义未交付 | 元数据负责人在 B07 接口冻结前提供，项目负责人确认映射 | 交付一份真实业务 View、权威发布/修订/撤销示例、稳定 ID 与版本语义。 | [SM-01] 的现场契约和 [QA-02] 真实绑定 |
| 五源布局须待开发完成后选定 | 工程团队及各源负责人到实际环境盘点；项目负责人在现场实验前批准 | 哪些 catalog、表、快照及机房组成代表性组合？每个 Doris/StarRocks 实例加载哪个 Trino 插件及驱动？提供版本清单、可复现连接和源端执行证据。 | [CV-01]、[QA-02] |
| 网络归因方式已选 B19，可用入口未知 | 网络团队在跨机房实验前提供，项目负责人核对 | 哪些连接或端点能归属到本次实验？提供采样窗口、方向及一次可关联的查询记录。 | [QA-02] 跨机房流量，无记录时未验证 |
| HDFS、Ozone 已指定，位置与访问方式未定 | 数据平台在控制服务存储集成前提供 | 确认实际 URI、访问协议、凭据来源、容量、备份与两者分工。实测峰值明细与批次大小，再决定是否需要另议消息系统。 | [CP-01]、[FB-01] 的真实存储及容量验收 |
| 身份体系已定，当前无系统入口 | 身份与安全负责人在真实角色联调前提供 | 提供 LDAP 用户与专家/管理员组、Kerberos 服务入口、Ranger 授权入口、受限用户和行列策略样本。 | [UI-01]、[VA-01]、[QA-01]；模拟身份不构成实际接入验收 |
| 模型服务尚无具体接入材料 | 平台管理员在离线生成联调前提供 | 哪个端点/版本获准接收查询文本、schema 和样本，调用预算及凭据如何取得？ | [AP-01]、[VA-01] 端到端提案链 |
| B16 已批准条件式自动发布，判据数值尚未确定 | 项目负责人与学习负责人在第一批可比样本就绪后、首次自动排序发布前共同确定 | 对各比较组，最少多少有效配对样本、以怎样的重复试验和波动界限认定改善可复现？ | [LT-01] 生产晋升，单测用数不作为裁决 |
| 连续回退停用的阈值留待基线 | 工程团队取得同模板、同拓扑基线后由项目负责人裁决 | 确定回退幅度、连续次数及观察窗口；记录对应范围和批准日期。 | [ST-01] 连续回退及 [QA-02]，错误结果停用可独立验证 |
| 新模块的第三方直接依赖 | 项目负责人在对应模块新增依赖前逐项批准 | 是否批准 4.6 表内每一项“直接引用待批”的制品、版本及作用域？其中 PostgreSQL 驱动用于真实控制库；若环境另需 HDFS/Ozone 客户端或其他 SDK，另列坐标分别裁决。 | [CT-01]、[CP-01]、[UI-01] 及对应测试；批准状态写入 4.6 并登记修订 |
| 正式性能样本与基线复跑尚未完成 | 工程团队在实测前登记次数与条件，项目负责人独立复跑基线 | 提交 B01 冻结清单、B20 分组及重复次数，登记 122 项复跑结果；有可用 Docker 服务时复验全量构建。 | [CV-01]、[QA-02]；基线状态按原报告记录 |

### 8.3 细化阶段新识别的风险

| 风险 | 应核实的事实及影响 |
|---|---|
| 版本与驱动差异可能被误归为重写收益 | 数据源团队记录实际加载的 connector/driver、类型和比较语义；同研发版开/关比较验证独立贡献。单独披露纯开源 482 的差异。 |
| 同一 SQL 的有效权限可能随间接引用和会话条件改变 | [待核实] 各引擎适配在视图链、策略表达式、函数及参数类型上的提取完整性。Trino 团队在 [EN-03] 和 [RW-02] 以受限用户复核，缺证据的范围不能复用旧审批。 |
| 原生规则可能已经生成相同计划；Q03 或本地 TPCH 可能只验证正确性 | 工程团队在冻结用例前比较原生下推、物理输入及真实远端请求。预聚合的中间数值溢出、重复键以及排序并列会影响等价判断。 |
| JDBC 字节或事件字段不足以支持跨源归因；反馈丢失可能使慢查询样本偏少 | 反馈负责人在 [FB-01] 记录可用性、缺口和失败样本。网络团队在 [QA-02] 提供实际端点证据；样本不足时 B16 判据不能成立。 |
| 同时发布、停用、重启时可能出现旧代次迟到，或遗漏在途标记 | Trino 团队在首个排序版本上线前完成 [PB-01]、[EN-02]、[ST-01] 的故障验收。成员资格、有效代次和回执需逐实例核对，未取得回执时保留待确认状态。 |

表中未决参数、环境材料及拟新增依赖均有明确确认节点。任何超出方案 B 的能力、变更已批准的行为或引入新的第三方制品，须先获得项目负责人批准并按第 9 节登记。

## 9. 修订记录

| 日期（北京时间） | 版本 | 已批准的依据 | 本次固化与待批状态 |
|---|---|---|---|
| 2026-11-29 | 初版 | 项目负责人已选方案 B，并答复“B08、B10、B16选择②，其余均选择①”；Step 1 指复核后的最终整体复述。研发基线为 `485-SNAPSHOT@17328825f46ce6f757c5b09f69498cd2b9db35f6`。 | 固化第 1 节原文、B01–B22、环境答复、接口草案、改动依赖及验收口径。第 8 节列明未交付材料、待定阈值及新依赖批准项；没有登记为已完成的实现测试或现场验收。 |

后续修订记录日期、原条款及改动 ID、修订内容和理由、受影响测试及负责人批准依据。审批通过后再修订设计并同步实现与验收。
