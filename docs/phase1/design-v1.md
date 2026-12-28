# 阶段 1　MySQL 单表托管统计技术设计

**技术设计** · [工程实施](implementation.md) · [研发进度](progress.md) · [技术决策](decisions.md) · [测试验收](acceptance.md) · [编号规范](implementation.md#numbering)

**设计目标**　维护身份用 `ANALYZE` 发布统计后，下一条独立业务查询能在正确的权限范围内，用同一版本补齐 MySQL 原生缺失的列去重值数（NDV），保留原生已知值。

| 从哪里开始 | 对照内容 |
| --- | --- |
| [总体架构](#architecture) · [共用契约](#contracts) | 采集、权限、发布、读取和回退路径 |
| [18 个模块](#modules) · [直接依赖与状态](progress.md#deps) | 通过 M 编号查模块设计、前置成果和实施状态 |
| [附录 A　代码映射](#mapping) · [测试方法](#test-map) | 从模块查文件与方法，从文件反查模块与用例 |
| [已确认决策](decisions.md#decisions) · [验证手册](acceptance.md#verification) | 核对实施依据、正反例和证据 |

**基线**　源码定位已按 `develop` 的 `b7e30ef33426` 复核（[485-SNAPSHOT](../../pom.xml#L13)）。项目负责人已于 2026-12-13 确认采用 [D1–D6](decisions.md#decisions)。[Q6、Q7](decisions.md#approved) 已确认 1.1 的 SPI 和受控身份范围。[后续决策](decisions.md#open)按步骤核对。SQL 属性、Java 符号、配置及数据库对象的实际落地情况见[进度表](progress.md)。

<a id="scope"></a>

## 1　技术边界

[总体设计第 8 节](../hbo-design/design-v1.md#phase-1)规定 `0.1 → 1.1 → 1.2 → 1.3 → 1.4 → 1.5` 的交付顺序。[需求中的采集与选源规则](../hbo-design/requirements.md#L39)和[权限与发布边界](../hbo-design/design-v1.md#L29)适用于每一步。

业务语句限 `retry_policy=TASK` 的 `SELECT`，沿用 B 组关闭原生 AQP 总开关和两项动作。维护人按 [D11 方案 A](decisions.md#p1-03-start) 在独立自动提交会话执行托管 `ANALYZE`。独立 PostgreSQL 只承担统计存储。其他业务源、空值比例采集、值域、文本大小、方案 4、HBO、评分、AQP 改造及收益矩阵按[后续排期](../hbo-design/design-v1.md#phase-2)推进。本阶段要保护下推关系，不要求推导任意下推结果的统计。

一条查询必须能关联到扫描节点实际使用的统计字段、来源和发布版本。各步骤的[验收标准](acceptance.md#gates)与[原生对照](acceptance.md#baseline)由测试验收文档维护。

<a id="architecture"></a>

## 2　总体架构

实线表示运行时数据或控制流，虚线表示约束、可选扩展或测试取证。M04–M07 是独立统计库及其访问逻辑，只有 coordinator 访问该库。M18 是测试。开发先后见[直接依赖表](progress.md#deps)和[五步实施顺序](implementation.md#steps)。

```mermaid
flowchart TB
  subgraph scope["01　对象与权限"]
    direction LR
    M01["M01 对象范围"] --> M03["M03 复用资格与键"]
    M02["M02 身份映射"] --> M03
  end
  MySQL[("MySQL 普通表")]
  subgraph collect["02　Trino 维护查询"]
    direction LR
    M08["M08 采集入口"] --> M09["M09 授权"]
    M09 --> M10["M10 行数"]
    M09 -.-> M16["M16 单列 NDV"]
    M10 --> M11["M11 暂存与发布"]
    M16 --> M11
  end
  subgraph store["03　独立 PostgreSQL 与访问层"]
    direction LR
    M06["M06 代次与幂等"] --> M05["M05 事务发布"]
    M05 --> M04[("M04 当前版本")]
    M04 --> M07["M07 按键读取"]
  end
  subgraph read["04　独立业务查询与诊断"]
    direction LR
    M12["M12 固定版本"] --> M14["M14 行数选源"]
    M13["M13 关系判定"] --> M14
    M13 -->|预计算| M15["M15 扫描取证"]
    M14 -->|仅行数| M15
    M14 -.-> M17["M17 NDV 补缺"]
    M17 --> M15
  end
  scope -.->|维护资格| collect
  MySQL -->|采集数据| collect
  collect -->|Trino 自动提交成功后发布完整批次| store
  scope -.->|共享范围| read
  MySQL -->|原生统计| read
  store -->|已发布版本| read
  read --> Out["SELECT · SHOW STATS · EXPLAIN"]
  Out -.-> M18["M18 跨查询验收"]
  store -.->|版本回执| M18
  style scope fill:#f3f6fc,stroke:#8295b5
  style collect fill:#eef9f4,stroke:#4f947e
  style store fill:#fff7e9,stroke:#bb873f
  style read fill:#eef6ff,stroke:#5785b7
  style M18 fill:#d9f3e9,stroke:#217660
```

<a id="contracts"></a>

## 3　共用契约

### 3.1　对象、权限和时间

| 契约 | 内容与不变量 |
| --- | --- |
| `Target` | connector 返回逻辑表、远端 catalog/schema/table 分量、关系范围及当前列名、类型和句柄。Java 句柄仅在查询内使用 |
| `Scope` | 可信配置取得 `clusterId, tenantId, accessScopeId, mappingVersion`。管理员为同对象、行、列和代理权限签发相同范围标识。维护资格与可见范围分开 |
| `K` | `Scope + catalog 实例标识 + 远端对象分量 + dataEpoch + FULL_TABLE + schemaFingerprint`。用有类型、长度边界和固定顺序的编码，区分空值与空串。发布、查库、查询缓存使用同一 K |
| `dataEpoch` | 实验数据装载代次。管理员在重建、重载或解除冻结前先撤销旧代次，核对数据和 DDL 后登记新代次。同名同结构不足以证明对象相同 |
| `schemaFingerprint` | 对原表有序列名和 Trino 类型签名做稳定摘要。裁列后匹配原表描述，不以投影集合重算整表指纹。列组另核对列名、类型和指标方法 |
| `batchId / generation` | 一次逻辑维护的稳定批次号及开始顺序。重试沿用二者，新提交的独立维护语句另分配。按预留顺序判定新旧，不依赖结束时间或墙钟，不推断源端快照顺序 |
| `Snapshot` | 完整 K、批次、代次、采集时间、发布时间、非负行数及可选的单列 NDV 组。缺失与零分开存储 |
| `Decision` | 字段、原始已知性、最终来源、实际采用版本或拒用原因。预取命中、选源采用、扫描消费分别记录 |

**限制**　MySQL 普通表句柄没有提供本设计所需的不可变数据快照证明。按 [D3](decisions.md#decisions) 在实验期间冻结数据代次。建议通过只读数据、管理员代次和前后指纹核验冻结条件。未登记的同名重建不能靠此方案自动识别。失去冻结保证先关闭复用，不能用缓存到期替代重新采集。若要求自动识别，需另选源端证据。

<a id="publication"></a>

### 3.2　存储、并发与发布确认

[D10 已确认方案 A](decisions.md#p1-02-start)。每个完整 K 在当前表中至多保留一个版本，全部 K 共用一个非循环序列。1.2 只建行数部分，1.5 扩展一个可空列组。数据库对象名见 [N05](#n05)。阶段 1 无需另建历史、覆盖资格或诊断表。

| 字段 | PostgreSQL 类型与约束 | 用途 |
| --- | --- | --- |
| `scope_key` | `bytea PRIMARY KEY`，实验范围的受控短键 | 存放完整 K 的规范编码，精确匹配 |
| `generation`、`batch_id` | `bigint NOT NULL`、`text NOT NULL` | 开始时以 `nextval` 预留正代次。批次 ID 由无前导零的十进制代次、冒号和随机 UUID 构成。UUID 使用 8-4-4-4-12 位十六进制分组，版本 4、变体 2，校验时忽略十六进制字母大小写。重放须保留原 ID |
| `collected_at`、`published_at` | `timestamptz NOT NULL` | 记录采集完成和发布时点，仅用代次排序 |
| `row_count` | `bigint NOT NULL CHECK (row_count >= 0)` | 保留原始整数，构造 Trino 估计时再转浮点 |
| `column_name`、`type_signature`、`ndv`、`method` | `text, text, bigint, text`，四项全空或全有，NDV 非负 | 1.5 追加。只采行数的新版清空整个列组，不拼接旧 NDV |

1. **开始**　授权成功后按逻辑维护请求预留序号，允许失败产生序列空洞。绑定本次 `queryId`、目标、K 和请求指标。禁止在分析属性时写库。
2. **暂存**　在 coordinator 的统计完成回调中核对一份无分组结果，复制数值并固定采集时间。不得保留页、连接或事务对象。
3. **发布**　在一个 `READ COMMITTED` 事务内以 `scope_key` 为冲突目标执行条件 UPSERT。仅当新 `generation` 更大时整行替换。未写入时持锁核对当前行，然后回滚这个无修改事务。同代同批同载荷为幂等成功，保留原发布时间。同代不同载荷报冲突。较小代次记为已被取代，禁止倒写。
4. **确认**　提交前失败回滚。若发出提交后应答丢失，用新连接按原键和批次复核。能确认已发布则完成，已有更新代次则不再重发。无法判断时记录“提交结果未知”，禁止新分配代次盲目重试。

**单表的查询边界**　`PUBLISHED` 表示已获提交应答或换连接查到了原批次同一载荷。原样重放返回 `DUPLICATE`。若已有更大代次，返回 `SUPERSEDED`，无法证明旧批次过去是否生效。复核遇到旧值、缺行、无效行、读库错误或预算耗尽均返回 `UNKNOWN`。可保留原 `Measurement` 后续单独调用 `confirmBatch`，该方法只读。当前表不能用于历史恢复。

**时间与键**　1.2 的输入 `Measurement` 是 `Batch`、UTC 采集时刻和非负行数。采集时刻截到微秒，避免数据库时间精度引起重放误判。`Snapshot` 追加数据库生成的 `publishedAt`，该值表示写入时点，不用于排序。整张表的完整 K 来自 M03，必须先完成授权。装配与 Trino 请求生命周期归 1.3。

**D11 方案 A 已批准**　[统计写算子](../../core/trino-main/src/main/java/io/trino/operator/StatisticsWriterOperator.java#L133)调用统计写入回调时，[Trino 自动提交](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1276)尚未完成。回调只暂存。M11 在原事务提交成功后调用 [`publish`](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L113)，分别判定库内发布结果和语句终态。发布开始前收到取消，丢弃暂存结果。发布过程中取消或断线，按原批次复核，不能从语句失败推断统计库已回滚。

| 统计库证据 | 本批次结论 | 维护语句处理 |
| --- | --- | --- |
| `PUBLISHED` 或 `DUPLICATE` | 已确认发布或原样重放 | 仅在未取消、未失败且满足原生完成条件时允许成功 |
| 明确未提交或同代冲突 | 本次发布失败 | 报告失败，保留已有完整版本 |
| `UNKNOWN` | 当前无法证明已发布或未发布 | 不报成功。保留原测量，只读复核，不重新发号或盲重试 |
| `SUPERSEDED` | 更新代次已生效，旧批次是否曾生效无法推断 | 不报本批次已确认发布，不覆盖新版 |

所有分支均遵循[取消和断线规则](decisions.md#p1-03-start)。复核只更新批次证据，已取消或失败的 Trino 终态不可逆。

### 3.3　方案 1 选源真值表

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

<a id="m01"></a>

#### M01　统计对象与范围

[前置依赖与状态](progress.md#p-m01)　 · 　**源码**　[N01](#n01) [N02](#n02) [C01](#c01) [C02](#c02) [R01](#r01)　 · 　**测试**　[T01](#t01)

```mermaid
flowchart LR
  A["TableHandle"] --> B["MySqlMetadata"]
  B --> C{"普通表且行集不变？"}
  C -->|是| D["远端身份与列绑定"]
  D --> E["Target"]
  C -->|否| F["拒绝采集或跳过读取"]
```

**已批准范围**　[D7](decisions.md#approved) 包含 [N01](#n01)、[C01](#c01) 和 [C02](#c02)。新增默认方法与转发实现一起验证，未接入的 connector 仍返回空。实际 MySQL 装配在 M08 完成。

**输入与输出**　当前 catalog 和句柄交给 MySQL 的 `getManagedStatisticsTarget`，返回远端对象、逻辑名称、行集及可追溯的列绑定。其余 connector 默认返回空。核心只使用 SPI 描述，不依赖 JDBC 实现类。

**实现**　先区分 procedure、命名关系和查询关系，再核对 `isSynthetic()`、额外引用、授权代理。只放行实验登记的普通表和能逐列映射的直接投影。命名关系本身不能证明是普通表，维护前须核查源端对象类型，排除视图及未验证的分区表。用 `getRequiredNamedRelation().getRemoteTableName()` 取实际分量，保留缺省 schema 语义。原表指纹与当前投影分开。

**验收**　同逻辑名、不同远端对象分开。过滤、表达式投影、额外表引用或代理不明不得产生合格目标。再验证原表与单纯裁列投影能指向同一代次。

<a id="m02"></a>

#### M02　管理员权限映射

[前置依赖与状态](progress.md#p-m02)　 · 　**源码**　[N03](#n03) [N04](#n04)　 · 　**测试**　[T02](#t02)

```mermaid
flowchart LR
  A["身份与目标"] --> B["按管理员映射查找"]
  F["版本化清单"] --> B
  B --> C{"唯一、有效、代理明确？"}
  C -->|是| D["Scope 与数据代次"]
  C -->|否| E["拒用原因"]
```

**已批准范围**　[D8](decisions.md#approved) 使用 [W、R、X 三类受控身份](acceptance.md#environment)。按实验登记真实授权、映射生效及失效时点和数据代次，使用受控时钟覆盖到期边界。

**输入与输出**　可信集群配置、会话身份、catalog 和对象共同查找映射。每行至少含身份、租户、对象范围、行策略版本、列掩码版本、代理范围、共同可见范围标识、维护资格、映射版本、有效期和数据代次。

**实现**　管理员校验实际权限后签发范围标识。整体读取同一版本清单，拒绝重复键和缺字段。缺失、歧义、过期时业务查询回到原生，显式采集报错。不可由 SQL、客户端自报租户或相似用户名推断权限相同。

**验收**　同身份冲突映射、源代理未知、当前时点达到有效期上界分别拒用。正例为维护人 W 与业务读者 R 拥有相同数据可见范围，但 R 没有维护资格。

<a id="m03"></a>

#### M03　复用资格与缓存键

[前置依赖与状态](progress.md#p-m03)　 · 　**源码**　[N03](#n03) [R02](#r02)　 · 　**测试**　[T02](#t02)

```mermaid
flowchart LR
  A["Target"] --> C["核对对象与有效权限"]
  B["Scope 与冻结代次"] --> C
  C -->|范围可证| D["规范键 K"]
  D --> E["发布键与读取键"]
  D --> F["查询内缓存键"]
  C -->|不确定| G["禁止共享"]
```

**契约**　`keyFor(Target, Scope)` 返回完整 K 或拒用原因。W、R 身份不同可以同键，二者可见范围必须一致。映射版本变化隔离旧记录。禁止用 `JdbcTableHandle.equals`、`toString()` 或原 SQL 作持久化身份。

**实现**　先判断资格，再查托管缓存。实验正例只放行无行过滤、无掩码、源代理已核实的整表范围。即使清单误配为同一个范围标识，实际策略不符也要拒用。原生 JDBC 缓存只保留原始统计。查询内快照不能用于其他身份，实验中变更映射须先撤销旧代次并终止受影响的在途复用。

**验收**　按 W→R→异租户 X→R 次序访问，X 取不到 W 的版本。逐次改变集群、租户、行策略、列掩码、源代理、映射版本、数据代次，分别断言拒用或不同键，且查库与缓存结论相同。

### 4.2　步骤 1.2 · 独立 PostgreSQL 发布与读取

<a id="m04"></a>

#### M04　最小存储模型

[前置依赖与状态](progress.md#p-m04)　 · 　**源码**　[N05](#n05) [N06](#n06) [C03](#c03)　 · 　**测试**　[T03](#t03)

```mermaid
flowchart LR
  A["K 与人工行数"] --> B["校验非负整数"]
  B --> C["Measurement"]
  S[("代次序列")] --> C
  C -->|事务发布| D[("当前版本表")]
  D --> E["回读 Snapshot 和发布时间"]
```

**交付**　按[存储契约](#publication)部署独立 schema 内的序列和行数表。由维护流程一次部署 DDL，业务查询不得建表或迁移。1.2 先用人工记录，测试无需启动 MySQL。

**实现**　复用根 POM 已管理的 PostgreSQL 驱动版本。业务 MySQL 连接与统计库连接分离，只有 coordinator 拿到统计库凭据。读写显式列名和参数绑定，凭据不得出现在日志或测试证据。

**验收**　负行数、缺主键、缺代次、缺采集时间应失败。以 0 和 18,000 做合法输入，核对完整 K、行数、代次和带时区时间。检查没有额外历史表。

<a id="m05"></a>

#### M05　原子发布与回滚

[前置依赖与状态](progress.md#p-m05)　 · 　**源码**　[N06](#n06)　 · 　**测试**　[T03](#t03)

```mermaid
flowchart LR
  A["写连接"] --> B["整行条件写入"]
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

[前置依赖与状态](progress.md#p-m06)　 · 　**源码**　[N06](#n06)　 · 　**测试**　[T03](#t03)

```mermaid
flowchart TB
  A["begin 预留代次"] --> B{"比较来者与当前代次"}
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

**契约**　`reserveBatch` 只在一次逻辑维护开始时获取序号。任务重试或回调重放沿用原批次。结果区分 `PUBLISHED`、`DUPLICATE`、`SUPERSEDED`、`UNKNOWN`，同代异值报错。维护人应能获知哪个批次未成为当前版。

**实现**　图表示事务判定语义。实际先执行原子条件写，未更新再分类，避免先查后写。重试比较固定的采集载荷，排除数据库生成的发布时间。应答异常用新连接核验，确定未提交才允许原批次重试。

**验收**　A 先开始、B 后开始，先完成 B 再完成 A，仍读 B。重复 B 不改变发布时间。篡改同代行数须失败。较新 C 回滚后 B 仍适用。

<a id="m07"></a>

#### M07　已发布版本读取

[前置依赖与状态](progress.md#p-m07)　 · 　**源码**　[N06](#n06)　 · 　**测试**　[T03](#t03)

```mermaid
flowchart LR
  A["已授权的键集合"] --> B["去重和参数绑定"]
  B --> C[("已提交的当前版本")]
  C --> D{"键和载荷合法？"}
  D -->|是| E["按 K 返回 Snapshot"]
  D -->|否| F["不返回该键，保留其他有效行"]
```

**契约**　`readPublished(keys)` 或 `readPublished(keys, remaining)` 只比对完整 K，不查同名、旧代次或其他租户。空集不借连接。结果以 K 索引，缺项与已测得的零可区分。

**实现**　`ScopeKey.encoded()` 的完整字节同时用于绑定和结果匹配。每次用一条参数化 `IN` 查询返回已提交行。[Batch 构造器](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L305)统一校验代次前缀和完整 UUID。`decode` 同时检查两个时间及行数。损坏行与缺项均不进入结果，其他合法键继续返回不可变快照。1.5 再校验列组。连接、执行和取回共用读预算，调用方可传入更短的剩余时间。

**验收**　混合正确键、旧映射键、未命中和损坏记录，只有完整且适用的值进入 M12。两次独立事务在刷新前后分别读取，不能观察到跨版本拼接。

### 4.3　步骤 1.3 · 托管 ANALYZE 采集表行数

<a id="m08"></a>

#### M08　托管入口与参数

[前置依赖与状态](progress.md#p-m08)　 · 　**源码**　[N07](#n07) [N08](#n08) [C04](#c04) [C05](#c05) [R03](#r03)　 · 　**测试**　[T04](#t04)

```mermaid
flowchart LR
  A["ANALYZE WITH"] --> B["AnalyzePropertyManager"]
  B --> C{"显式请求托管？"}
  C -->|是| D["校验目标与列参数"]
  C -->|未指定| E["原生处理"]
  D -->|合法| F["采集描述"]
  D -->|非法| G["分析失败，无写入"]
```

**入口**　按 [D2](decisions.md#decisions) 复用 `ANALYZE ... WITH`，增加 `target` 和 `columns`。拟通过 JDBC connector 的可选属性提供者仅为 MySQL 注册这两个属性。省略目标维持现有处理，包括 MySQL 当前普通 Trino `ANALYZE` 不支持的行为。MySQL 服务端 `ANALYZE TABLE` 仍是另一种维护操作。

**实现**　复用现有解析、属性求值和重复属性检查。未知目标、未指定托管目标却传列、空列清单、重复列、列不存在、非准入表均拒绝。1.3 仅接受不传列，1.5 才放开指定一列。描述阶段不预留批次、不扫描、不发布。

**验收**　非法属性组均在采集前失败，无统计库写入。对比改造前后裸 `ANALYZE` 的结果或错误码，验证其他 JDBC catalog 没有新属性。

<a id="m09"></a>

#### M09　维护身份授权

[前置依赖与状态](progress.md#p-m09)　 · 　**源码**　[C03](#c03) [C06](#c06) [R04](#r04)　 · 　**测试**　[T05](#t05)

```mermaid
flowchart TB
  A["visitAnalyze 登记列引用"] --> B["原有 INSERT 校验"]
  B --> C["Analyzer 检查列读取"]
  C --> D{"自动提交、范围和维护资格均通过？"}
  D -->|通过| E["允许 begin"]
  B -->|拒绝| F["采集失败，旧版保留"]
  C -->|拒绝| F
  D -->|拒绝| F
```

**关键顺序**　`StatementAnalyzer.visitAnalyze` 在注册列引用和检查 `INSERT` 前已请求采集描述。列读取校验由 `Analyzer.analyze` 稍后执行。即使只采一列，也保留上游对全部登记列的读取检查。

**实现**　引擎在预留批次和采集前核实托管请求处于独立自动提交上下文，拒绝显式事务。检查 W 的维护资格、可见范围、行过滤和列掩码。从实际源连接或独立可信证据核实代理身份，不得使用清单自证或采信会话自报值。代理未知或不匹配时拒绝。原生授权拒绝按原路径报错，管理员映射不能赋予权限。若存在行过滤或掩码，拒绝本阶段整表托管采集，防止把原始聚合错误标记为受限数据。

**验收**　已有 V1 时分别撤读、撤 `INSERT`、撤维护资格、加行过滤或掩码。每次检查语句失败、无新发布、原适用身份仍能回读 V1。恢复授权后正例通过。

<a id="m10"></a>

#### M10　MySQL 行数采集

[前置依赖与状态](progress.md#p-m10)　 · 　**源码**　[N02](#n02) [N08](#n08) [R05](#r05)　 · 　**测试**　[T04](#t04) [T05](#t05)

```mermaid
flowchart LR
  A["MySqlMetadata"] --> B["ConnectorAnalyzeMetadata"]
  B --> C["LogicalPlanner 整表扫描"]
  C --> D["ROW_COUNT 聚合"]
  D --> E["无分组统计结果"]
```

**契约**　MySQL 核实目标后返回原始扫描句柄与 `TableStatisticsMetadata`，表指标只有 `ROW_COUNT`，列指标和分组均为空。不得另发 SQL 绕过 Trino 采集流程。

**实现**　复用 `createAnalyzePlan`、`StatisticsAggregationPlanner` 和统计写算子。要求一份无分组记录，行数为单位置、非空、非负 BIGINT。空表产出已知零。允许引擎合法优化聚合，以逻辑范围与结果为准。

**验收**　视图、过滤关系、过程句柄和未登记对象不能得到合格描述。受控空表及真实表各自与独立 `COUNT(*)` 比较，不能用原生行数估计代替实测行数。

<a id="m11"></a>

#### M11　采集生命周期与发布

[前置依赖与状态](progress.md#p-m11)　 · 　**源码**　[N04](#n04) [N09](#n09) [N10](#n10) [C06](#c06) [C07](#c07) [C08](#c08) [C09](#c09) [R06](#r06)　 · 　**测试**　[T05](#t05) [T06](#t06)

```mermaid
flowchart TB
  A["begin 绑定 K、批次与查询"] --> B["coordinator 统计写算子"]
  B --> C["finish 校验并暂存不可变值"]
  C --> D["移交待发布对象，再清理查询"]
  D --> E{"清理和 Trino 自动提交成功？"}
  E -->|否| F["丢弃暂存，不发布"]
  E -->|是| Q{"发布开始前已取消？"}
  Q -->|是| F
  Q -->|否| G["异步发布原批次"]
  G -->|正常返回或明确失败| J{"判定批次结果"}
  G -->|回执不明、取消或断线| I["按原批次复核，保留取消语义"]
  I --> J
  J -->|PUBLISHED 或 DUPLICATE| H["仅未取消且未失败时放行原生完成条件"]
  J -->|UNKNOWN 或 SUPERSEDED| K["不报成功，不重发"]
  J -->|明确失败| L["保留失败原因"]
```

**分流**　`MetadataManager` 只为明确的托管请求、已准入的 connector 和已核实的原始句柄登记上下文。描述走 MySQL 实现。begin 沿用原 catalog、事务和扫描句柄，预留批次并返回 `AnalyzeTableHandle`。finish 按查询、目标和批次匹配，无分组结果只移交一次。托管目标由 coordinator 接管 begin 和 finish，普通目标继续 connector 三步回调。

**移交与发布**　[进入 FINISHING](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1257) 后，在 `cleanupQuery` 前一次性取走待发布对象。清理或原事务提交失败时释放对象。提交成功回调只向有界 I/O 执行器派发工作，不阻塞直接回调线程。任务出队时仍须让取消和发布开始互斥，排队期间已取消则不调用发布。重复回调不得再次移交、发号或写库。

**完成与复核**　托管请求必须同时满足[原生完成条件](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1306)和[发布确认条件](#publication)。即使结果页已消费，也不能在确认前完成。提交应答丢失时沿用 M06 的新连接复核及剩余写预算。发布中取消或断线时，保留原 `Measurement`，按原 K、代次、批次、采集时间和行数核对。后续单独复核使用只读 [`confirmBatch`](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L163)。不因复核改写语句终态，完成清理后释放查询上下文及连接。非托管查询不新增等待。

**验收**　空回调、多分组、错句柄、缺块、清理失败或原事务失败均不发布。重复完成只移交一次。回调已到但事务未提交时，其他读者只能看到 V1。原生目标回调次数和顺序与基线一致。用[发布与取消验收矩阵](acceptance.md#d11-tests)覆盖原事务成功至发布开始的间隔，以及统计库提交与客户端收到回执之间的间隔。

### 4.4　步骤 1.4 · 接入方案 1，先验证表行数

<a id="m12"></a>

#### M12　查询内预取与固定

[前置依赖与状态](progress.md#p-m12)　 · 　**源码**　[N04](#n04) [N09](#n09) [C06](#c06) [C07](#c07) [C09](#c09) [C10](#c10)　 · 　**测试**　[T07](#t07) [T10](#t10)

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

**接入点**　在 `LogicalPlanner.plan(Analysis, Stage, boolean)` 拿到已授权的原始句柄，首次成本估计前调用拟增的 `Metadata.prepareManagedStatistics`。只接纳 `TASK + SELECT` 及其诊断查询。排除写入、维护、视图和身份不明的代理路径。`SHOW STATS` 与 `EXPLAIN` 经 `QueryExplainer` 的内层查询进入相同入口，避免外层改写覆盖内层结果。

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

**契约**　`merge(nativeStats, snapshot, binding)` 是无 I/O 的确定性函数，输出有效统计和逐字段决策。`MetadataManager.getTableStatistics` 先取 connector 原始结果，再对 M12 的查询内值执行 M13 资格判断和合并。未改变任何字段时返回原对象。原生异常照常传播。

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

[前置依赖与状态](progress.md#p-m16)　 · 　**源码**　[N02](#n02) [N05](#n05) [N06](#n06) [N08](#n08) [N10](#n10) [R05](#r05)　 · 　**测试**　[T03](#t03) [T04](#t04) [T06](#t06)

```mermaid
flowchart TB
  A["显式 columns"] --> B{"一列且名称、类型合格？"}
  B -->|否| C["分析失败，保留旧版"]
  B -->|是| D["同一整表聚合"]
  D --> E["count 对应行数"]
  D --> F["approx_distinct 对应 NDV"]
  E --> G["校验同批载荷"]
  F --> G
  G --> H["一次发布"]
```

**契约**　正例仅开放确认的 `integer` 过滤列。按 connector 实际列名与类型绑定，不按输出顺序取第一个块。列名、类型签名和指标方法随版本发布。未传列仍只采行数。

**实现**　同一 `TableStatisticsMetadata` 追加 `ColumnStatisticMetadata` 的 `NUMBER_OF_DISTINCT_VALUES`。按 `ComputedStatistics` 对应键解码单值 BIGINT。请求列缺块、类型不符、负值、空块或多记录均使该次发布失败。近似值不作强制截断，越界按 M17 拒用。只刷新行数时旧列组必须清空。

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

**失败定位**　无发布查 M04–M11，版本正确却没取到查 M01–M03、M12，取到却未采用查 M13–M17。结果错误或隔离失效立即关闭读取并保留现场。耗时只作观察，阶段 1 不设提速通过线。

<a id="mapping"></a>

## 附录 A　代码变更映射

**对照方式**　先从[研发任务表](progress.md#deps)按 M 编号查文件，或在附录直接搜索类名、方法名、SQL 对象名。每行末尾可返回负责模块和测试。一个编号可含同一接口的实现、转发或装配位置。N 表示拟新增，C 表示拟修改，R 表示只复用，T 标识测试。所有编号都是设计定位符，不代表已有提交。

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

步骤 1.1 已合入本地 `develop`（`d0d3d47affdd`）。文件、符号与提交见[代码清单](../P1-01.md)，M03 交给 M04、M07 的键契约见[交接文档](../handover/phase1/P1-01.md)。步骤 1.2 [已合入本地 `develop`](acceptance.md#p1-02-merge)，存储实现与 T03 见[逐文件清单](../P1-02.md)。1.3–1.5 列出规划路径和符号。`Target`、`K` 是正文的契约简称，分别对应 `ManagedStatisticsTarget`、`ScopeKey`。

| 编号 | 拟新增位置 | 类、函数或对象 | 责任与核对要点 | 模块 · 测试 |
| --- | --- | --- | --- | --- |
| <a id="n01"></a>**N01** | `S/connector/ManagedStatisticsTarget.java` | `ManagedStatisticsTarget`，内部列描述 `ColumnBinding` | SPI 值对象，携带逻辑名、远端名分量、整表范围和原列与当前句柄的绑定。只给协调端使用，核心不导入 MySQL 类 | [M01](#m01) · [T01](#t01) |
| <a id="n02"></a>**N02** | `Y/MySqlMetadata.java` | `MySqlMetadata extends DefaultJdbcMetadata`，1.1 已实现 `getManagedStatisticsTarget`、`baseColumnNames`，后续增加 `getStatisticsCollectionMetadata` | 1.1 使用独立的源端列核验，避免逻辑名称缓存错配。后续按句柄确认 M13 资格，托管目标返回 `ConnectorAnalyzeMetadata`。未显式请求时委托父类，保留不支持行为。采集目标不替换 JDBC 扫描句柄 | [M01](#m01) [M10](#m10) [M13](#m13) [M16](#m16) · [T01](#t01) [T03](#t03) [T04](#t04) [T05](#t05) [T06](#t06) [T08](#t08) |
| <a id="n03"></a>**N03** | `G/managedstats/ManagedStatisticsScope.java` | `load`、`resolve`、`keyFor`，内部 `Scope`、`ScopeKey` | 加载管理员清单，完成身份、策略、对象和版本比对，统一构造 K。用拒用原因区分缺映射、失效和代理未知 | [M02](#m02) [M03](#m03) · [T02](#t02) |
| <a id="n04"></a>**N04** | `G/managedstats/ManagedStatisticsConfig.java` | 1.1 已实现 `setEnabled`、`setClusterId`、`setScopeFile`，后续增加 `setReadEnabled`、`setJdbcUrl`、`setReadTimeout`、`setWriteTimeout`、`setDiagnosticsEnabled` | 托管总开关、读取及诊断开关默认关。绑定映射路径、独立库、预算。凭据引用环境密钥。仅部署到 coordinator，参数名为提议 | [M02](#m02) [M11](#m11) [M12](#m12) · [T02](#t02) [T05](#t05) [T06](#t06) [T07](#t07) |
| <a id="n05"></a>**N05** | [001-row-count.sql](../../core/trino-main/src/main/resources/managedstats/001-row-count.sql)（1.2 已实现），`002-column-ndv.sql` 留给 1.5 | `managed_stats.collection_generation`、`managed_stats.current_table_stats` | 001 定义序列、键与行数约束，002 仅追加列组和全有或全空约束。由维护人部署，字段见第 3.2 节 | [M04](#m04) [M16](#m16) · [T03](#t03) [T04](#t04) [T06](#t06) |
| <a id="n06"></a>**N06** | [PostgresManagedStatisticsStore.java](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java) | `reserveBatch`、`publish`、`readPublished`、`confirmBatch`，内部 `Batch`、`Measurement`、`Snapshot`、`PublishResult`、`Deadline`、`ConnectionFactory` | 预留序号、事务 UPSERT、按键批读、提交不明回查。`Batch` 拒绝代次不匹配及非标准随机 UUID，`decode` 过滤无效行，`confirmBatch` 对无效行返回 `UNKNOWN`。读写资源和时限分离。1.5 扩展载荷，不增加第二条独立发布路径 | [M04](#m04) [M05](#m05) [M06](#m06) [M07](#m07) [M16](#m16) · [T03](#t03) [T04](#t04) [T06](#t06) |
| <a id="n07"></a>**N07** | `J/JdbcAnalyzePropertiesProvider.java` | `getAnalyzeProperties()` | 可选提供者返回属性元数据。未绑定时返回的属性列表为空，不给所有 JDBC 数据源开放采集 | [M08](#m08) · [T04](#t04) |
| <a id="n08"></a>**N08** | `Y/MySqlAnalyzeProperties.java`、`Y/MySqlMetadataFactory.java` | `getAnalyzeProperties`、`decodeColumns`，工厂重写 `create(JdbcClient)` | 解析目标和列。工厂继承 `DefaultJdbcMetadataFactory`，复用事务缓存客户端，将原监听器集合和预计算开关传给 N02 | [M08](#m08) [M10](#m10) [M16](#m16) · [T03](#t03) [T04](#t04) [T05](#t05) [T06](#t06) |
| <a id="n09"></a>**N09** | `G/managedstats/ManagedStatisticsManager.java` | `registerTarget`、`begin`、`stage`、`takePending`、`prepare`、`lookup`、`recordScan`、`cleanup` | 维护查询级截止时刻、一次性移交和按键去重的预取快照。向 N06 传递剩余时间，记录读库等待与回退。用查询内短标识关联原始关系、选源与消费，结束释放。避免暴露原始权限键 | [M11](#m11) [M12](#m12) [M15](#m15) · [T05](#t05) [T06](#t06) [T07](#t07) [T08](#t08) [T10](#t10) |
| <a id="n10"></a>**N10** | `G/managedstats/PendingStatisticsPublication.java` | `fromComputedStatistics`、`publishAsync` | 校验并复制单份聚合值，冻结 K、代次、批次与采集时间。M11 在原事务提交成功后异步发布，受写预算约束。保留原 `Measurement` 供复核 | [M11](#m11) [M16](#m16) · [T03](#t03) [T04](#t04) [T05](#t05) [T06](#t06) |
| <a id="n11"></a>**N11** | `G/managedstats/ManagedStatisticsMerger.java` | `merge`、`isConsistent`，内部 `Decision`、`MergeResult` | 按表及列逐字段补缺，保留原始组供回退，输出有效统计及来源。纯函数不访问数据库 | [M14](#m14) [M17](#m17) · [T09](#t09) |

### A.2　拟修改的已有文件与方法

C01、C02 已在 1.1 实现，链接指向实际方法。其余条目的链接指向基线中的原方法或计划插入点。

| 编号 | 基线文件 | 具体位置与拟议增量 | 责任与核对要点 | 模块 · 测试 |
| --- | --- | --- | --- | --- |
| <a id="c01"></a>**C01** | [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L468) | 已新增默认方法 `getManagedStatisticsTarget(ConnectorSession, ConnectorTableHandle)` | 返回 `Optional<ManagedStatisticsTarget>`，默认空。描述关系不读取统计库，不改变现有 `getTableStatistics` 的原生职责 | [M01](#m01) · [T01](#t01) |
| <a id="c02"></a>**C02** | [TracingConnectorMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingConnectorMetadata.java#L357)、[ClassLoaderSafeConnectorMetadata.java](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/classloader/ClassLoaderSafeConnectorMetadata.java#L379)、[LakehouseMetadata.java](../../plugin/trino-lakehouse/src/main/java/io/trino/plugin/lakehouse/LakehouseMetadata.java#L366) | 已各新增 `getManagedStatisticsTarget` 实现 | 分别保留 tracing、正确的插件类加载器和 Lakehouse 句柄路由。Lakehouse 所属 connector 在本期默认返回空。不得为通过反射测试简单排除新方法 | [M01](#m01) · [T01](#t01) |
| <a id="c03"></a>**C03** | [core/trino-main/pom.xml](../../core/trino-main/pom.xml#L381)、[plugin/trino-mysql/pom.xml](../../plugin/trino-mysql/pom.xml#L234) | 主模块 1.2 已增加 `org.postgresql:postgresql` 运行依赖，MySQL 集成测试按 T05/T10 增加 `testcontainers-postgresql` 测试依赖 | 沿用[根 POM 管理的驱动](../../pom.xml#L2153)。复用[主模块测试容器](../../core/trino-main/pom.xml#L518)。不得给 MySQL 生产插件增加统计库连接职责 | [M04](#m04) [M09](#m09) [M18](#m18) · [T03](#t03) [T05](#t05) [T10](#t10) |
| <a id="c04"></a>**C04** | [JdbcModule.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L53)、[JdbcConnector.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcConnector.java#L59) | `JdbcModule.setup`、`JdbcConnector` 构造函数，新增 `getAnalyzeProperties` 覆写 | 声明 N07 可选绑定，注入后提供不可变属性列表。未绑定时保持空列表，回归其他 JDBC catalog | [M08](#m08) · [T04](#t04) |
| <a id="c05"></a>**C05** | [MySqlClientModule.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClientModule.java#L48) | `setup(Binder)` | 仅在 MySQL 绑定 N08 的提供者和元数据工厂。覆盖 [JdbcMetadataFactory 默认绑定](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L66)，继续复用 [create 的事务缓存](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadataFactory.java#L46) | [M08](#m08) · [T04](#t04) |
| <a id="c06"></a>**C06** | [MetadataManager.java](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L209) | 构造函数、[getStatisticsCollectionMetadata](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L1167)、[beginStatisticsCollection](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L1178)、[finishStatisticsCollection](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L1190)、[getTableStatistics](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L560)、[cleanupQuery](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L1232) | 注入可选 N09。显式托管目标与原生回调分流。复核有效范围，注册、暂存、交接。读取原生统计后仅在合格范围调用 N11，查询结束释放。实现 C07 新接口 | [M09](#m09) [M11](#m11) [M12](#m12) [M14](#m14) · [T05](#t05) [T06](#t06) [T07](#t07) [T09](#t09) |
| <a id="c07"></a>**C07** | [Metadata.java](../../core/trino-main/src/main/java/io/trino/metadata/Metadata.java#L190)、[TracingMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingMetadata.java#L348)、[AbstractMockMetadata.java](../../core/trino-main/src/test/java/io/trino/metadata/AbstractMockMetadata.java#L251) | 新增 `prepareManagedStatistics`、`takePendingStatisticsPublication`、`recordManagedStatisticsScan` | 批量登记并预取、清理前一次性提取待发布值、记录扫描消费。同步更新引擎 tracing 委托及测试替身。无托管上下文时分别为空操作、无待发布对象、无记录 | [M11](#m11) [M12](#m12) [M15](#m15) · [T05](#t05) [T06](#t06) [T07](#t07) [T08](#t08) [T10](#t10) |
| <a id="c08"></a>**C08** | [QueryStateMachine.java](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1257) | `transitionToFinishing` 及其提交成功、失败回调，核对 `transitionToFinishedIfReady`、[`transitionToCanceled`](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1321)、`transitionToFailed` | 清理前一次移交，原事务成功后衔接发布 future。按 [D11](#publication) 控制发布开始与完成，保留取消状态和首个失败原因。非托管查询保持现有提交路径 | [M11](#m11) · [T05](#t05) [T06](#t06) |
| <a id="c09"></a>**C09** | [ServerMainModule.java](../../core/trino-main/src/main/java/io/trino/server/ServerMainModule.java#L201)、[PlanTester.java](../../core/trino-main/src/main/java/io/trino/testing/PlanTester.java#L408)、[TestingMetadataManager.java](../../core/trino-main/src/test/java/io/trino/metadata/TestingMetadataManager.java#L109) | `setup`、`PlanTester` 构造函数、`TestingMetadataManager.Builder.build` | 注册可选协调器依赖和配置，只有启用的 coordinator 建立统计库访问与受管执行器，worker 及默认测试用空实现。更新直接构造 `MetadataManager` 的两个位置 | [M11](#m11) [M12](#m12) · [T05](#t05) [T06](#t06) [T07](#t07) |
| <a id="c10"></a>**C10** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L256) | `plan(Analysis, Stage, boolean)` | 在首次成本估计前按 [Analysis.getTables](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L683) 取得授权完成的基础表，调用 C07，区分维护和查询。重复规划只取已固定的上下文 | [M12](#m12) · [T07](#t07) |
| <a id="c11"></a>**C11** | [TableScanStatsRule.java](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L55)、[StatsCalculatorModule.java](../../core/trino-main/src/main/java/io/trino/cost/StatsCalculatorModule.java#L62) | `TableScanStatsRule` 构造函数、`doCalculate`、`StatsRulesProvider.get` | 用规则工厂已有的 `Metadata` 传入 C07 的诊断入口。标注预计算与实际统计输入，关联查询、节点和关系。保留原短路顺序及数值算法，不新增统计库请求 | [M13](#m13) [M15](#m15) · [T01](#t01) [T08](#t08) [T10](#t10) |

### A.3　只复用的调用点及回归边界

下列方法用于对照，不计划为本阶段改动其既有语义。同一类若还有 C 编号，以具体方法区分。

| 编号 | 已有文件 | 复用方法 | 为什么保留 | 模块 · 测试 |
| --- | --- | --- | --- | --- |
| <a id="r01"></a>**R01** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L142)、[JdbcNamedRelationHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcNamedRelationHandle.java#L51) | `asPlainTable`、`getRequiredNamedRelation`、`getRemoteTableName`、`equals` | 取远端名时保留各分量。命名句柄的相等比较未覆盖所有远端信息，不可直接用作持久化键 | [M01](#m01) · [T01](#t01) |
| <a id="r02"></a>**R02** | [CachingJdbcClient.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/CachingJdbcClient.java#L495)、[CachingTableStatsProvider.java](../../core/trino-main/src/main/java/io/trino/cost/CachingTableStatsProvider.java#L45) | 两处 `getTableStatistics` | JDBC 只缓存原生统计。查询内 provider 维持现有契约，托管快照的权限边界由 M03、M12 负责 | [M03](#m03) · [T02](#t02) |
| <a id="r03"></a>**R03** | [Connector.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/Connector.java#L171)、[ConnectorServices.java](../../core/trino-main/src/main/java/io/trino/connector/ConnectorServices.java#L208)、[AbstractCatalogPropertyManager.java](../../core/trino-main/src/main/java/io/trino/metadata/AbstractCatalogPropertyManager.java#L54) | `getAnalyzeProperties`、`ConnectorServices` 构造函数、`getProperties` | 复用属性注册、求值和类型检查。[现有 ANALYZE 语法](../src/main/sphinx/sql/analyze.md#L6)已包含 WITH，无需新语法 | [M08](#m08) · [T04](#t04) |
| <a id="r04"></a>**R04** | [StatementAnalyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L935)、[Analyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analyzer.java#L105)、[AccessControl.java](../../core/trino-main/src/main/java/io/trino/security/AccessControl.java#L652) | `Visitor.visitAnalyze`、`analyze`、`checkCanSelectFromColumns`、`checkCanInsertIntoTable`、`getRowFilters`、`getColumnMasks` | 保留原生读取与 INSERT 检查。实际可见范围的附加核验在 C06 完成，不跳过上游授权 | [M09](#m09) · [T05](#t05) |
| <a id="r05"></a>**R05** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L419)、[StatisticsAggregationPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L70)、[ComputedStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/ComputedStatistics.java#L67) | `createAnalyzePlan`、`createStatisticsAggregation`、[createColumnAggregation](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L132)、`getTableStatistics`、`getColumnStatistics` | 复用 `ROW_COUNT → count`、`NUMBER_OF_DISTINCT_VALUES → approx_distinct`，按指标键解码。C10 只改预取入口 | [M10](#m10) [M16](#m16) · [T03](#t03) [T04](#t04) [T05](#t05) [T06](#t06) |
| <a id="r06"></a>**R06** | [BeginTableWrite.java](../../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/BeginTableWrite.java#L152)、[PlanFragmenter.java](../../core/trino-main/src/main/java/io/trino/sql/planner/PlanFragmenter.java#L317)、[LocalExecutionPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LocalExecutionPlanner.java#L3433)、[StatisticsWriterOperator.java](../../core/trino-main/src/main/java/io/trino/operator/StatisticsWriterOperator.java#L125) | 三处 `visitStatisticsWriterNode` 与 `StatisticsWriterOperator.getOutput` | 复用 begin、coordinator 分布、finish 回调与输出。保留 [AnalyzeTableHandle](../../core/trino-main/src/main/java/io/trino/metadata/AnalyzeTableHandle.java#L22) 的原有字段 | [M11](#m11) · [T05](#t05) [T06](#t06) |
| <a id="r07"></a>**R07** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L244)、[PushPredicateIntoTableScan.java](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushPredicateIntoTableScan.java#L275)、[Rules.java](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/Rules.java#L29) | `isSynthetic`、`pushFilterIntoTableScan`、`deriveTableStatisticsForPushdown` | 受限关系识别和下推前估计仍按原生路径处理，禁止覆写下推后节点 | [M13](#m13) · [T01](#t01) [T08](#t08) |
| <a id="r08"></a>**R08** | [MySqlClient.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1254)、[DefaultJdbcMetadata.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadata.java#L1517)、[TableStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/TableStatistics.java#L92)、[ColumnStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/ColumnStatistics.java#L112) | `getTableStatistics`、`readTableStatistics`、`builder` | connector 继续提供原始统计。无索引和直方图时 [MySQL 可仅返回行数](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1295)，在其上层补值 | [M14](#m14) [M17](#m17) · [T09](#t09) |
| <a id="r09"></a>**R09** | [SqlQueryExecution.java](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L421)、[QueryExplainer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/QueryExplainer.java#L196)、[ShowStatsRewrite.java](../../core/trino-main/src/main/java/io/trino/sql/rewrite/ShowStatsRewrite.java#L151) | `start`、`getLogicalPlan`、`rewriteShowStats` | 独立业务查询、计划解释和统计展示都使用表统计 provider。三个入口的 provider 实例可以不同，展示列维持原结构。M15 的等值估计复用 [StatisticRange.overlapPercentWith](../../core/trino-main/src/main/java/io/trino/cost/StatisticRange.java#L99) 和 [ComparisonStatsCalculator.estimateFilterRange](../../core/trino-main/src/main/java/io/trino/cost/ComparisonStatsCalculator.java#L134) | [M15](#m15) [M18](#m18) · [T08](#t08) [T10](#t10) |
| <a id="r10"></a>**R10** | [MySqlQueryRunner.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/MySqlQueryRunner.java#L40)、[TestingMySqlServer.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestingMySqlServer.java)、[TestGetTableStatisticsOperations.java](../../testing/trino-tests/src/test/java/io/trino/tests/TestGetTableStatisticsOperations.java#L59) | `builder`、`Builder.build`、`TestingMySqlServer`、`testTwoWayJoin`、`testThreeWayJoin` | 复用容器及查询框架，保留原生统计调用计数回归。默认 runner 使用 TPCH，真实 TPC-DS 单表按[实验准备](acceptance.md#environment)另行装载 | [M18](#m18) · [T10](#t10) |

<a id="test-map"></a>

### A.4　测试文件与用例反查

T01–T10 按验证场景分组，按[测试层次](acceptance.md#test-levels)选择执行时机。各组的输入与断言见下表，已执行的范围见[实测证据](acceptance.md#results)。例如 T03 的行数部分在 1.2 验证，列组替换留给 1.5。T06 中状态机时序与取消用例放在现有状态机测试，载荷和移交用例放在新测试类。

| 编号 | 测试位置与动作 | 拟增测试方法 | 输入与断言 | 模块 |
| --- | --- | --- | --- | --- |
| <a id="t01"></a>**T01** | 新增 `YT/TestMySqlManagedStatisticsMetadata.java` | `testBaseRelationIdentity`、`testRejectSyntheticRelation`、`testProjectionBinding`、`testOriginalSchema`、`testUnsupportedColumn`、`testControlledIdentities` | 同名异对象、过滤、限制、Join、视图、分区、裁列、原列完整性和真实身份联调。再跑 [TestJdbcTableHandle.testEquivalence](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/TestJdbcTableHandle.java#L40) | [M01](#m01) [M13](#m13) |
| <a id="t02"></a>**T02** | 新增 `GT/managedstats/TestManagedStatisticsScope.java`、`TestManagedStatisticsConfig.java`，与 T01 联调 | `testEquivalentReaders`、`testScopeIsolation`、`testStaleMapping`、`testMappingCannotGrantAccess`、`testInvalidManifest`、`testKeyDimensions`、`testClusterCatalogAndProxy`、`testRebuildAndProjection`、`testRemoteComponents`、`testDefaults`、`testExplicitPropertyMappings` | 受控时钟测到期边界。参数化改变集群、租户、过滤、掩码、代理和代次。核对授权及键，禁止跨范围缓存命中 | [M02](#m02) [M03](#m03) |
| <a id="t03"></a>**T03** | [TestPostgresManagedStatisticsStore.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | `testRoundTrip`、`testAtomicRollback`、`testDuplicateAndConflict`、`testOlderBatchFinishesLast`、`testLostAcknowledgement`、`testBatchIdFormat`、`testMixedBatchWithInvalidUuid`、`testConfirmBatchWithInvalidUuid` 等见[测试映射](../P1-02.md#t03)。`testReplaceColumnGroup` 留给 1.5 | 用真实 PostgreSQL 两连接和屏障验证提交边界，复核丢失回执、旧批晚到、范围隔离与超时 | [M04](#m04) [M05](#m05) [M06](#m06) [M07](#m07) [M16](#m16) |
| <a id="t04"></a>**T04** | 扩展 `YT/TestMySqlManagedStatisticsMetadata.java`（与 T01 同文件） | `testManagedProperties`、`testRowCountDescriptor`。`testSingleColumnDescriptor` 留给 1.5 | 对照裸 ANALYZE，验证未知目标、类型和指标声明。1.3 拒绝指定列，1.5 补验空清单、重复或未知列。回归 [TestAnalyzer.testAnalyze](../../core/trino-main/src/test/java/io/trino/sql/analyzer/TestAnalyzer.java#L3575) | [M08](#m08) [M10](#m10) [M16](#m16) |
| <a id="t05"></a>**T05** | 新增 `YT/TestMySqlManagedAnalyze.java` | `testPublishRowCount`、`testDeniedRead`、`testDeniedInsert`、`testRestrictedMaintainer`、`testRejectExplicitTransaction`、`testDisabledStoreAccess` | 真实 MySQL 与独立统计库。撤权、未知代理及显式事务均拒绝，旧版保留。空表为零，行数与 COUNT 一致，关闭时统计库零访问 | [M09](#m09) [M10](#m10) [M11](#m11) |
| <a id="t06"></a>**T06** | 新增 `GT/managedstats/TestManagedStatisticsPublication.java`，扩展 [TestQueryStateMachine.java](../../core/trino-main/src/test/java/io/trino/execution/TestQueryStateMachine.java#L333) | `testIncompletePayload`、`testSingleHandoff`、`testPublishAfterCommit`、`testCancelBeforePublish`、`testCancelDuringPublish`、`testDisconnectDuringPublish`、`testPublicationOutcome` | 用受控 future 验证清理前移交、原事务失败不发布、确认前不成功、重复回调不双写。按 [D11 验收矩阵](acceptance.md#d11-tests) 验证取消、断线及各类回执 | [M11](#m11) [M16](#m16) |
| <a id="t07"></a>**T07** | 新增 `GT/managedstats/TestManagedStatisticsQuery.java` | `testPinnedVersionAcrossProviders`、`testDeadlineAndLateResult`、`testBoundedConnectionWait`、`testCleanup` | 核对首次截止时刻、传给 M07 的余量和批读次数，注入队列饱和及迟到结果，覆盖同表多次估计、并发刷新、超时、读取异常和取消。新查询取新版本，结束后无残留上下文 | [M12](#m12) |
| <a id="t08"></a>**T08** | 扩展 [TestTableScanStatsRule.java](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java#L33) | `testPrecalculatedWins`、`testRecordConsumedColumn`、`testEqualityEstimateUsesManagedNdv` | 短路时 provider 不应被调用，未投影列不算采用。保留已有 [testZeroStatsForTableScan](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java#L100) | [M13](#m13) [M15](#m15) |
| <a id="t09"></a>**T09** | 新增 `GT/managedstats/TestManagedStatisticsMerger.java` | `testUnknownAndKnownZero`、`testPreserveNativeColumns`、`testInconsistentGroup` | 覆盖第 3.3 节全部分支。比较原对象与结果字段，确认无原地修改，合法零不被替换 | [M14](#m14) [M17](#m17) |
| <a id="t10"></a>**T10** | 新增 `YT/TestMySqlManagedStatisticsQuery.java` | `testNextTaskSelectUsesPublishedNdv`、`testNoCrossIdentityReuse`、`testReadFailureFallsBack`、`testPlanningReadBudget` | 独立连接和真实 TASK 查询。1.4 按[手册 3.5](acceptance.md#planning-reads)记录等待、回退与实际访问次数。对照各自的基线结果，串联发布版、实际消费、SHOW STATS、EXPLAIN。按[正向回放](acceptance.md#replay)另做冻结环境复跑 | [M12](#m12) [M15](#m15) [M18](#m18) |

### A.5　实际改动如何回填

- **从需求追代码**　从 1.1–1.5 的 M 编号逐行找 N、C、R 和 T。核对实际类名、方法签名、路径与测试结果。若合并或改名，在对应行登记最后的落点，保留原编号便于追溯。
- **从改动追需求**　实际 diff 中每个生产文件、测试、DDL、配置或 Maven 依赖都应回指至少一个 M 编号。R 类出现变更时说明具体原因并补测试。不得把复用清单视作改造清单。

实际提交号维护在[模块台账](progress.md#deps)，测试结果维护在[证据索引](acceptance.md#results)。涉及设计选择变化时保留[决策历史](decisions.md#history)。源码行号仅适用于文首基线，升级后按类名与方法签名核对。
