# 阶段 1　MySQL 单表托管统计技术设计

**技术设计** · [工程实施](implementation.md) · [研发进度](progress.md) · [技术决策](decisions.md) · [测试验收](acceptance.md) · [编号规范](implementation.md#numbering)

**设计目标**　W 用 MySQL 表过程 `collect_statistics` 发布，下一条独立业务查询由同范围 R 在有效对象上使用同一版统计补齐原生缺失的列去重值数（NDV）。原生已知值含零保留，异权 X 不得复用。

| 从哪里开始 | 对照内容 |
| --- | --- |
| [总体架构](#architecture) · [共用契约](#contracts) | 采集、权限、发布、读取和回退路径 |
| [22 个模块](#modules) · [直接依赖与状态](progress.md#deps) | 通过 M 编号查模块设计、前置成果和实施状态 |
| [附录 A　代码映射](#mapping) · [测试方法](#test-map) | 从模块查文件与方法，从文件反查模块与用例 |
| [现行决策](decisions.md#sep-decisions) · [迭代交接](implementation.md#iteration) · [验收](acceptance.md#sep-tests) | 对照 D13–D26、两个验收点及增量测试 |

**基线**　Trino [485-SNAPSHOT](../../pom.xml#L13)，`0c5476a17b95`。M01–M07 已按旧范围合入。下文描述 [D13–D26](decisions.md#sep-decisions) 确认后的目标，新增类型和签名为设计定位，实际代码、提交和测试看[台账](progress.md#deps)。已交付的接口与本轮迭代须分开核对。

<a id="scope"></a>

## 1　技术边界

[总体设计第 8 节](../hbo-design/design-v1.md#phase-1)规定 `0.1 → 1.1 → 1.2 → 1.3 → 1.4 → 1.5` 的交付顺序。[需求中的采集与选源规则](../hbo-design/requirements.md#managed-statistics)和[权限与发布边界](../hbo-design/design-v1.md#storage-boundary)适用于每一步。

业务语句限 `retry_policy=TASK` 的 `SELECT`，沿用 B 组关闭原生 AQP 总开关和两项动作。维护人按 [D11 方案 A](decisions.md#p1-03-start) 在独立自动提交会话执行 MySQL `collect_statistics`。独立 PostgreSQL 保存统计及对象控制状态。其他业务源、空值比例采集、值域、文本大小、方案 4、HBO、评分、AQP 改造及收益矩阵按[后续排期](../hbo-design/design-v1.md#phase-2)推进。本阶段要保护下推关系，不要求推导任意下推结果的统计。

一条查询必须能关联到扫描节点实际使用的统计字段、来源和发布版本。各步骤的[验收标准](acceptance.md#gates)与[原生对照](acceptance.md#baseline)由测试验收文档维护。

<a id="architecture"></a>

## 2　总体架构

实线表示运行时调用或数据流，虚线表示输入约束或取证。只有 Coordinator 访问统计库。[M19](#m19) 属于 1.1 迭代，[M20](#m20)、[M22](#m22) 属于 1.2 迭代。[M21](#m21) 由 1.3 接入真实 DDL。执行依赖见[台账](progress.md#deps)，本图不表示研发顺序。

```mermaid
flowchart TB
  W["W · ALTER TABLE EXECUTE"] --> M08
  subgraph collect["采集与确认"]
    M08["M08 MySQL 表过程与双开关"] --> M09["M09 维护准入"]
    M09 --> R["真实执行前核验并预留"]
    R --> M10["M10 扫描与行数聚合"]
    M10 --> M11["M11 暂存、原事务提交、发布确认"]
    M16["M16 单列 NDV 扩展"] -.-> M10
  end
  subgraph scope["对象与身份"]
    M01["M01 原始对象与列"] --> M03["M03 授权范围和键"]
    M02["M02 管理员映射"] --> M03
    M19["M19 固定身份及连接验证"] --> M03
  end
  M03 --> M09
  M19 -.->|实际连接| M10
  subgraph lifecycle["对象变化与并发"]
    M21["M21 集群内 DDL"] --> M20["M20 对象状态与有效代次"]
    M20 --> M22["M22 同代核验"]
  end
  EX["外部变化与重载"] --> M02
  M20 -.->|有效对象版本| M03
  M22 -.-> R
  subgraph store["PostgreSQL 当前版与访问层"]
    M06["M06 批次与幂等"] -.->|固定批次| M05["M05 条件发布"]
    M05 --> M04[("M04 当前表及序列")]
    M04 --> M07["M07 批读与复核"]
  end
  R --> M06
  M11 -->|原事务成功| M05
  M22 -.-> M05
  M22 -.-> M07
  M07 -.->|提交复核| M11
  subgraph read["独立业务查询"]
    Q["R 或 X · TASK SELECT"] --> M12["M12 查询内快照"]
    M12 --> M14["M14 行数选源"]
    M13["M13 当前关系适用性"] --> M14
    M14 --> M17["M17 NDV 相容性"]
    M14 --> M15["M15 扫描与来源取证"]
    M17 --> M15
    M13 -->|预计算| M15
  end
  M03 -.-> M12
  M07 --> M12
  N["Connector 原生统计"] --> M14
  M15 --> O["CBO、SHOW STATS、EXPLAIN"]
  O -.-> M18["M18 跨查询验收"]
  M11 -.-> M18
  style lifecycle fill:#fff7e9,stroke:#bb873f
  style M19 fill:#fff7e9,stroke:#bb873f
```

<a id="contracts"></a>

## 3　共用契约

### 3.1　对象、权限和时间

| 契约 | 内容与不变量 |
| --- | --- |
| `Target` | connector 返回逻辑表、远端 catalog/schema/table 分量、关系范围及当前列名、类型和句柄。Java 句柄仅在查询内使用 |
| `Scope` | 来自可信配置的集群、租户、数据权限范围、策略与映射版本、经核实的固定源端身份。维护资格与读取范围分开 |
| `Binding` | [M19](#m19) 核实的来源版本、固定服务身份、原始目标及实际连接校验约束。名称、凭据或管理员清单均不能单独构成证明 |
| `objectId` | 受管对象的稳定登记标识，在已确认的数据源内解析，按远端对象关联所有权限键和别名，不以用户或租户分割失效范围 |
| `K` | 新版编码包含原 `Scope`、catalog 实例、准确远端分量、`dataEpoch`、`FULL_TABLE`、`schemaFingerprint`，再加入来源绑定版本、`objectId`、`objectEpoch`。固定顺序、类型与长度，空值区别于空串。预留、发布、复核、批读及查询缓存使用同一份字节 |
| `dataEpoch` | 管理员负责外部 DDL、重载与冻结范围变化。先停用旧代次，再核对数据和结构，登记新代次 |
| `objectEpoch` | [M20](#m20) 的控制记录是权威来源。集群内 DDL、重新绑定或重新启用均不可复用失效代次，先换代再接受新任务 |
| `schemaFingerprint` | 对原表有序列名和 Trino 类型签名做稳定摘要。裁列后匹配原表描述，不以投影集合重算整表指纹。列组另核对列名、类型和指标方法 |
| `batchId / generation` | 一次逻辑维护的稳定批次号及开始顺序。重试沿用二者，新提交的独立维护语句另分配。按预留顺序判定新旧，不依赖结束时间或墙钟，不推断源端快照顺序 |
| `Snapshot` | 完整 K、批次、代次、采集时间、发布时间、非负行数及可选的单列 NDV 组。缺失与零分开存储 |
| `Decision` | 字段、原生值、托管值和版本、有效结果、来源、策略版本、拒用原因。预取命中、选源采用和扫描消费分别记录，禁止向异权用户暴露数据 |

**分层契约**　先用 M01–M03、M19 得到已授权的对象和范围，再由 M20 返回有效代次，M03 纯编码生成 K。M03 不持有数据库连接，不能自行决定有效代次。P1-01 可用可控代次输入验证编码，P1-02 仅接受来自控制记录的有效版本，M22 检查后才可读写。避免用待生成的 K 反查对象代次。任务及重试始终携带原绑定。

**限制**　MySQL 普通表句柄不能证明不可变数据快照。按 D3 继续冻结实验数据，前后核对指纹。未登记的外部 DDL、DML、透传 SQL 或配置热切换没有可靠自动检测保证。变更窗口须先隔离维护和托管读取，完成换代后才能使用。

<a id="publication"></a>

### 3.2　存储、并发与发布确认

[D10](decisions.md#p1-02-start) 的单键当前版和非循环序列继续使用。[D20](decisions.md#d20) 另增独立对象控制记录。下表区分 1.2 既有字段、1.2 迭代迁移和 1.5 计划。控制表、迁移与回退见 [M20](#m20)。

| 字段 | PostgreSQL 类型与约束 | 用途 |
| --- | --- | --- |
| `scope_key` | `bytea PRIMARY KEY`，实验范围的受控短键 | 存放完整 K 的规范编码，精确匹配 |
| `object_id`、`object_epoch` | 1.2 迭代新增关联，其中代次为正整数 | 与 K 的对象及代次严格一致。允许按受管对象定位过期统计，避免解码所有权限键 |
| `generation`、`batch_id` | `bigint NOT NULL`、`text NOT NULL` | 开始时以 `nextval` 预留正代次。批次 ID 由无前导零的十进制代次、冒号和随机 UUID 构成。UUID 使用 8-4-4-4-12 位十六进制分组，版本 4、变体 2，校验时忽略十六进制字母大小写。重放须保留原 ID |
| `collected_at`、`published_at` | `timestamptz NOT NULL` | 记录采集完成和发布时点，仅用代次排序 |
| `row_count` | `bigint NOT NULL CHECK (row_count >= 0)` | 保留原始整数，构造 Trino 估计时再转浮点 |
| `column_name`、`type_signature`、`ndv`、`method` | `text, text, bigint, text`，四项全空或全有，NDV 非负 | 1.5 追加。只采行数的新版清空整个列组，不拼接旧 NDV |

1. **开始**　真实执行获准后，按 [M22](#m22) 核对计划绑定及控制行，预留一次序号。固定 `queryId`、K、对象代次、来源、批次和指标。允许序列空洞，规划阶段不发号。
2. **暂存**　在 coordinator 的统计完成回调中核对一份无分组结果，复制数值并固定采集时间。不得保留页、连接或事务对象。
3. **发布**　在一个 `READ COMMITTED` 事务内先按 M22 锁定有效控制行并核对原绑定，再以 `scope_key` 为冲突目标执行条件 UPSERT。仅当新 `generation` 更大时整行替换。未写入时持锁核对当前行，然后回滚这个无修改事务。同代同批同载荷为幂等成功，保留原发布时间。同代不同载荷报冲突。较小代次记为已被取代，禁止倒写。
4. **确认**　提交前失败回滚。若发出提交后应答丢失，用新连接按原键和批次复核。能确认已发布则完成，已有更新代次则不再重发。无法判断时记录“提交结果未知”，禁止新分配代次盲目重试。

**确认边界**　若控制记录确证代次失效，返回 `INVALIDATED`，历史是否生效单独保留未知。控制状态无法确认时返回 `UNKNOWN`。以下分类针对有效对象。`PUBLISHED` 表示已获提交应答或换连接查到了原批次同一载荷。原样重放返回 `DUPLICATE`。若已有更大代次，返回 `SUPERSEDED`，无法证明旧批次过去是否生效。复核遇到旧值、缺行、无效行、读库错误或预算耗尽均返回 `UNKNOWN`。可保留原 `Measurement` 后续单独调用 `confirmBatch`，该方法只读。当前表不能用于历史恢复。

**时间与键**　1.2 的输入 `Measurement` 是 `Batch`、UTC 采集时刻和非负行数。采集时刻截到微秒，避免数据库时间精度引起重放误判。`Snapshot` 追加数据库生成的 `publishedAt`，该值表示写入时点，不用于排序。整张表的完整 K 来自 M03，必须先完成授权。装配与 Trino 请求生命周期归 1.3。

**D11 方案 A 已批准**　[统计写算子](../../core/trino-main/src/main/java/io/trino/operator/StatisticsWriterOperator.java#L133)调用统计写入回调时，[Trino 自动提交](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1276)尚未完成。回调只暂存。M11 在原事务提交成功后调用 [`publish`](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L136)，分别判定库内发布结果和语句终态。发布开始前收到取消，丢弃暂存结果。发布过程中取消或断线，按原批次复核，不能从语句失败推断统计库已回滚。

| 统计库证据 | 本批次结论 | 维护语句处理 |
| --- | --- | --- |
| `PUBLISHED` 或 `DUPLICATE` | 已确认发布或原样重放 | 仅在未取消、未失败且满足原生完成条件时允许成功 |
| 明确未提交或同代冲突 | 本次发布失败 | 报告失败，保留已有完整版本 |
| `UNKNOWN` | 当前无法证明已发布或未发布 | 不报成功。保留原测量，只读复核，不重新发号或盲重试 |
| `SUPERSEDED` | 更新代次已生效，旧批次是否曾生效无法推断 | 不报本批次已确认发布，不覆盖新版 |
| `INVALIDATED` | 已证实对象失效或换代，独立于同对象的采集排序 | 拒绝本次发布，不重新绑定，不推断历史提交结果 |

所有分支均遵循[取消和断线规则](decisions.md#p1-03-start)。复核只更新批次证据，已取消或失败的 Trino 终态不可逆。

### 3.3　方案 1 选源真值表

[D17、D26](decisions.md#d26) 将下表限定为本项目的实验对照。1.4 前复核 SEP 新证据。保留原始统计，统一在 M14、M17 合并。

输入按原生下推预计算、当前关系的 connector 原始统计、可用托管快照、Trino 后续推估的顺序处理。以原始 `Estimate.isUnknown()` 判断缺项，不能用展示值反推原生来源。

| 条件 | 行数或 NDV 处理 | 诊断建议值 |
| --- | --- | --- |
| 已启用预计算，且扫描节点已有估计 | 直接用节点值，不再叠加整表统计 | `PRECALCULATED` |
| 关系不等价、权限不明、代次失效 | 禁止复用。不得读取其他范围以尝试匹配 | `RELATION_MISMATCH / SCOPE_DENIED / STALE` |
| 无记录、超时、记录损坏 | 保留原生已知项，未知项交给引擎 | `MISS / TIMEOUT / INVALID` |
| 原生字段已知，包括合法零 | 原样保留，不能按新旧或大小替换 | `NATIVE_KNOWN` |
| 原生未知、对应托管字段合格 | 只补该字段，标记实际采用版本 | `MANAGED_FILL` |
| 合并使关联组矛盾 | 撤销本次组内补入值，恢复原生组，无关字段不变 | `INCONSISTENT_GROUP` |

对已有行数 `R`、NDV `D`、空值比例 `f` 检查 `0 ≤ D ≤ R`、`0 ≤ f ≤ 1` 与 `D ≤ R × (1 − f)`。只使用已知量。补行数后若与其他列已知 NDV 冲突，也要撤销该行数。近似值越界保留证据并回退，不截断伪装成实测值。`R=0` 时仅容许未知或零 NDV。缺失 `f` 时由[扫描规则](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L110)推估，推估值不算本阶段采集结果。

<a id="modules"></a>

## 4　子模块设计

每个模块的源码编号可跳到附录，测试编号可跳到拟增或拟改的测试方法。图内为建议实施路径。调用现有函数并不意味着要修改该函数。

### 4.1　步骤 1.1 · 统计对象与测试权限范围

P1-01 在 `feature/phase1-statistics-scope` 扩展 M01–M03，新增 [M19](#m19)。先交付可信绑定、K 编码与固定样例，供 P1-02 在其原分支核对。

<a id="m01"></a>

#### M01　统计对象与范围

[前置依赖与状态](progress.md#p-m01)　 · 　**源码**　[N01](#n01) [N02](#n02) [N15](#n15) [C01](#c01) [C02](#c02) [C23](#c23) [R01](#r01)　 · 　**测试**　[T01](#t01) [T27](#t27)

```mermaid
flowchart LR
  A["TableHandle"] --> B["MySqlMetadata"]
  B --> C{"普通表且行集不变？"}
  C -->|是| D["远端身份与列绑定"]
  D --> E["Target"]
  C -->|否| F["拒绝采集或跳过读取"]
```

**已批准范围**　[D7](decisions.md#approved) 包含 [N01](#n01)、[C01](#c01) 和 [C02](#c02)。新增默认方法与转发实现一起验证，未接入的 connector 仍返回空。实际 MySQL 装配在 M08 完成。 [D23](decisions.md#d23) 增加可选可信绑定。默认空，既有目标描述与三个转发层保留。当前 [MySqlMetadata](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlMetadata.java#L56) 的对象核验与 M19 身份校验分别执行。

**输入与输出**　当前 catalog 和句柄交给 MySQL 的 `getManagedStatisticsTarget`，返回远端对象、逻辑名称、行集及可追溯的列绑定。其余 connector 默认返回空。核心只使用 SPI 描述，不依赖 JDBC 实现类。

**实现**　先区分 procedure、命名关系和查询关系，再核对 `isSynthetic()`、额外引用、授权代理。只放行实验登记的普通表和能逐列映射的直接投影。命名关系本身不能证明是普通表，维护前须核查源端对象类型，排除视图及未验证的分区表。用 `asPlainTable().getRemoteTableName()` 取实际分量，保留缺省 schema 语义。原表指纹与当前投影分开。

**验收**　同逻辑名、不同远端对象分开。过滤、表达式投影、额外表引用或代理不明不得产生合格目标。再验证原表与单纯裁列投影能指向同一代次。

<a id="m02"></a>

#### M02　管理员权限映射

[前置依赖与状态](progress.md#p-m02)　 · 　**源码**　[N03](#n03) [N04](#n04) [N16](#n16) [N23](#n23) [C25](#c25)　 · 　**测试**　[T02](#t02) [T15](#t15) [T16](#t16)

```mermaid
flowchart LR
  A["身份与目标"] --> B["按管理员映射查找"]
  F["版本化清单"] --> B
  B --> C{"唯一、有效、固定身份一致？"}
  C -->|是| D["Scope 与数据代次"]
  C -->|否| E["拒用原因"]
```

**已批准范围**　[D8](decisions.md#approved) 使用 [W、R、X 三类受控身份](acceptance.md#environment)。按实验登记真实授权、映射生效及失效时点和数据代次，使用受控时钟覆盖到期边界。

**输入与输出**　可信集群配置、会话身份、catalog 和对象共同查找映射。每行至少含身份、租户、对象范围、行策略版本、列掩码版本、固定身份模式、数据源绑定版本、预期服务身份、共同可见范围标识、维护资格、映射版本、有效期和数据代次。

**实现**　管理员校验实际权限后签发范围标识。整体读取同一版本清单，拒绝重复键和缺字段。缺失、歧义、过期时业务查询回到原生，显式采集报错。不可由 SQL、客户端自报租户或相似用户名推断权限相同。

**验收**　同身份冲突映射、代理或身份未知、当前时点达到有效期上界分别拒用。正例为维护人 W 与业务读者 R 拥有相同数据可见范围，但 R 没有维护资格。

<a id="m03"></a>

#### M03　复用资格与缓存键

[前置依赖与状态](progress.md#p-m03)　 · 　**源码**　[N03](#n03) [N15](#n15) [C23](#c23) [R02](#r02)　 · 　**测试**　[T02](#t02) [T15](#t15) [T27](#t27)

```mermaid
flowchart LR
  A["Target"] --> C["核对对象与有效权限"]
  B["Scope、来源与冻结代次"] --> C
  O["M20 有效对象版本"] --> C
  C -->|范围可证| D["规范键 K"]
  D --> E["发布键与读取键"]
  D --> F["查询内缓存键"]
  C -->|不确定| G["禁止共享"]
```

**契约**　`resolve(access, session, catalog, binding, operation)` 返回授权范围或拒用原因。`Scope.object()` 定位物理对象，`keyFor(scope, version)` 复核对象、映射和有效期，编码来源、对象 UUID 及正代次。旧入口已移除。详见 [K V2 固定样例](../handover/phase1/P1-01-iteration.md#vectors)。W、R 身份不同可以同键，二者可见范围必须一致。映射版本变化隔离旧记录。禁止用 `JdbcTableHandle.equals`、`toString()` 或原 SQL 作持久化身份。

**实现**　先判断资格，再查托管缓存。实验正例只放行无行过滤、无掩码、实际身份已核实且无代理的整表范围。即使清单误配为同一个范围标识，实际策略不符也要拒用。原生 JDBC 缓存只保留原始统计。查询内快照不能用于其他身份，实验中变更映射须先撤销旧代次并终止受影响的在途复用。

**验收**　按 W→R→异租户 X→R 次序访问，X 取不到 W 的版本。逐次改变集群、租户、行策略、列掩码、固定源端身份、来源、映射版本、数据代次、对象代次，分别断言拒用或不同键，且查库与缓存结论相同。

<a id="m19"></a>

#### M19　固定源端身份与真实连接核验

[前置依赖与状态](progress.md#p-m19)　 · 　**源码**　[N02](#n02) [N03](#n03) [N08](#n08) [N14](#n14) [N15](#n15) [N16](#n16) [N23](#n23) [C05](#c05) [C21](#c21) [C22](#c22) [C23](#c23) [C25](#c25)　 · 　**测试**　[T01](#t01) [T02](#t02) [T13](#t13) [T15](#t15) [T16](#t16) [T23](#t23) [T24](#t24) [T27](#t27) [T30](#t30)

```mermaid
flowchart TB
  A["认证、原始及当前身份"] --> B["检查代理、额外凭据与固定配置"]
  B --> C["Coordinator 核实账号、角色、实例及完整原表"]
  C --> D["SPI 可选可信绑定"]
  D --> E["投影、下推、任务序列化和重试保留执行约束"]
  E --> F["Worker 实际 JDBC 连接在执行 SQL 前核验"]
  F --> G{"与绑定一致？"}
  G -->|是| H["允许受保护扫描"]
  G -->|否或未知| I["拒绝并回收连接，禁止发布"]
```

**P1-01 增量**　[QuerySessionSupplier](../../core/trino-main/src/main/java/io/trino/server/QuerySessionSupplier.java#L73) 在建立会话时区分认证、原始、当前身份。核查两段代理关系，不能只比较最后两个用户名。缺失可信认证证据不得用用户自报值补齐。MySQL 校验固定账号配置，若允许用户级凭据透传或配置了 [ExtraCredentialProvider](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/credential/ExtraCredentialProvider.java#L45) 的用户或密码覆盖，拒绝托管资格。即使额外用户名恰好相同也要拒绝。避免改变普通 JDBC 连接语义。

**可信绑定**　D23 的 `ConnectorMetadata.getManagedStatisticsBinding(session, tableHandle)` 默认返回空，三处委托已同步。`ManagedStatisticsBinding(target, source, scanHandle)` 分离完整原表、已核实的 `Source(version, instanceId, account, roles)` 与受保护句柄。普通 target 不能进入授权接口。受保护句柄仅附带来源约束摘要，Worker 用本地配置和实际连接再核验。正式开关和工厂留给 M08。[实际类和方法](../P1-01.md#iteration)

**执行连接**　沿 [DriverConnectionFactory.openConnection](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DriverConnectionFactory.java#L56) 至 [JdbcPageSource](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L114) 追踪实际连接。用于对象核实及受保护采集的连接在执行前核验 `CURRENT_USER()`、`CURRENT_ROLE()`、`@@proxy_user` 及 `@@server_uuid`，`USER()` 仅辅助比对。角色与数据可见性还需真实策略校验。实例 UUID 结合受控来源版本，不能单独作为对象证明。参见 [MySQL 身份函数](https://dev.mysql.com/doc/refman/8.0/en/information-functions.html)、[代理账户](https://dev.mysql.com/doc/refman/8.0/en/proxy-users.html)、[实例标识](https://dev.mysql.com/doc/refman/8.0/en/replication-options.html)。

**重试与拒绝**　[MySqlConfig](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlConfig.java#L25) 默认开启自动重连。托管路径关闭透明重连或在无法确保时拒绝准入，重建、复用和任务重试均复核实际连接。不能保持校验标识的优化须禁用该次下推或拒绝托管，禁止静默丢失约束。执行期发现身份不符不得继续访问错误身份的数据。第一验收点可用受控描述和真实连接验证，第二点要证明正式采集路径实际经过校验。

### 4.2　步骤 1.2 · 独立 PostgreSQL 发布与读取

P1-02 在 `feature/phase1-statistics-store` 基于 P1-01 的 `develop` 合入提交扩展 M04–M07，新增 [M20](#m20)、[M22](#m22)。1.2 验收合入后进行联合回归，真实 DDL 调用留给 M21。已实现的[七个文件和五个提交](../P1-02.md#iteration)、[控制接口和恢复顺序](../handover/phase1/P1-02-iteration.md)与[本轮验收材料](acceptance.md#store-iteration)分开记录。

<a id="m04"></a>

#### M04　最小存储模型

[前置依赖与状态](progress.md#p-m04)　 · 　**源码**　[N05](#n05) [N06](#n06) [N18](#n18) [C03](#c03)　 · 　**测试**　[T03](#t03)

```mermaid
flowchart LR
  A["K 与人工行数"] --> B["校验非负整数"]
  B --> C["Measurement"]
  S[("代次序列")] --> C
  O["M20 已绑定对象版本"] --> C
  C -->|事务发布| D[("当前版本表")]
  D --> E["回读 Snapshot 和发布时间"]
```

**交付**　按[存储契约](#publication)部署独立 schema 内的序列和行数表。由维护流程一次部署 DDL，业务查询不得建表或迁移。1.2 先用人工记录，测试无需启动 MySQL。1.2 迭代在已部署的 001 之上单独迁移，加入 [N18](#n18)，保留原有行数精度及版本排序。

**实现**　复用根 POM 已管理的 PostgreSQL 驱动版本。业务 MySQL 连接与统计库连接分离，只有 coordinator 拿到统计库凭据。读写显式列名和参数绑定，凭据不得出现在日志或测试证据。

**验收**　负行数、缺主键、缺代次、缺采集时间应失败。以 0 和 18,000 做合法输入，核对完整 K、行数、代次和带时区时间。检查没有额外历史表。

<a id="m05"></a>

#### M05　原子发布与回滚

[前置依赖与状态](progress.md#p-m05)　 · 　**源码**　[N06](#n06) [N19](#n19)　 · 　**测试**　[T03](#t03) [T20](#t20)

```mermaid
flowchart LR
  A["写连接"] --> F1["M22 锁定并核验控制行"]
  F1 -->|同代有效| B["整行条件写入"]
  F1 -->|已失效| X["不写入"]
  B --> C["提交前屏障"]
  C -->|提交| D["新版本可见"]
  C -->|故障| E["回滚保留旧版"]
  F["独立读连接"] -.-> C
```

**契约**　`publish(measurement)` 返回 [M06](#m06) 的分类结果。提交前故障或同代冲突抛出异常。一次事务写入所有适用值及版本。禁止先删旧行再另开事务写新行。

**测试编排**　发布 V1。写连接写 V2 后在提交前用同步屏障暂停。另一连接在新的读事务只能读 V1。分别放行提交和抛错回滚，读者应分别见到 V2、V1。首次发布失败应查不到记录。不要用固定等待时间代替先后控制。

**异常**　发送提交后连接断开时按 M06 核对不确定结果，不能直接认定回滚成功。

<a id="m06"></a>

#### M06　幂等与乱序保护

[前置依赖与状态](progress.md#p-m06)　 · 　**源码**　[N06](#n06) [N19](#n19)　 · 　**测试**　[T03](#t03) [T20](#t20) [T26](#t26)

```mermaid
flowchart TB
  A["真实执行前预留"] --> K{"发布时仍为有效对象版本？"}
  K -->|已失效| X["INVALIDATED"]
  K -->|有效| B{"比较来者与当前代次"}
  B -->|更大或无记录| C["条件写入"]
  C -->|提交应答成功| H["PUBLISHED"]
  C -->|提交异常| I{"新连接复核原批次"}
  I -->|当前行精确匹配| H
  I -->|已有更新代次| D
  I -->|无法确认| J["UNKNOWN，禁止盲重试"]
  I -->|同代载荷不符| G
  B -->|更小| D["已被取代，保持现值"]
  B -->|相同| E{"批次和载荷相同？"}
  E -->|是| F["幂等确认"]
  E -->|否| G["冲突，保留原值"]
```

**契约**　`reserveBatch` 只在一次逻辑维护开始时获取序号。任务重试或回调重放沿用原批次。结果区分 `PUBLISHED`、`DUPLICATE`、`SUPERSEDED`、`INVALIDATED`、`UNKNOWN`，同代异值报错。维护人应能获知哪个批次未成为当前版。

**实现**　图表示事务判定语义。核验并锁定控制行后执行原子条件写，未更新再分类，避免先查后写。重试比较固定的采集载荷，排除数据库生成的发布时间。应答异常用新连接核验，确定未提交才允许原批次重试。

**验收**　A 先开始、B 后开始，先完成 B 再完成 A，仍读 B。重复 B 不改变发布时间。篡改同代行数须失败。较新 C 回滚后 B 仍适用。

<a id="m07"></a>

#### M07　已发布版本读取

[前置依赖与状态](progress.md#p-m07)　 · 　**源码**　[N06](#n06) [N19](#n19)　 · 　**测试**　[T03](#t03) [T20](#t20) [T26](#t26)

```mermaid
flowchart LR
  A["已授权的键集合"] --> B["去重和参数绑定"]
  B --> C[("有效控制行与当前统计联查")]
  C --> D{"键和载荷合法？"}
  D -->|是| E["按 K 返回 Snapshot"]
  D -->|否| F["不返回该键，保留其他有效行"]
```

**契约**　`readPublished(keys)` 或 `readPublished(keys, remaining)` 比对完整 K 及同一读取视图中的有效控制行，不查同名、旧代次或其他租户。空集不借连接。结果以 K 索引，缺项与已测得的零可区分。

**实现**　`ScopeKey.encoded()` 的完整字节同时用于绑定和结果匹配。在原批读上联查对象状态和代次，单次参数化批读只返回有效且已提交的行。[Batch 构造器](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L353)统一校验代次前缀和完整 UUID。`decode` 同时检查两个时间及行数。损坏行与缺项均不进入结果，其他合法键继续返回不可变快照。1.5 再校验列组。连接、执行和取回共用读预算，调用方可传入更短的剩余时间。

**验收**　混合正确键、旧映射键、未命中和损坏记录，只有完整且适用的值进入 M12。两次独立事务在刷新前后分别读取，不能观察到跨版本拼接。

<a id="m20"></a>

#### M20　对象控制表、代次与恢复

[前置依赖与状态](progress.md#p-m20)　 · 　**源码**　[N03](#n03) [N05](#n05) [N17](#n17) [N18](#n18) [N19](#n19)　 · 　**测试**　[T03](#t03) [T17](#t17) [T18](#t18) [T19](#t19) [T20](#t20) [T21](#t21) [T27](#t27) [T28](#t28) [T29](#t29)

```mermaid
stateDiagram-v2
  [*] --> ACTIVE: 核实来源并绑定新对象
  ACTIVE --> INVALIDATING: DDL 前换代并保存操作标识
  INVALIDATING --> INVALID: 确认删除
  INVALIDATING --> ACTIVE: 核实变更结果后按新代次启用
  INVALIDATING --> QUARANTINED: 源端结果不明
  QUARANTINED --> ACTIVE: 恢复核实后绑定新代次
  QUARANTINED --> INVALID: 确认对象已删除
  INVALID --> ACTIVE: 同名重建后重新绑定
```

**P1-02 增量**　用独立迁移 `002-object-lifecycle.sql` 在 001 之上新增 `managed_stats.object_state`，扩展当前表关联。至少维护受管对象唯一标识、受控来源版本、可检索的 catalog/schema/表与精确远端分量、有效正代次、状态、当前操作标识。按作用范围建立唯一性和查询索引，避免对不透明 K 全表解码。所有指向同一受管对象的权限键共享控制记录。禁止按 W、R 逐人换代。冻结实验对象清单，DDL 期间禁止同一范围并发注册绕开控制。

**实现落点**　[对象管理接口](#n17)通过 `store.objects()` 获取。`register` 按同一集群、实例、远端三分量登记全部逻辑别名，`resolve` 只读核验来源版本、别名、管理员数据代次及状态。控制行按物理唯一键去重，别名以 JSONB 数组保存并用 GIN 检索，独立权限键无需全表解码。控制编辑短事务以表级 `SHARE ROW EXCLUSIVE` 串行化范围选择与注册，受影响行按 UUID 排序锁定。在办操作未清时暂停同集群新注册，覆盖未登记的改名目标。不同对象的登记与换代也可能互相等待。普通读取不加行锁，发布只锁本次对象和当前统计行。

**状态协议**　只有 `ACTIVE` 且绑定一致可授予版本。持锁递增 `objectEpoch` 与写入 `INVALIDATING`、操作标识在同一短事务提交。多对象按稳定顺序锁定源和目标。完成操作必须比较原操作标识及代次，迟到通知不得重新激活更新状态。确认未发生源端变化时也按新代次重新核实，不恢复旧代次。结果不明或重启后遗留的在办记录一律隔离，核实源端终态及无在途操作后才可恢复，不能按超时自动放行。

**调用结果**　仅 `beginChange` 本次直接返回 `Change` 允许后续 DDL，`Blocked`、异常或恢复得到的令牌均不放行。完成时必须提供整组对象。空别名列表注销该对象，非空列表按原对象全量核验。变更来源、逻辑名称或数据代次时先注销再登记。重启由 `pendingChanges` 查找遗留，先 `quarantine` 再经人工核实 `reconcile`，防止旧回调解除隔离。最终登记的回执丢失时，按[独立连接观测](../handover/phase1/P1-02-iteration.md#receipt)区分已登记与仍在办。客户端异常不能证明事务回滚，也不能授权重放 DDL。

**迁移和回退**　停用并排空旧调用，保留备份和版本证据。按部署流程迁移，旧 K 只作隔离记录，禁止推测来源并回填有效代次。重新核实来源、映射与冻结窗口后，以新 K 重新采集。保留 D10 序列和当前表，过期统计按对象及代次分批清理，控制行或等价的不可复用代次依据须保留。失败时关闭托管，普通查询使用原生路径。恢复旧部署须隔离已失效记录，不允许旧写者与新控制协议并行。

<a id="m22"></a>

#### M22　对象失效与发布、批读及复核的并发保护

[前置依赖与状态](progress.md#p-m22)　 · 　**源码**　[N03](#n03) [N06](#n06) [N17](#n17) [N19](#n19)　 · 　**测试**　[T03](#t03) [T17](#t17) [T20](#t20) [T21](#t21) [T26](#t26) [T28](#t28)

```mermaid
sequenceDiagram
    participant A as 旧采集
    participant D as Trino DDL
    participant O as 对象控制行
    participant S as 当前统计表
    A->>O: 核实 epoch 7 并预留 generation 101
    D->>O: 锁定并提交 epoch 8 失效状态
    D->>D: 源端变更或同名重建
    D->>O: 核实后按新版本绑定
    A->>O: 发布事务锁定并核对原 epoch 7
    O-->>A: INVALIDATED，禁止写入
    O->>S: 新查询仅匹配当前有效对象及完整 K
```

**P1-02 增量**　仅删除统计记录不能保护 DDL。现有 [UPSERT](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L58) 在主键缺失时允许插入。以下约束适用于首次发布、同批重放、清理后迟到写和普通刷新。

1. 预留时先核对原对象、来源和版本，在短事务内绑定有效代次、K 与固定批次。不得把已解析的旧计划改绑到新对象。扫描过程中不占用控制锁。
2. 发布时在同一 `READ COMMITTED` 事务先锁定对象控制行（如 `SELECT … FOR UPDATE`），按固定顺序核验完整关联、状态与代次，再进行 D10 条件 UPSERT、同代比较和提交。所有写者和失效者使用相互冲突的锁，[行锁语义](https://www.postgresql.org/docs/18/explicit-locking.html)须用真实并发验证。
3. 若发布先提交，后续 DDL 使其不可再用。若失效先提交，旧任务不得插入或更新，即使当前行已清理。明确换代返回 `INVALIDATED`，无法核实的提交保持 `UNKNOWN`，禁止覆盖或补发。控制记录不存在时不得自动创建有效对象。缺行或活动控制行的绑定无法核实（含纯空白的集群、来源版本或远端表）时，预留抛出包含 `UNKNOWN` 的 SQL 异常且不发号，发布和复核返回 `UNKNOWN`，批读只过滤相关键。见 [R02](acceptance.md#p1-02-r02)。缺表或读库异常由调用方处理，复核失败仍归入 `UNKNOWN`。
4. 批读与新连接复核须在一致视图中联查有效对象和统计，区分不适用与零。提交回执丢失只按原测量复核，核验结果不推断过去是否曾生效。持锁、建连、写入和自动复核共用剩余预算。详见 [T20 时序](acceptance.md#ddl-races)。

### 4.3　步骤 1.3 · MySQL 表过程采集与对象保护

P1-01、P1-02 的改造依次合入 `develop` 并复验后，从最新 `develop` 重建 `feature/phase1-mysql-analyze`。第一验收点完成 [M08](#m08) 注册与开关、[M21](#m21) 真实 DDL，联调已交付的 M19、M20、M22。经 P1-00 复核和负责人确认后，第二验收点完成 M08 参数装配和 M09–M11。见[分支交接与两个验收点](implementation.md#iteration)。

<a id="m08"></a>

#### M08　MySQL 表过程、参数与双层开关

[前置依赖与状态](progress.md#p-m08)　 · 　**源码**　[N02](#n02) [N04](#n04) [N08](#n08) [N12](#n12) [N13](#n13) [N14](#n14) [C04](#c04) [C05](#c05) [C09](#c09) [C12](#c12) [C13](#c13) [C14](#c14) [R03](#r03)　 · 　**测试**　[T04](#t04) [T11](#t11) [T12](#t12) [T13](#t13) [T14](#t14) [T22](#t22) [T29](#t29)

```mermaid
flowchart LR
  A["MySQL catalog 配置"] --> B{"catalog 启用？"}
  B -->|否| C["不注册，沿用原生行为"]
  B -->|是| D["注册 COLLECT_STATISTICS"]
  D --> E{"Coordinator 总开关？"}
  E -->|关| F["拒绝托管执行"]
  E -->|开| G["过程解析及实验参数校验"]
  G --> H["M09 完成维护准入"]
```

**注册**　[JdbcModule](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L66) 提供默认空表过程集合，`JdbcConnector.getTableProcedures` 与 `getProcedures`（CALL）分开。由 MySQL 单独绑定过程和 `MySqlMetadataFactory`，保留 [DefaultJdbcMetadataFactory](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadataFactory.java#L46) 的事务缓存和监听器。其他 JDBC 不注册。第一验收点仅验证开关、装配和保护，尚不能完成的采集请求显式拒绝。

| Coordinator | catalog | 过程与托管效果 |
| --- | --- | --- |
| 关 | 关 | 不注册，原生统计，该范围不访问统计库 |
| 关 | 开 | catalog 可注册，Coordinator 拒绝执行，不访问统计库 |
| 开 | 关 | 不注册，原生统计，该 catalog 不访问统计库 |
| 开 | 开 | 仅表示可继续核验，须通过身份、权限、对象及事务检查 |

两处配置均为 `managed-statistics.enabled`，默认 `false`。总开关只在 Coordinator，Worker 使用本地 catalog 配置和可信执行约束，禁止持有统计库凭据。保留原生对象解析和访问控制错误顺序。能到达注册检查时，未注册返回 `PROCEDURE_NOT_FOUND`，已注册但总开关关闭返回 `NOT_SUPPORTED`。不得因后台探测、预取或 DDL 处理绕过关闭条件。

**参数**　D19 的[实验 SQL](acceptance.md#replay)只允许以下组合。1.3 为 `experimental_mode => 'ROW_COUNT'`，禁止带 `columns`。1.5 新增 `'ROW_COUNT_NDV'` 且要求 `columns => ARRAY['i_manager_id']` 或经 D1 复核的同等单列。校验显式传参及实际值，拒绝无参数、空值、空数组、重复或未知列、非法组合和 `WHERE`。不使用空数组表示行数。普通 `ANALYZE`、MySQL `ANALYZE TABLE` 及其他表过程不变。正式语义见[开放条件](../hbo-design/design-v1.md#mysql-public)。

<a id="m09"></a>

#### M09　维护身份与执行准入

[前置依赖与状态](progress.md#p-m09)　 · 　**源码**　[N02](#n02) [N03](#n03) [N15](#n15) [C03](#c03) [C06](#c06) [C13](#c13) [C14](#c14) [R04](#r04)　 · 　**测试**　[T05](#t05) [T13](#t13) [T15](#t15) [T16](#t16) [T22](#t22)

```mermaid
flowchart TB
  A["visitTableExecute 解析及原生表过程授权"] --> B["仅受信任的已启用 MySQL 普通表"]
  B --> C["全列 SELECT、目标表 INSERT、维护资格"]
  C --> D["M19 固定身份、M01 原表、M03 有效范围"]
  D --> E{"独立自动提交且无过滤或掩码？"}
  E -->|否| F["拒绝，无发号或采集"]
  E -->|是| G["传递经核实的采集描述"]
```

**授权路径**　保留 [visitTableExecute](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L1186) 的对象解析、`checkCanExecuteTableProcedure` 和 `analyzeTableExecute` 的过滤、掩码及参数校验。阶段 1 拒绝视图、物化视图、重定向、分区及无法证明整表的句柄。文件访问控制的[系统层](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/security/FileBasedSystemAccessControl.java#L1043)及[连接器层](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/security/FileBasedAccessControl.java#L704)表过程检查为空，必须追加 D22。全列检查包含投影省略的原列，管理员清单不能代替真实授权。Trino INSERT 是维护资格限制，不向 MySQL 业务表写数据。

**执行前**　[MetadataManager.getTableHandleForExecute](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L333) 将权限、过程、参数和重试模式交给 MySQL。只接受已注册过程及 D23 正向能力描述，不能按名称分流任意插件。分析阶段不发号、不写库，无有效自动提交事务或显式事务均拒绝。任务重试沿用逻辑批次，不能保持身份和原批次的重试模式不得静默降级。

<a id="m10"></a>

#### M10　统计聚合计划与表过程结果

[前置依赖与状态](progress.md#p-m10)　 · 　**源码**　[N13](#n13) [N21](#n21) [C06](#c06) [C14](#c14) [C15](#c15) [C16](#c16) [C17](#c17) [C18](#c18) [C21](#c21) [C24](#c24) [R05](#r05) [R06](#r06)　 · 　**测试**　[T04](#t04) [T05](#t05) [T13](#t13) [T14](#t14) [T22](#t22) [T23](#t23) [T30](#t30)

```mermaid
flowchart TB
  A["createTableExecutePlan"] --> B{"可信托管采集描述？"}
  B -->|其他过程| C["保留 SimpleTableExecute 或 TableExecute 和 TableFinish"]
  B -->|是| D["原表 TableScan 与无分组 Aggregation"]
  P["StatisticsAggregationPlanner"] --> D
  D --> E["StatisticsWriterNode 托管目标"]
  E --> F["Coordinator 校验并移交 M11"]
  E --> G["投影为 metric_name 和 metric_value"]
```

**为什么单独规划**　普通 Coordinator 表过程调用 `executeTableExecute`，分布式路径经 `beginTableExecute`、PageSink、`finishTableExecute`。现有 [执行模式](../../core/trino-spi/src/main/java/io/trino/spi/connector/TableProcedureExecutionMode.java#L46) 没有“读取但禁止过滤”的独立工厂，JDBC 也没有对应的[表过程写入实现](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorPageSinkProvider.java#L68)。M09 显式拒绝过滤，M10 在普通表过程计划分支之前消费可信描述。不得同时调用普通表过程和原生 ANALYZE 的开始、完成回调。

**适配**　从 [createAnalyzePlan](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L419) 提取共用扫描和聚合构造，保留原生语句、权限和查询类型。`StatisticsAggregationPlanner` 为 `ROW_COUNT` 构造 `count(*)`，使用原表、无分组描述。`BeginTableWrite` 和 `LocalExecutionPlanner` 分辨新目标，规划时只转换描述，执行时由 Coordinator 统计写算子移交。原生 rows 单列经专用结果适配输出 `metric_name VARCHAR` 和 `metric_value BIGINT`，行数指标为 `row_count`。结果页不表示统计已提交。验证分片、序列化、计划打印和匿名化，禁止将身份凭据放入计划。

**执行取证**　[MySqlClient](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L325) 有 count 聚合改写规则。允许在身份约束不丢失时下推。分别保存真实远端 SQL、Trino 计划、源扫描量、返回行数及传输量，禁止按规则存在推定已下推。空表返回已知零。

<a id="m11"></a>

#### M11　执行、暂存及事务后发布

[前置依赖与状态](progress.md#p-m11)　 · 　**源码**　[N04](#n04) [N09](#n09) [N10](#n10) [N22](#n22) [C06](#c06) [C07](#c07) [C08](#c08) [C09](#c09) [C18](#c18) [C19](#c19) [R06](#r06) [R09](#r09)　 · 　**测试**　[T05](#t05) [T06](#t06) [T11](#t11) [T13](#t13) [T20](#t20) [T22](#t22) [T24](#t24) [T25](#t25) [T26](#t26) [T28](#t28)

```mermaid
flowchart TB
  A["真实调度前核验、M22 预留一次"] --> B["统计写算子暂存一份测量"]
  B --> C["清理前一次移交"]
  C --> D{"清理和 Trino 自动提交成功？"}
  D -->|否| F["失败，放弃发布"]
  D -->|是| G{"出队时仍允许发布？"}
  G -->|已取消| H["不写库，保留取消"]
  G -->|是| I["有界执行器调用 M22 和 M05"]
  I --> J["按原测量确认结果"]
  J --> K{"已确认、已消费且未失败或取消？"}
  K -->|是| L["允许 FINISHED"]
  K -->|否| M["等待必要条件或保留失败和取消"]
```

**发号**　[QueryExplainer](../../core/trino-main/src/main/java/io/trino/sql/analyzer/QueryExplainer.java#L186) 只在部分规划路径过滤 `BeginTableWrite`。不要依赖优化器防止副作用。在 [SqlQueryExecution.start](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L439) 确认真实维护、进入启动状态且尚未启动调度器时，复核事务、身份、对象与取消状态。按 M22 一次预留。普通 EXPLAIN、仅生成计划和分析验证均不得发号、采集或发布，本阶段拒绝对托管维护执行 EXPLAIN ANALYZE。

**暂存**　仅接受一份无分组、描述和句柄相符的结果。行数为单位置、非空、非负 BIGINT。复制值及采集时间，不保留 Page、连接和事务对象。无结果、冲突结果均失败，重复完成不得多次移交。

**移交与发布**　[进入 FINISHING](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1257) 后，在 `cleanupQuery` 前一次性取走待发布对象。清理或原事务提交失败时释放对象。提交成功回调只向有界 I/O 执行器派发工作，不阻塞直接回调线程。任务出队时仍须让取消和发布开始互斥，排队期间已取消则不调用发布。重复回调不得再次移交、发号或写库。 对托管请求再次确认原事务存在且为自动提交，禁止借用无事务分支的 `committed=true` 放行。

**完成与复核**　托管请求必须同时满足[原生完成条件](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1306)和[发布确认条件](#publication)。即使结果页已消费，也不能在确认前完成。提交应答丢失时沿用 M06 的新连接复核及剩余写预算。发布中取消或断线时，保留原 `Measurement`，按原 K、代次、批次、采集时间和行数核对。后续单独复核使用只读 [`confirmBatch`](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L193)。不因复核改写语句终态，完成清理后释放查询上下文及连接。非托管查询不新增等待。

**D24 有界复核**　未确认记录仅保留不可变原测量和必要定位信息，从结果转为未确认起最多 15 分钟，受条数与内存限额约束，确认后或到期立即移除。饱和不得阻塞查询或给旧任务重新发号，记录无法继续复核的原因。在线提交和自动复核合计仍受写预算限制，独立复核使用只读预算。记录与查询上下文分离，重启后不自动重放，不保证跨重启恢复逐批历史。

**验收**　空回调、多分组、错句柄、缺块、清理失败或原事务失败均不发布。重复完成只移交一次。回调已到但事务未提交时，其他读者只能看到 V1。原生目标回调次数和顺序与基线一致。用[发布与取消验收矩阵](acceptance.md#d11-tests)覆盖原事务成功至发布开始的间隔，以及统计库提交与客户端收到回执之间的间隔。

<a id="m21"></a>

#### M21　集群内 DDL 自动失效

[前置依赖与状态](progress.md#p-m21)　 · 　**源码**　[N17](#n17) [N19](#n19) [N20](#n20) [C09](#c09) [C20](#c20)　 · 　**测试**　[T11](#t11) [T17](#t17) [T18](#t18) [T19](#t19) [T20](#t20) [T21](#t21) [T27](#t27) [T28](#t28) [T29](#t29)

```mermaid
flowchart TB
  A["DDL 语法、权限、原生能力与作用范围"] --> B{"双开且影响受管对象？"}
  B -->|否| C["原生逻辑"]
  B -->|是| D["M20 锁定、换代并持久化失效"]
  D -->|未确认提交| E["拒绝受管 DDL"]
  D -->|已提交并释放锁| F["执行源端操作"]
  F --> G{"实际结果可确认？"}
  G -->|是| H["注销或按新代次重新绑定"]
  G -->|否| I["隔离并保留操作标识"]
```

**P1-03 集成**　[MetadataManager](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L887) 调用 connector 或 catalog 管理器前，先确认权限、支持范围及源、目标、别名。已知不支持、无变更或未授权时保留原有错误和行为。D21 对受管 DDL 要求在变更前确认失效，未确认则禁止发送。执行源端操作期间不持 PostgreSQL 锁。源端成功但后续登记失败时保持隔离，不能把客户端报错误判为源端已回滚。

| SEP-05 对照操作 | 485-SNAPSHOT MySQL 路径及策略 |
| --- | --- |
| `DROP TABLE` | `dropTable` 注销旧绑定，保留换代依据，同名同结构重建须重新绑定 |
| `ALTER TABLE … RENAME TO` | `renameTable` 一并保护旧名、新名涉及的登记对象，无跨 catalog 迁移，不沿用旧统计 |
| `ALTER TABLE … DROP COLUMN` | `dropColumn` 使整表统计失效，复核完整列结构 |
| `ALTER TABLE … RENAME COLUMN` | `renameColumn` 整表换代，不按列名猜测迁移。支持的新增列、修改类型同样处理 |
| `DROP SCHEMA … CASCADE` | [MySqlClient.dropSchema](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L425) 处理该 schema 全部受管对象，核对非级联和失败分支 |
| `ALTER SCHEMA … RENAME TO` | [MySQL 明确不支持](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1059)，保留原错，不做虚假成功或误失效 |
| `DROP CATALOG` | [动态管理器](../../core/trino-main/src/main/java/io/trino/connector/CoordinatorDynamicCatalogManager.java#L308) 删除前先确定影响范围。[静态管理器](../../core/trino-main/src/main/java/io/trino/connector/StaticCatalogManager.java#L247) 不支持。保留原生限制 |
| `ALTER CATALOG … RENAME TO` | [当前语法](../../core/trino-grammar/src/main/antlr4/io/trino/grammar/sql/SqlBase.g4#L58) 不提供此入口，不扩展语法。配置重建走重新绑定 |
| `ALTER CATALOG … SET PROPERTIES` | 当前不支持该 SQL。静态 catalog 的 [default 版本](../../core/trino-main/src/main/java/io/trino/connector/StaticCatalogManager.java#L112) 不能证明实例身份，切源须重新核验并换代 |

**绕过路径**　[JDBC system.execute](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/procedure/ExecuteProcedure.java#L71) 的透传 SQL 不经过上述标准 DDL 路径。实验环境限制透传和未登记别名，或按外部变更先冻结、核验再人工换代。双开条件不满足时不访问控制表。重新启用前对受影响对象重新验证和换代，不能依旧配置直接恢复。

### 4.4　步骤 1.4 · 接入方案 1，先验证表行数

<a id="m12"></a>

#### M12　查询内预取与固定

[前置依赖与状态](progress.md#p-m12)　 · 　**源码**　[N04](#n04) [N09](#n09) [C06](#c06) [C07](#c07) [C09](#c09) [C10](#c10)　 · 　**测试**　[T07](#t07) [T10](#t10) [T11](#t11) [T15](#t15) [T20](#t20) [T29](#t29)

```mermaid
flowchart TB
  A["授权后 Analysis.getTables"] --> B["核验范围并按完整键去重"]
  B --> C{"查询内已有结果或在途请求？"}
  C -->|否| D{"截止前可取得读取资源？"}
  D -->|是| I["传递剩余时间给 M07 批读"]
  D -->|否| J["固定回退原因，不发请求"]
  I --> K{"按时完成且记录有效？"}
  K -->|否| L["固定回退，超时取消并拒收迟到结果"]
  K -->|是| E["固定版本"]
  J --> F["查询内映射"]
  L --> F
  C -->|是| F
  E --> F
  F --> G["只在本地选源，查询结束时清理"]
```

**接入点**　在 `LogicalPlanner.plan(Analysis, Stage, boolean)` 拿到已授权的原始句柄，首次成本估计前调用拟增的 `Metadata.prepareManagedStatistics`。只接纳 `TASK + SELECT` 及其诊断查询。排除写入、维护、视图和代理及身份不明的路径。`SHOW STATS` 与 `EXPLAIN` 经 `QueryExplainer` 的内层查询进入相同入口，避免外层改写覆盖内层结果。

**生命周期**　按 D15 先检查双开关。通过 M19、M03 授权后在同一截止时刻内核实 M20 对象并由 M22 保护批读。固定版本只适用于当次已验证关系。已完成规划保留原取证记录，若规划中收到失效或重新解析出的关系已变化，旧快照不得套用，无法证明一致则固定回退。新查询重新核验，禁止从旧键或异权缓存取值。

**计时**　按[总体设计第 5.1 节](../hbo-design/design-v1.md#planning-reads)，在首次准备合格键时为 `queryId` 记录单调时钟截止时刻。后续 provider、内层查询的重复入口与新增批次沿用同一时刻。每次申请并发名额、取连接和调用 [M07](#m07) 时只传剩余时间，执行、取回、解码和固定结果均计入。余量耗尽就停止等待，不按每个键重置。1.4 只接入托管行数，HBO 到 4.1 才复用这一约束。

**批读与回退**　使用完整 K 去重。多个 provider 共用一份快照，同键在途请求也只读一次。限制并发、连接和排队容量，读写分别占用各自的名额。仅固定截止前通过校验的记录，其余键保留原生路径。不为缺项同步扫描 MySQL。超时取消操作并拒收迟到结果，失效连接丢弃，实际释放后归还名额。并发刷新只影响后续查询。原生权限错误及查询取消向上传递，`cleanupQuery` 覆盖成功、失败和取消，禁止回调重新登记已结束的查询。

**验收**　按[验收手册 3.5](acceptance.md#planning-reads)覆盖空库、自连接、重复估计、并发刷新、排队饱和、超时与取消。比对查询端和统计库端的读取次数及资源回收记录。

<a id="m13"></a>

#### M13　关系适用性

[前置依赖与状态](progress.md#p-m13)　 · 　**源码**　[N02](#n02) [C11](#c11) [R07](#r07)　 · 　**测试**　[T01](#t01) [T08](#t08)

```mermaid
flowchart LR
  A["TableScanStatsRule"] --> B{"启用且有预计算？"}
  B -->|是| C["原节点估计"]
  B -->|否| D["原生关系统计"]
  D --> E{"行集与列等价？"}
  E -->|是| F["允许选源"]
  E -->|否| G["保持原生"]
```

**契约**　保留 `TableScanStatsRule.doCalculate` 的预计算短路。访问 provider 时检查当前句柄，不得仅凭预取时的基础表键认定下推后仍适用。允许无约束、无额外引用、原列可追溯的投影。过滤、`LIMIT`、TopN、Join、聚合及远端查询结果无法证明等价则回原生。

**实现**　下推前如果基础表 NDV 已用于估算过滤节点，应保留由此产生的预计算值。下推后的受限扫描不得再次直接套整表数据。分别标注预计算和基础扫描证据，不能把两次估计计作两次托管命中。

**验收**　构造预计算结果 7、原生整表行数 18,000 及另一份托管值，启用预计算时必须返回 7。关闭预计算后检查含约束句柄只用当前关系原生值。分别回放过滤、限制、Join 及纯裁列。

<a id="m14"></a>

#### M14　方案 1 行数选源

[前置依赖与状态](progress.md#p-m14)　 · 　**源码**　[N11](#n11) [C06](#c06) [R08](#r08)　 · 　**测试**　[T09](#t09)

```mermaid
flowchart LR
  A["原生 TableStatistics"] --> B{"行数已知？"}
  B -->|含零| C["保留原值"]
  B -->|未知| D{"有合格行数？"}
  D -->|否| E["保持未知"]
  D -->|是| F["仅补行数，核对列"]
  F -->|冲突| E
  F -->|相容| G["有效统计"]
```

**契约**　`merge(nativeStats, snapshot, binding)` 是无 I/O 的确定性函数，输出有效统计和逐字段决策。`MetadataManager.getTableStatistics` 先取 connector 原始结果，再对 M12 的查询内值执行 M13 资格判断和合并。未改变任何字段时返回原对象。原生异常照常传播。 原生、托管和实际值独立保存，记录 D26 对照策略版本。

**实现**　合并时保留所有原生列及字段。原生行数已知只表示不填行数，1.5 仍需判断列缺项。补行数后按第 3.3 节检查已知列。严禁回写 `CachingJdbcClient` 中的原生对象。

**验收**　用受控 provider 把原始行数置为未知，断言使用已发布值。换成 `0`、`17`、未知且无记录，分别保持 `0`、`17`、未知。另用真实 MySQL 验证已知行数未被替换。不得在真实查询路径加入强制抹除统计的开关。

<a id="m15"></a>

#### M15　展示与规划取证

[前置依赖与状态](progress.md#p-m15)　 · 　**源码**　[N09](#n09) [C07](#c07) [C11](#c11) [R09](#r09)　 · 　**测试**　[T08](#t08) [T10](#t10)

```mermaid
flowchart TB
  A["选源后的 TableStatistics"] --> B["CachingTableStatsProvider"]
  B --> C["TableScanStatsRule 消费"]
  C --> D["业务扫描与过滤估计"]
  C --> E["SHOW STATS 与 EXPLAIN"]
  A -.-> F["字段决策和版本"]
  C -.-> G["扫描节点与估计"]
  F --> H["按查询与关系关联"]
  I["M12 批次、等待与回退原因"] --> H
  G --> H
```

**取证**　在选源处记录 `queryId`、查询内关系标识、字段、原始已知性、最终来源、采用版本和原因。抽样时在扫描处记录 `planNodeId`、同一关系标识、实际输入 NDV 和输出行数，预计算短路单列。只记录实际参与的列，不得把已预取、未输出的列算作消费。

**耗时**　用同一 `queryId` 关联 M12 的去重键数、批次、剩余时间、各段等待、是否取得连接、取消和释放时点。区分未查库、未命中、超时、命中未采用和实际补缺。与 Trino 的规划时间、端到端时间和 coordinator CPU 对照，不为诊断补读统计库。

**实现**　`SHOW STATS` 保留原来的列结构，诊断使用隔离环境受限日志。用同一查询内的句柄到短标识映射关联事件，不输出 SQL、常量、凭据、掩码内容或异权范围值。拒用时不查其他范围的版本号。不得为产生日志额外触发一次估计。

**验收**　预取命中而扫描只用预计算时，不得记录该节点直接补缺。三个独立语句按各自 `queryId` 取证，在冻结窗口核对同一对象和版本。即使计划形状不变也记录估计和来源。

**可手算的断言**　在受控测试中设原生行数 1,000、无原生 NDV、无值域和空值比例，保留单个整数等值过滤。只改变提供的托管 NDV。若为 10，[扫描规则](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L122)推估空值比例 0.1，[单点选择率](../../core/trino-main/src/main/java/io/trino/cost/StatisticRange.java#L118)为 1/10，[过滤行数](../../core/trino-main/src/main/java/io/trino/cost/ComparisonStatsCalculator.java#L143)应为 90。改为 20 后应为 45。两个样例的基础扫描行数都保持 1,000。T08 用这个对照证明消费，真实表使用当次观测值，不能套用 90 或 45。

### 4.5　步骤 1.5 · 单列 NDV 与业务验证

<a id="m16"></a>

#### M16　单列 NDV 采集发布

[前置依赖与状态](progress.md#p-m16)　 · 　**源码**　[N02](#n02) [N05](#n05) [N06](#n06) [N10](#n10) [N12](#n12) [N13](#n13) [C15](#c15) [R05](#r05)　 · 　**测试**　[T03](#t03) [T04](#t04) [T06](#t06) [T14](#t14) [T23](#t23) [T30](#t30)

```mermaid
flowchart TB
  A["ROW_COUNT_NDV 和显式 columns"] --> B{"一列且名称、类型合格？"}
  B -->|否| C["分析失败，保留旧版"]
  B -->|是| D["同一整表聚合"]
  D --> E["count 对应行数"]
  D --> F["approx_distinct 对应 NDV"]
  E --> G["校验同批载荷"]
  F --> G
  G --> H["一次发布"]
```

**契约**　正例仅开放确认的 `integer` 过滤列。按 connector 实际列名与类型绑定，不按输出顺序取第一个块。列名、类型签名和指标方法随版本发布。仅显式 `ROW_COUNT` 且不带列可只采行数。无参数、缺模式或 NDV 模式缺列均拒绝。

**实现**　同一 `TableStatisticsMetadata` 追加 `ColumnStatisticMetadata` 的 `NUMBER_OF_DISTINCT_VALUES`。按 `ComputedStatistics` 对应键解码单值 BIGINT。请求列缺块、类型不符、负值、空块或多记录均使该次发布失败。近似值不作强制截断，越界按 M17 拒用。只刷新行数时旧列组必须清空。 整版替换是 D26 实验口径，未证实 SEP 的未选列继承行为。

**验收**　未知列、重复列、两列、空清单、类型不合格均不发布。用同一冻结数据、相同类型及算法的 Trino `approx_distinct` 核对载荷。精确 `COUNT(DISTINCT ...)` 只用于报告误差，不能要求近似值恒等精确值。

<a id="m17"></a>

#### M17　NDV 补缺与相容性

[前置依赖与状态](progress.md#p-m17)　 · 　**源码**　[N11](#n11) [R08](#r08)　 · 　**测试**　[T09](#t09)

```mermaid
flowchart LR
  A["候选行数与原生列"] --> B{"原生 NDV 已知？"}
  B -->|是| C["保留原生"]
  B -->|否| D["匹配列和口径"]
  D -->|合格| E["补本列 NDV"]
  D -->|不合格| F["保持未知"]
  E --> G{"关联组相容？"}
  C --> G
  G -->|是| H["采用候选组"]
  G -->|否| I["恢复原始组"]
```

**契约**　仅在当前列句柄与采集列一一对应时填补。覆盖原生整列缺失、已有 `ColumnStatistics` 但 NDV 未知两种情况。保留该列原有 `nullsFraction`、`range`、`dataSize` 及其他列。不为未测量指标写默认数值。

**实现**　同时保留 M14 的候选组和未改动的原始组。对象不匹配拒绝整版，仅投影不含该列则不补该列。原生 NDV 已知含零保留。发现矛盾恢复关联组并标记原因，原生自身不一致的情况仍交给原生规则。

**验收**　原生行数 10、空值比例 0.5、未知 NDV，托管 NDV 6 须回退，5 可补。另验原生 NDV 为零、两边均未知、整列缺失、空表、类型改变及其他列逐字段不变。

<a id="m18"></a>

#### M18　跨查询端到端验收

[前置依赖与状态](progress.md#p-m18)　 · 　**源码**　[C03](#c03) [R09](#r09) [R10](#r10)　 · 　**测试**　[T10](#t10)

```mermaid
flowchart TB
  A["冻结数据与 B 组对照"] --> B["W 发布 V2 并确认"]
  B --> C["R 下一条独立 TASK SELECT"]
  C --> D["用业务 queryId 反查扫描消费"]
  D --> E["另跑 SHOW STATS 和 EXPLAIN"]
  E --> F["比较结果、来源和估计"]
  F --> G["X 异权、超时、失败刷新"]
  G --> H{"证据一致？"}
  H -->|是| I["通过"]
  H -->|否| J["回查对应模块"]
```

**主例**　按[验证手册](acceptance.md#verification)回放。采集与查询用独立会话，事先建好原生对照，发布和业务语句之间禁止预热缓存、先跑诊断或重启 coordinator。命中和拒绝分别保存原始证据。

**通过**　W 的发布回执和 R 的扫描记录关联至同一 K 与 V2。原生已知行数保持原生来源，所选过滤列 NDV 来自托管。若最终节点只保留预计算，追到下推前基础扫描的使用记录。X 看不到该版，结果仅与 X 自己的原生结果比较。

**失败定位**　无发布先查 M19–M22 的身份和代次，再查 M04–M11，版本正确却没取到查 M01–M03、M12，取到却未采用查 M13–M17。结果错误或隔离失效立即关闭读取并保留现场。耗时只作观察，阶段 1 不设提速通过线。

<a id="mapping"></a>

## 附录 A　代码变更映射

**对照方式**　先从[研发任务表](progress.md#deps)按 M 编号查文件，或在附录直接搜索类名、方法名、SQL 对象名。每行末尾可返回负责模块和测试。一个编号可含同一接口的实现、转发或装配位置。N 表示拟新增，C 表示拟修改，R 表示只复用，T 标识测试。所有编号都是设计定位符，不代表已有提交。 N01–N06、C01–C03 涉及既有交付，新增迭代在原行和 M19–M22 中对照。专用新类型和方法名为拟议定位。原复用方法发生修改时另列 C 编号。

**示例**　排查“已发布但未采用”，可从 [M15](#m15) 到 [C11](#c11) 检查扫描分支，再沿 [C06](#c06) 查看原生结果和 [N11](#n11) 的拒用原因，最后用 [T08](#t08) 与 [T09](#t09) 分别复现预计算和字段冲突。

| 路径前缀 | 仓库根目录下的路径 |
| --- | --- |
| `G/` | `core/trino-main/src/main/java/io/trino/` |
| `S/` | `core/trino-spi/src/main/java/io/trino/spi/` |
| `J/` | `plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/` |
| `Y/` | `plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/` |
| `GT/` | `core/trino-main/src/test/java/io/trino/` |
| `YT/` | `plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/` |

### A.1　拟新增的源文件、类型与数据库对象

步骤 1.1 已合入本地 `develop`（`d0d3d47affdd`）。文件、符号与提交见[代码清单](../P1-01.md)，M03 交给 M04、M07 的键契约见[交接文档](../handover/phase1/P1-01.md)。步骤 1.2 [已合入本地 `develop`](acceptance.md#p1-02-merge)，存储实现与 T03 见[逐文件清单](../P1-02.md)。本轮 1.1、1.2 迭代及 1.3–1.5 列出规划路径和符号，按[增量台账](progress.md#delta)分开登记交付。`Target`、`K` 是正文的契约简称，分别对应 `ManagedStatisticsTarget`、`ScopeKey`。

| 编号 | 拟新增位置 | 类、函数或对象 | 责任与核对要点 | 模块 · 测试 |
| --- | --- | --- | --- | --- |
| <a id="n01"></a>**N01** | `S/connector/ManagedStatisticsTarget.java` | `ManagedStatisticsTarget`，内部列描述 `ColumnBinding` | SPI 值对象，携带逻辑名、远端名分量、整表范围和原列与当前句柄的绑定。只给协调端使用，核心不导入 MySQL 类 | [M01](#m01) · [T01](#t01) |
| <a id="n02"></a>**N02** | `Y/MySqlMetadata.java` | `getManagedStatisticsTarget、getManagedStatisticsBinding、describe、baseColumnNames` | 1.1 已交付。本轮已接 C23 核实绑定，M08 再接 `getTableHandleForExecute`，拒绝不合格关系 | [M01](#m01) [M08](#m08) [M09](#m09) [M13](#m13) [M16](#m16) [M19](#m19) · [T01](#t01) [T04](#t04) [T12](#t12) [T15](#t15) |
| <a id="n03"></a>**N03** | `G/managedstats/ManagedStatisticsScope.java` | `load`、`resolve`、`keyFor`，内部 `Scope`、`ScopeKey` | 加载管理员清单，完成身份、策略、对象和版本比对，统一构造 K。用拒用原因区分缺映射、失效和来源不可信。本轮先验证可信绑定，再用调用方提供的 ObjectVersion 生成 K V2。M20 从控制表取得版本，ScopeKey 在包内保留版本、别名和数据代次供 M22 核验 | [M02](#m02) [M03](#m03) [M09](#m09) [M19](#m19) [M20](#m20) [M22](#m22) · [T02](#t02) |
| <a id="n04"></a>**N04** | `G/managedstats/ManagedStatisticsConfig.java` | 1.1 已实现 `setEnabled`、`setClusterId`、`setScopeFile`，后续增加 `setReadEnabled`、`setJdbcUrl`、`setReadTimeout`、`setWriteTimeout`、`setDiagnosticsEnabled` | 托管总开关、读取及诊断开关默认关。绑定映射路径、独立库、预算。凭据引用环境密钥。仅部署到 coordinator，参数名为提议 | [M02](#m02) [M08](#m08) [M11](#m11) [M12](#m12) · [T02](#t02) [T05](#t05) [T06](#t06) [T07](#t07) |
| <a id="n05"></a>**N05** | [001-row-count.sql](../../core/trino-main/src/main/resources/managedstats/001-row-count.sql)（1.2 已实现），`003-column-ndv.sql` 留给 1.5 | `managed_stats.collection_generation`、`managed_stats.current_table_stats` | 001 定义序列、键与行数约束，002 见 N18，003 仅追加列组和全有或全空约束。由维护人部署，字段见第 3.2 节 | [M04](#m04) [M16](#m16) [M20](#m20) · [T03](#t03) [T04](#t04) [T06](#t06) |
| <a id="n06"></a>**N06** | [PostgresManagedStatisticsStore.java](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java) | `reserveBatch`、`publish`、`readPublished`、`confirmBatch`，内部 `Batch`、`Measurement`、`Snapshot`、`PublishResult`、`Deadline`、`ConnectionFactory` | 预留绑定来源、对象和有效代次，N19 持锁核实后事务 UPSERT、按键批读、提交不明回查。`Batch` 拒绝代次不匹配及非标准随机 UUID，`decode` 过滤无效行，`confirmBatch` 对无效行返回 `UNKNOWN`。对象已确认失效返回 `INVALIDATED`。读写资源和时限分离。1.5 扩展载荷，不增加第二条独立发布路径 | [M22](#m22) [M04](#m04) [M05](#m05) [M06](#m06) [M07](#m07) [M16](#m16) · [T03](#t03) [T04](#t04) [T06](#t06) |
| <a id="n07"></a>**N07** | 原 `J/JdbcAnalyzePropertiesProvider.java` | 已取消拟议接口 | D13 替代 D2，不实现旧属性入口。见 [N12](#n12)、[C12](#c12) | [M08](#m08) · [T13](#t13) |
| <a id="n08"></a>**N08** | `Y/MySqlMetadataFactory.java` | `create(JdbcClient)` | 保留原工厂计划，装配 N02 和事务缓存、监听器。原 `MySqlAnalyzeProperties` 不再实施 | [M08](#m08) [M19](#m19) · [T01](#t01) [T04](#t04) [T12](#t12) [T13](#t13) |
| <a id="n09"></a>**N09** | `G/managedstats/ManagedStatisticsManager.java` | `registerTarget`、`begin`、`stage`、`takePending`、`prepare`、`lookup`、`recordScan`、`cleanup` | 维护查询级截止时刻、一次性移交和按键去重的预取快照。向 N06 传递剩余时间，记录读库等待与回退。用查询内短标识关联原始关系、选源与消费，结束释放。避免暴露原始权限键 | [M11](#m11) [M12](#m12) [M15](#m15) · [T05](#t05) [T06](#t06) [T07](#t07) [T08](#t08) [T10](#t10) |
| <a id="n10"></a>**N10** | `G/managedstats/PendingStatisticsPublication.java` | `fromComputedStatistics`、`publishAsync` | 校验并复制单份聚合值，冻结 K、代次、批次与采集时间。M11 在原事务提交成功后异步发布，受写预算约束。保留原 `Measurement` 供复核 | [M11](#m11) [M16](#m16) · [T03](#t03) [T04](#t04) [T05](#t05) [T06](#t06) |
| <a id="n11"></a>**N11** | `G/managedstats/ManagedStatisticsMerger.java` | `merge`、`isConsistent`，内部 `Decision`、`MergeResult` | 按表及列逐字段补缺，保留原始组供回退，输出有效统计及来源。纯函数不访问数据库 | [M14](#m14) [M17](#m17) · [T09](#t09) |
| <a id="n12"></a>**N12** | `Y/MySqlCollectStatisticsProcedure.java` | `TableProcedureMetadata、参数声明及解码` | MySQL 专用过程，区分临时方式和正式语义 | [M08](#m08) [M16](#m16) · [T04](#t04) [T12](#t12) [T14](#t14) |
| <a id="n13"></a>**N13** | `Y/MySqlCollectStatisticsHandle.java` | `ConnectorTableExecuteHandle 实现` | 固定目标、指标与列绑定，不携带秘密 | [M08](#m08) [M10](#m10) [M16](#m16) · [T04](#t04) [T14](#t14) [T22](#t22) |
| <a id="n14"></a>**N14** | `Y/MySqlManagedStatisticsConfig.java` | `isEnabled、setEnabled` | catalog 本地开关，独立于 N04，默认关 | [M08](#m08) [M19](#m19) · [T11](#t11) [T13](#t13) [T16](#t16) |
| <a id="n15"></a>**N15** | `S/connector/ManagedStatisticsBinding.java` | `ManagedStatisticsBinding` | 最小可选可信描述，身份及来源版本、对象、受保护执行约束。已与 C23 同步 | [M01](#m01) [M03](#m03) [M09](#m09) [M19](#m19) · [T01](#t01) [T02](#t02) [T15](#t15) [T16](#t16) [T30](#t30) |
| <a id="n16"></a>**N16** | `Y/MySqlManagedStatisticsIdentityVerifier.java` | `create、openVerifiedConnection、verifyConnection、verifyIdentity` | 固定身份模式，实际连接执行前核验与安全失败 | [M02](#m02) [M19](#m19) · [T15](#t15) [T16](#t16) [T24](#t24) [T27](#t27) [T30](#t30) |
| <a id="n17"></a>**N17** | [ManagedStatisticsObjectManager.java](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsObjectManager.java) | `register`、`resolve`、`beginChange`、`completeChange`、`quarantine`、`pendingChanges`、`reconcile`、`cleanInvalidated` | 受影响范围、操作标识、对象换代、重启恢复 | [M20](#m20) [M21](#m21) [M22](#m22) · [T17](#t17) [T18](#t18) [T19](#t19) [T20](#t20) [T21](#t21) [T28](#t28) [T29](#t29) |
| <a id="n18"></a>**N18** | [002-object-lifecycle.sql](../../core/trino-main/src/main/resources/managedstats/002-object-lifecycle.sql) | `managed_stats.object_state` | 控制表、唯一标识、范围检索、当前表关联及旧键隔离。保留 001 | [M04](#m04) [M20](#m20) · [T03](#t03) [T17](#t17) [T27](#t27) [T28](#t28) |
| <a id="n19"></a>**N19** | [PostgresManagedStatisticsObjectStore.java](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsObjectStore.java) | `resolve`、`invalidate`、`finish`、`lockAndVerify`、`validity`、`change` | `decodeVersion` 隔离非法对象，控制操作以 `requireVersion` 核实整组。发布校验必须使用 N06 的同一连接、事务和截止时刻 | [M05](#m05) [M06](#m06) [M07](#m07) [M20](#m20) [M21](#m21) [M22](#m22) · [T03](#t03) [T20](#t20) [T21](#t21) [T26](#t26) [T28](#t28) |
| <a id="n20"></a>**N20** | `G/managedstats/ManagedStatisticsDdlHandler.java` | `beforeChange、afterChange、onFailure` | 在受管变更前持久化失效，按实际状态完成或隔离 | [M21](#m21) · [T17](#t17) [T18](#t18) [T19](#t19) [T20](#t20) [T21](#t21) [T29](#t29) |
| <a id="n21"></a>**N21** | `G/sql/planner/plan/StatisticsWriterNode.java` | `托管 WriteStatisticsTarget 子类型` | 区别原生统计目标，保留分片、序列化和匿名化能力 | [M10](#m10) · [T04](#t04) [T13](#t13) [T22](#t22) [T23](#t23) |
| <a id="n22"></a>**N22** | `G/managedstats/PendingStatisticsPublication.java` | `未确认记录及限额管理` | 仅持有必要原测量，限时只读复核，不延长在线预算 | [M11](#m11) · [T06](#t06) [T24](#t24) [T25](#t25) [T26](#t26) [T28](#t28) |
| <a id="n23"></a>**N23** | [VerifiedAuthentication.java](../../core/trino-main/src/main/java/io/trino/server/security/VerifiedAuthentication.java) | `recordAuthentication、fromRequest、matches` | 仅由可信认证器成功后的请求属性提供来源，不能从 HTTP 头、principal 或用户字符串恢复 | [M02](#m02) [M19](#m19) · [T16](#t16) |

### A.2　拟修改的已有文件与方法

C01、C02 已在 1.1 实现，链接指向实际方法。其余条目的链接指向基线中的原方法或计划插入点。

| 编号 | 基线文件 | 具体位置与拟议增量 | 责任与核对要点 | 模块 · 测试 |
| --- | --- | --- | --- | --- |
| <a id="c01"></a>**C01** | [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L468) | 已新增默认方法 `getManagedStatisticsTarget(ConnectorSession, ConnectorTableHandle)` | 返回 `Optional<ManagedStatisticsTarget>`，默认空。描述关系不读取统计库，不改变现有 `getTableStatistics` 的原生职责 | [M01](#m01) · [T01](#t01) |
| <a id="c02"></a>**C02** | [TracingConnectorMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingConnectorMetadata.java#L357)、[ClassLoaderSafeConnectorMetadata.java](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/classloader/ClassLoaderSafeConnectorMetadata.java#L379)、[LakehouseMetadata.java](../../plugin/trino-lakehouse/src/main/java/io/trino/plugin/lakehouse/LakehouseMetadata.java#L366) | 已转发 `getManagedStatisticsTarget` 和 `getManagedStatisticsBinding` | 分别保留 tracing、正确的插件类加载器和 Lakehouse 句柄路由。Lakehouse 所属 connector 在本期默认返回空。不得为通过反射测试简单排除新方法 | [M01](#m01) · [T01](#t01) |
| <a id="c03"></a>**C03** | [core/trino-main/pom.xml](../../core/trino-main/pom.xml#L381)、[plugin/trino-mysql/pom.xml](../../plugin/trino-mysql/pom.xml#L234) | 主模块 1.2 已增加 `org.postgresql:postgresql` 运行依赖，MySQL 集成测试按 T05/T10 增加 `testcontainers-postgresql` 测试依赖 | 沿用[根 POM 管理的驱动](../../pom.xml#L2153)。复用[主模块测试容器](../../core/trino-main/pom.xml#L518)。不得给 MySQL 生产插件增加统计库连接职责 | [M04](#m04) [M09](#m09) [M18](#m18) · [T03](#t03) [T05](#t05) [T10](#t10) |
| <a id="c04"></a>**C04** | [JdbcModule.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L66) | `setup` | 增加表过程默认空集合，沿用可选 MetadataFactory，不修改其他 JDBC 的 ANALYZE | [M08](#m08) · [T04](#t04) [T11](#t11) [T12](#t12) [T13](#t13) |
| <a id="c05"></a>**C05** | [MySqlClientModule.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClientModule.java#L48) | `setup、createConnectionFactory` | 按 catalog 启用 N08、N12、N14，核对 N16 的连接作用域和自动重连 | [M08](#m08) [M19](#m19) · [T11](#t11) [T12](#t12) [T13](#t13) [T16](#t16) |
| <a id="c06"></a>**C06** | [MetadataManager.java](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L333) | `getTableHandleForExecute、getTableStatistics、cleanupQuery` | 取可信描述、协调授权、暂存和查询内选源。保留原生统计采集路径。DDL 见 C20 | [M09](#m09) [M10](#m10) [M11](#m11) [M12](#m12) [M14](#m14) · [T05](#t05) [T06](#t06) [T07](#t07) [T09](#t09) [T22](#t22) |
| <a id="c07"></a>**C07** | [Metadata.java](../../core/trino-main/src/main/java/io/trino/metadata/Metadata.java#L190)、[TracingMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingMetadata.java#L348)、[AbstractMockMetadata.java](../../core/trino-main/src/test/java/io/trino/metadata/AbstractMockMetadata.java#L251) | 新增 `prepareManagedStatistics`、`takePendingStatisticsPublication`、`recordManagedStatisticsScan` | 批量登记并预取、清理前一次性提取待发布值、记录扫描消费。同步更新引擎 tracing 委托及测试替身。无托管上下文时分别为空操作、无待发布对象、无记录 | [M11](#m11) [M12](#m12) [M15](#m15) · [T05](#t05) [T06](#t06) [T07](#t07) [T08](#t08) [T10](#t10) |
| <a id="c08"></a>**C08** | [QueryStateMachine.java](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1257) | `transitionToFinishing` 及其提交成功、失败回调，核对 `transitionToFinishedIfReady`、[`transitionToCanceled`](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1321)、`transitionToFailed` | 清理前一次移交，原事务成功后衔接发布 future。按 [D11](#publication) 控制发布开始与完成，保留取消状态和首个失败原因。非托管查询保持现有提交路径 | [M11](#m11) · [T05](#t05) [T06](#t06) |
| <a id="c09"></a>**C09** | [ServerMainModule.java](../../core/trino-main/src/main/java/io/trino/server/ServerMainModule.java#L201)、[PlanTester.java](../../core/trino-main/src/main/java/io/trino/testing/PlanTester.java#L408)、[TestingMetadataManager.java](../../core/trino-main/src/test/java/io/trino/metadata/TestingMetadataManager.java#L109) | `setup`、`PlanTester` 构造函数、`TestingMetadataManager.Builder.build` | 注册可选协调器依赖和配置，只有启用的 coordinator 建立统计库访问与受管执行器，worker 及默认测试用空实现。更新直接构造 `MetadataManager` 的两个位置 | [M08](#m08) [M11](#m11) [M12](#m12) [M21](#m21) · [T05](#t05) [T06](#t06) [T07](#t07) |
| <a id="c10"></a>**C10** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L256) | `plan(Analysis, Stage, boolean)` | 在首次成本估计前按 [Analysis.getTables](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L683) 取得授权完成的基础表，调用 C07，区分维护和查询。重复规划只取已固定的上下文 | [M12](#m12) · [T07](#t07) |
| <a id="c11"></a>**C11** | [TableScanStatsRule.java](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L55)、[StatsCalculatorModule.java](../../core/trino-main/src/main/java/io/trino/cost/StatsCalculatorModule.java#L62) | `TableScanStatsRule` 构造函数、`doCalculate`、`StatsRulesProvider.get` | 用规则工厂已有的 `Metadata` 传入 C07 的诊断入口。标注预计算与实际统计输入，关联查询、节点和关系。保留原短路顺序及数值算法，不新增统计库请求 | [M13](#m13) [M15](#m15) · [T01](#t01) [T08](#t08) [T10](#t10) |
| <a id="c12"></a>**C12** | [JdbcConnector.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcConnector.java#L59) | `构造函数、getTableProcedures` | 可选集合，保留普通 CALL 注册 | [M08](#m08) · [T11](#t11) [T12](#t12) [T13](#t13) |
| <a id="c13"></a>**C13** | [StatementAnalyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L1186) | `visitTableExecute、analyzeTableExecute` | 保留原生授权，追加托管资格与过滤限制 | [M08](#m08) [M09](#m09) · [T04](#t04) [T05](#t05) [T13](#t13) [T14](#t14) [T15](#t15) [T22](#t22) |
| <a id="c14"></a>**C14** | [Analysis.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L367) | `表过程分析结果` | 区分普通过程与已验证的托管采集描述 | [M08](#m08) [M09](#m09) [M10](#m10) · [T04](#t04) [T22](#t22) |
| <a id="c15"></a>**C15** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L1045) | `createTableExecutePlan、createAnalyzePlan` | 提取统计聚合构造与两列过程结果投影 | [M10](#m10) [M16](#m16) · [T04](#t04) [T13](#t13) [T22](#t22) [T23](#t23) |
| <a id="c16"></a>**C16** | [StatisticsWriterNode.java](../../core/trino-main/src/main/java/io/trino/sql/planner/plan/StatisticsWriterNode.java#L117) | `WriteStatisticsTarget 子类型声明` | 注册 N21，验证替换子节点及序列化 | [M10](#m10) · [T04](#t04) [T13](#t13) [T22](#t22) |
| <a id="c17"></a>**C17** | [BeginTableWrite.java](../../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/BeginTableWrite.java#L152) | `visitStatisticsWriterNode` | 托管目标只转换描述，不发号、不调用原生采集 begin | [M10](#m10) · [T13](#t13) [T22](#t22) |
| <a id="c18"></a>**C18** | [LocalExecutionPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LocalExecutionPlanner.java#L3433) | `visitStatisticsWriterNode` | 绑定托管暂存回调，保留原生 finish | [M10](#m10) [M11](#m11) · [T05](#t05) [T06](#t06) [T13](#t13) [T23](#t23) |
| <a id="c19"></a>**C19** | [SqlQueryExecution.java](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L439) | `start、终态监听` | 实际调度前复核和预留，失败或取消清理 | [M11](#m11) · [T06](#t06) [T22](#t22) [T24](#t24) [T25](#t25) |
| <a id="c20"></a>**C20** | [MetadataManager.java](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L887) | `dropCatalog、dropSchema、dropTable、renameTable、dropColumn、renameColumn 等` | 受管变更对接 N20，校验支持边界、目标范围及失败顺序 | [M21](#m21) · [T17](#t17) [T18](#t18) [T19](#t19) [T20](#t20) [T21](#t21) [T29](#t29) |
| <a id="c21"></a>**C21** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L39) | `构造、序列化与派生句柄` | JdbcTableHandle 保留 requiredSource，DefaultJdbcMetadata 在聚合及投影等派生路径上传递约束，拒绝 Join 下推 | [M19](#m19) [M10](#m10) · [T16](#t16) [T23](#t23) [T30](#t30) |
| <a id="c22"></a>**C22** | [JdbcPageSource.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L114) | `实际读取连接取得点` | 在 BaseJdbcClient.getConnection 和 prepareQuery 转到 MySqlClient.openVerifiedConnection。原生统计读取也核验受保护句柄。ExtraCredentialProvider.fixedCredentials 过滤非固定提供器。页源既有取连接点未改 | [M19](#m19) · [T15](#t15) [T16](#t16) [T24](#t24) [T27](#t27) [T30](#t30) |
| <a id="c23"></a>**C23** | [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L468) | `新增可选 getManagedStatisticsBinding` | 默认返回空，同步 C02 三类转发、N02 和测试，D23 限定扩展 | [M01](#m01) [M03](#m03) [M19](#m19) · [T01](#t01) [T02](#t02) [T13](#t13) [T15](#t15) [T16](#t16) [T30](#t30) |
| <a id="c24"></a>**C24** | [CounterBasedAnonymizer.java](../../core/trino-main/src/main/java/io/trino/sql/planner/planprinter/CounterBasedAnonymizer.java#L199) | `anonymize(WriteStatisticsTarget)` | 兼容新目标，核验 PlanPrinter、图形输出及敏感字段 | [M10](#m10) · [T13](#t13) [T22](#t22) |
| <a id="c25"></a>**C25** | [核心会话链](../P1-01.md#iteration) | `AuthenticationFilter`、`QueuedStatementResource`、`HttpRequestSessionContextFactory`、`SessionContext`、`QuerySessionSupplier`、`Session`、`SessionRepresentation` | 两段身份一致才保留认证证明。换身份及 Worker 还原不继承 | [M02](#m02) [M19](#m19) · [T15](#t15) [T16](#t16) |

### A.3　只复用的调用点及回归边界

下列方法用于对照，不计划为本阶段改动其既有语义。同一类若还有 C 编号，以具体方法区分。

| 编号 | 已有文件 | 复用方法 | 为什么保留 | 模块 · 测试 |
| --- | --- | --- | --- | --- |
| <a id="r01"></a>**R01** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L142)、[JdbcNamedRelationHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcNamedRelationHandle.java#L51) | `asPlainTable`、`getRequiredNamedRelation`、`getRemoteTableName`、`JdbcNamedRelationHandle.equals` | 取远端名时保留各分量。命名句柄的相等比较未覆盖所有远端信息，不可直接用作持久化键 | [M01](#m01) · [T01](#t01) |
| <a id="r02"></a>**R02** | [CachingJdbcClient.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/CachingJdbcClient.java#L495)、[CachingTableStatsProvider.java](../../core/trino-main/src/main/java/io/trino/cost/CachingTableStatsProvider.java#L45) | 两处 `getTableStatistics` | JDBC 只缓存原生统计。查询内 provider 维持现有契约，托管快照的权限边界由 M03、M12 负责 | [M03](#m03) · [T02](#t02) |
| <a id="r03"></a>**R03** | [Connector.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/Connector.java#L139)、[ConnectorServices.java](../../core/trino-main/src/main/java/io/trino/connector/ConnectorServices.java#L109)、[TableProceduresRegistry.java](../../core/trino-main/src/main/java/io/trino/metadata/TableProceduresRegistry.java#L33) | `getTableProcedures、resolve` | 表过程注册与查找，JDBC 侧实现另见 C12 | [M08](#m08) · [T04](#t04) [T12](#t12) [T13](#t13) |
| <a id="r04"></a>**R04** | [StatementAnalyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L935)、[Analyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analyzer.java#L105)、[AccessControl.java](../../core/trino-main/src/main/java/io/trino/security/AccessControl.java#L652) | `Visitor.visitAnalyze`、`analyze`、`checkCanSelectFromColumns`、`checkCanInsertIntoTable`、`getRowFilters`、`getColumnMasks` | 以原生 ANALYZE 授权为对照。托管过程在 C13、C06 及 M03 显式核实 D22，不能默认继承授权 | [M09](#m09) · [T05](#t05) |
| <a id="r05"></a>**R05** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L419)、[StatisticsAggregationPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L70)、[ComputedStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/ComputedStatistics.java#L67) | `createStatisticsAggregation`、[createColumnAggregation](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L132)、`getTableStatistics`、`getColumnStatistics` | 复用 `ROW_COUNT → count`、`NUMBER_OF_DISTINCT_VALUES → approx_distinct`，按指标键解码。原生计划构造的提取见 C15，C10 只改预取入口 | [M10](#m10) [M16](#m16) · [T03](#t03) [T04](#t04) [T05](#t05) [T06](#t06) |
| <a id="r06"></a>**R06** | [PlanFragmenter.java](../../core/trino-main/src/main/java/io/trino/sql/planner/PlanFragmenter.java#L317)、[StatisticsWriterOperator.java](../../core/trino-main/src/main/java/io/trino/operator/StatisticsWriterOperator.java#L133) | `visitStatisticsWriterNode、getOutput` | 保留 Coordinator 分布和统计写算子，原生开始、完成分流见 C17、C18 | [M10](#m10) [M11](#m11) · [T05](#t05) [T06](#t06) [T13](#t13) |
| <a id="r07"></a>**R07** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L244)、[PushPredicateIntoTableScan.java](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushPredicateIntoTableScan.java#L275)、[Rules.java](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/Rules.java#L29) | `isSynthetic`、`pushFilterIntoTableScan`、`deriveTableStatisticsForPushdown` | 受限关系识别和下推前估计仍按原生路径处理，禁止覆写下推后节点 | [M13](#m13) · [T01](#t01) [T08](#t08) |
| <a id="r08"></a>**R08** | [MySqlClient.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1254)、[DefaultJdbcMetadata.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadata.java#L1517)、[TableStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/TableStatistics.java#L92)、[ColumnStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/ColumnStatistics.java#L112) | `getTableStatistics`、`readTableStatistics`、`builder` | connector 继续提供原始统计。无索引和直方图时 [MySQL 可仅返回行数](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1295)，在其上层补值 | [M14](#m14) [M17](#m17) · [T09](#t09) |
| <a id="r09"></a>**R09** | [SqlQueryExecution.java](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L421)、[QueryExplainer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/QueryExplainer.java#L196)、[ShowStatsRewrite.java](../../core/trino-main/src/main/java/io/trino/sql/rewrite/ShowStatsRewrite.java#L151) | `getLogicalPlan`、`rewriteShowStats` | 真实执行发号见 C19。独立业务查询、计划解释和统计展示都使用表统计 provider。三个入口的 provider 实例可以不同，展示列维持原结构。M15 的等值估计复用 [StatisticRange.overlapPercentWith](../../core/trino-main/src/main/java/io/trino/cost/StatisticRange.java#L99) 和 [ComparisonStatsCalculator.estimateFilterRange](../../core/trino-main/src/main/java/io/trino/cost/ComparisonStatsCalculator.java#L134) | [M11](#m11) [M15](#m15) [M18](#m18) · [T08](#t08) [T10](#t10) |
| <a id="r10"></a>**R10** | [MySqlQueryRunner.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/MySqlQueryRunner.java#L40)、[TestingMySqlServer.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestingMySqlServer.java)、[TestGetTableStatisticsOperations.java](../../testing/trino-tests/src/test/java/io/trino/tests/TestGetTableStatisticsOperations.java#L59) | `builder`、`Builder.build`、`TestingMySqlServer`、`testTwoWayJoin`、`testThreeWayJoin` | 复用容器及查询框架，保留原生统计调用计数回归。默认 runner 使用 TPCH，真实 TPC-DS 单表按[实验准备](acceptance.md#environment)另行装载 | [M18](#m18) · [T10](#t10) |

<a id="test-map"></a>

### A.4　测试文件与用例反查

T01–T30 按验证场景分组，按[测试层次](acceptance.md#test-levels)选择执行时机。各组的输入与断言见下表，已执行的范围见[实测证据](acceptance.md#results)。例如 T03 的行数部分在 1.2 验证，列组替换留给 1.5。T06 中状态机时序与取消用例放在现有状态机测试，载荷和移交用例放在新测试类。 T11–T30 中未在[本轮交接](../handover/phase1/P1-01-iteration.md)落地的方法为拟议测试入口，[验收矩阵](acceptance.md#sep-tests)给出环境、操作及预期，同一场景可由多类测试共同覆盖。

| 编号 | 测试位置与动作 | 拟增测试方法 | 输入与断言 | 模块 |
| --- | --- | --- | --- | --- |
| <a id="t01"></a>**T01** | 新增 `YT/TestMySqlManagedStatisticsMetadata.java` | `testBaseRelationIdentity`、`testRejectSyntheticRelation`、`testProjectionBinding`、`testOriginalSchema`、`testUnsupportedColumn`、`testControlledIdentities` | 同名异对象、过滤、限制、Join、视图、分区、裁列、原列完整性和真实身份联调。再跑 [TestJdbcTableHandle.testEquivalence](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/TestJdbcTableHandle.java#L40) | [M01](#m01) [M13](#m13) [M19](#m19) |
| <a id="t02"></a>**T02** | 新增 `GT/managedstats/TestManagedStatisticsScope.java`、`TestManagedStatisticsConfig.java`，与 T01 联调 | `testEquivalentReaders`、`testScopeIsolation`、`testStaleMapping`、`testMappingCannotGrantAccess`、`testInvalidManifest`、`testKeyDimensions`、`testClusterCatalogAndProxy`、`testRebuildAndProjection`、`testRemoteComponents`、`testSelfAssertion`、`testInvalidatedGeneration`、`testDefaults`、`testExplicitPropertyMappings` | 受控时钟测到期边界。参数化改变集群、租户、过滤、掩码、代理和代次。核对授权及键，禁止跨范围缓存命中 | [M02](#m02) [M03](#m03) [M19](#m19) |
| <a id="t03"></a>**T03** | [TestPostgresManagedStatisticsStore.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | `testRoundTrip`、`testAtomicRollback`、`testDuplicateAndConflict`、`testOlderBatchFinishesLast`、`testLostAcknowledgement`、`testBatchIdFormat`、`testMixedBatchWithInvalidUuid`、`testConfirmBatchWithInvalidUuid` 等见[测试映射](../P1-02.md#t03)，新增 `testUnverifiableControl` 等见 [R02](../P1-02.md#r02)。`testReplaceColumnGroup` 留给 1.5 | 用真实 PostgreSQL 两连接和屏障验证提交边界，复核丢失回执、旧批晚到、范围隔离与超时 | [M04](#m04) [M05](#m05) [M06](#m06) [M07](#m07) [M16](#m16) [M20](#m20) [M22](#m22) |
| <a id="t04"></a>**T04** | 扩展 `YT/TestMySqlManagedStatisticsMetadata.java`（与 T01 同文件） | `testCollectStatisticsProperties`、`testRowCountDescriptor`。`testSingleColumnDescriptor` 留给 1.5 | 对照裸 ANALYZE，验证未知模式、类型和指标声明。1.3 拒绝指定列，1.5 补验空清单、重复或未知列。回归 [TestAnalyzer.testAnalyze](../../core/trino-main/src/test/java/io/trino/sql/analyzer/TestAnalyzer.java#L3575) | [M08](#m08) [M10](#m10) [M16](#m16) |
| <a id="t05"></a>**T05** | 新增 `YT/TestMySqlCollectStatistics.java` | `testPublishRowCount`、`testDeniedRead`、`testDeniedInsert`、`testRestrictedMaintainer`、`testRejectExplicitTransaction`、`testDisabledStoreAccess` | 真实 MySQL 与独立统计库。撤权、代理或身份未知及显式事务均拒绝，旧版保留。空表为零，行数与 COUNT 一致，关闭时统计库零访问 | [M09](#m09) [M10](#m10) [M11](#m11) |
| <a id="t06"></a>**T06** | 新增 `GT/managedstats/TestManagedStatisticsPublication.java`，扩展 [TestQueryStateMachine.java](../../core/trino-main/src/test/java/io/trino/execution/TestQueryStateMachine.java#L333) | `testIncompletePayload`、`testSingleHandoff`、`testPublishAfterCommit`、`testCancelBeforePublish`、`testCancelDuringPublish`、`testDisconnectDuringPublish`、`testPublicationOutcome` | 用受控 future 验证清理前移交、原事务失败不发布、确认前不成功、重复回调不双写。按 [D11 验收矩阵](acceptance.md#d11-tests) 验证取消、断线及各类回执 | [M11](#m11) [M16](#m16) |
| <a id="t07"></a>**T07** | 新增 `GT/managedstats/TestManagedStatisticsQuery.java` | `testPinnedVersionAcrossProviders`、`testDeadlineAndLateResult`、`testBoundedConnectionWait`、`testCleanup` | 核对首次截止时刻、传给 M07 的余量和批读次数，注入队列饱和及迟到结果，覆盖同表多次估计、并发刷新、超时、读取异常和取消。新查询取新版本，结束后无残留上下文 | [M12](#m12) |
| <a id="t08"></a>**T08** | 扩展 [TestTableScanStatsRule.java](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java#L33) | `testPrecalculatedWins`、`testRecordConsumedColumn`、`testEqualityEstimateUsesManagedNdv` | 短路时 provider 不应被调用，未投影列不算采用。保留已有 [testZeroStatsForTableScan](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java#L100) | [M13](#m13) [M15](#m15) |
| <a id="t09"></a>**T09** | 新增 `GT/managedstats/TestManagedStatisticsMerger.java` | `testUnknownAndKnownZero`、`testPreserveNativeColumns`、`testInconsistentGroup` | 覆盖第 3.3 节全部分支。比较原对象与结果字段，确认无原地修改，合法零不被替换 | [M14](#m14) [M17](#m17) |
| <a id="t10"></a>**T10** | 新增 `YT/TestMySqlManagedStatisticsQuery.java` | `testNextTaskSelectUsesPublishedNdv`、`testNoCrossIdentityReuse`、`testReadFailureFallsBack`、`testPlanningReadBudget` | 独立连接和真实 TASK 查询。1.4 按[手册 3.5](acceptance.md#planning-reads)记录等待、回退与实际访问次数。对照各自的基线结果，串联发布版、实际消费、SHOW STATS、EXPLAIN。按[正向回放](acceptance.md#replay)另做冻结环境复跑 | [M12](#m12) [M15](#m15) [M18](#m18) |
| <a id="t11"></a>**T11** | `YT/TestMySqlCollectStatistics.java` | `testEnablementMatrix` | [双层开关](acceptance.md#at11) · 插件与集成 | [M08](#m08) [M11](#m11) [M12](#m12) [M21](#m21) |
| <a id="t12"></a>**T12** | `YT/TestMySqlCollectStatistics.java` | `testProcedureRegistration` | [表过程注册](acceptance.md#at12) · 真实 MySQL 插件 | [M08](#m08) |
| <a id="t13"></a>**T13** | `YT/TestMySqlCollectStatistics.java` | `testNativeCompatibility` | [原生兼容](acceptance.md#at13) · JDBC、MySQL、核心回归 | [M08](#m08) [M09](#m09) [M10](#m10) [M11](#m11) [M19](#m19) |
| <a id="t14"></a>**T14** | `YT/TestMySqlCollectStatistics.java` | `testExperimentalArguments` | [参数与默认语义](acceptance.md#at14) · 分析器与 MySQL | [M08](#m08) [M10](#m10) [M16](#m16) |
| <a id="t15"></a>**T15** | `YT/TestMySqlManagedStatisticsMetadata.java` | `testControlledIdentities`，正式过程撤权待 M09 | [固定账号和权限](acceptance.md#at15) · 真实 MySQL 与访问控制 | [M02](#m02) [M03](#m03) [M09](#m09) [M12](#m12) [M19](#m19) |
| <a id="t16"></a>**T16** | `GT/server/TestQuerySessionSupplier.java`、`YT/TestMySqlManagedStatisticsIdentityVerifier.java` | `testDirectAuthentication`、`testCredentialOverride`、`testReusedConnectionRoleDrift` | [代理与凭据](acceptance.md#at16) · 真实连接与受控注入 | [M02](#m02) [M09](#m09) [M19](#m19) |
| <a id="t17"></a>**T17** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testSameNameRecreated`，`testDropAndRecreate` | [同名重建](acceptance.md#at17) · MySQL 与 PostgreSQL | [M20](#m20) [M21](#m21) [M22](#m22) |
| <a id="t18"></a>**T18** | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testAffectedAliasesAndStableOrder`，`testTableAndColumnDdl` | [表与列 DDL](acceptance.md#at18) · 双数据库 | [M20](#m20) [M21](#m21) |
| <a id="t19"></a>**T19** | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testAffectedAliasesAndStableOrder`，`testSchemaAndCatalogDdl` | [schema 与 catalog](acceptance.md#at19) · 静态及动态 catalog | [M20](#m20) [M21](#m21) |
| <a id="t20"></a>**T20** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | `testLateInsertAfterCleanup`，`testPublishRacesInvalidation` | [采集与 DDL 并发](acceptance.md#at20) · 真实双连接及受控屏障 | [M05](#m05) [M06](#m06) [M07](#m07) [M11](#m11) [M12](#m12) [M20](#m20) [M21](#m21) [M22](#m22) |
| <a id="t21"></a>**T21** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testFailedDdl`、`testControlLockDeadline`、`testLostFinalRegistrationReceipt`、`testMalformedControlBlocksChange` | [DDL 失败](acceptance.md#at21) · 真实双库及故障注入 | [M20](#m20) [M21](#m21) [M22](#m22) |
| <a id="t22"></a>**T22** | `GT/managedstats/TestManagedStatisticsPublication.java` | `testPlanningHasNoSideEffects` | [计划无副作用](acceptance.md#at22) · 分析器、逻辑和分布式计划 | [M08](#m08) [M09](#m09) [M10](#m10) [M11](#m11) |
| <a id="t23"></a>**T23** | `YT/TestMySqlCollectStatistics.java` | `testAggregationLocation` | [聚合执行位置](acceptance.md#at23) · 真实 MySQL | [M10](#m10) [M16](#m16) [M19](#m19) |
| <a id="t24"></a>**T24** | `YT/TestMySqlManagedStatisticsIdentityVerifier.java`、后续 `TestMySqlCollectStatistics.java` | `testDisconnectBeforeExecution`、`testUnsafeReconnectAndCancellation`，全链 `testResourceRelease` 待联调 | [资源回收](acceptance.md#at24) · 实际连接及故障注入 | [M11](#m11) [M19](#m19) |
| <a id="t25"></a>**T25** | `GT/managedstats/TestManagedStatisticsPublication.java` | `testCancelBetweenCommits` | [提交后取消](acceptance.md#at25) · 受控 future 与 PostgreSQL | [M11](#m11) |
| <a id="t26"></a>**T26** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `GT/managedstats/TestManagedStatisticsPublication.java` | `testUnknownDuringChange`、`testLostReceiptWithMalformedControl`，联调另验 `testBoundedReconciliation` | [结果未知](acceptance.md#at26) · 真实 PostgreSQL、可控时钟 | [M06](#m06) [M07](#m07) [M11](#m11) [M22](#m22) |
| <a id="t27"></a>**T27** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsIdentityVerifier.java`、`TestMySqlManagedStatisticsTaskRetry.java` | `testSwitchSource`，`testSameNameDifferentServer`、`testBindingAcrossRetries`，登记换代待联调 | [切换数据源](acceptance.md#at27) · 两个独立 MySQL 实例 | [M01](#m01) [M03](#m03) [M19](#m19) [M20](#m20) [M21](#m21) |
| <a id="t28"></a>**T28** | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java) | `testRecoveryAfterRestart`，另见[存储测试](../P1-02.md#r02)的 `testMalformedPendingControl` | [重启恢复](acceptance.md#at28) · PostgreSQL 与协调端重启 | [M11](#m11) [M20](#m20) [M21](#m21) [M22](#m22) |
| <a id="t29"></a>**T29** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testReenableAfterDdl`，`testReenableAfterDdl` | [关闭与再启用](acceptance.md#at29) · 双数据库 | [M08](#m08) [M12](#m12) [M20](#m20) [M21](#m21) |
| <a id="t30"></a>**T30** | `YT/TestMySqlManagedStatisticsTaskRetry.java`、`TestMySqlManagedStatisticsIdentityVerifier.java` | `testBindingAcrossRetries`、`testProtectedPushdownAndRetry`，正式采集待联调 | [执行约束传递](acceptance.md#at30) · 分布式 MySQL 与重试注入 | [M10](#m10) [M16](#m16) [M19](#m19) |

### A.5　实际改动如何回填

- **从需求追代码**　从 1.1–1.5 的 M 编号逐行找 N、C、R 和 T。核对实际类名、方法签名、路径与测试结果。若合并或改名，在对应行登记最后的落点，保留原编号便于追溯。
- **从改动追需求**　实际 diff 中每个生产文件、测试、DDL、配置或 Maven 依赖都应回指至少一个 M 编号。R 类出现变更时说明具体原因并补测试。不得把复用清单视作改造清单。

实际提交号维护在[模块台账](progress.md#deps)，测试结果维护在[证据索引](acceptance.md#results)。涉及设计选择变化时保留[决策历史](decisions.md#history)。源码行号仅适用于文首基线，升级后按类名与方法签名核对。
