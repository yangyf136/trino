# 技术设计｜从对象识别到规划消费

[阶段 1 目录](README.md)　·　定义模块契约、状态和调用关系。按[模块表](implementation.md#modules)定位单项设计，文件位置查[源码附录](code-map.md)。

## 系统边界

图中实线表示数据与控制依赖，图内含未实现的路径。现有交付范围查[进度](progress.md)。专项入口为 [M19 执行资格](#m19)、[M20 整组判定](#storage)、[M21 并发协议](#state)和 [B+ 结果契约](#contract)。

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
  M21["M21 唯一控制器 P / F / O"] --> M20["M20 快照、登记、整组换代与复核"]
    M01 --> M21
    M19 --> M21
    DDL["原生 DDL 预检查"] --> M21
    M20 -->|本次完整 Change| X["实际端点复核与发送"]
    X --> Y["业务结果和原生后置"]
    Y --> Z["B+ 收尾、独立告警与提示"]
    Z --> M21
    S1["S1 封闭、排空与重建"] --> M21
    M21 -.->|当前资格| R
    M21 -.-> M11
    M21 -.-> M12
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

<a id="keys"></a>
## 共享数据字典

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

<a id="m01"></a>
## M01　统计对象与范围

```mermaid
flowchart LR
  A["TableHandle"] --> B["MySqlMetadata"]
  B --> C{"普通表且行集不变？"}
  C -->|是| D["远端身份与列绑定"]
  D --> E["Target"]
  C -->|否| F["拒绝采集或跳过读取"]
```

**输入与输出**　当前 catalog 和句柄交给 MySQL 的 `getManagedStatisticsTarget`，返回远端对象、逻辑名称、行集及可追溯的列绑定。其余 connector 默认返回空。核心只使用 SPI 描述，不依赖 JDBC 实现类。

**实现**　先区分 procedure、命名关系和查询关系，再核对 `isSynthetic()`、额外引用、授权代理。只放行实验登记的普通表和能逐列映射的直接投影。命名关系本身不能证明是普通表，维护前须核查源端对象类型，排除视图及未验证的分区表。用 `asPlainTable().getRemoteTableName()` 取实际分量，保留缺省 schema 语义。原表指纹与当前投影分开。

<a id="m02"></a>
## M02　管理员权限映射

```mermaid
flowchart LR
  A["身份与目标"] --> B["按管理员映射查找"]
  F["版本化清单"] --> B
  B --> C{"唯一、有效、固定身份一致？"}
  C -->|是| D["Scope 与数据代次"]
  C -->|否| E["拒用原因"]
```

**输入与输出**　可信集群配置、会话身份、catalog 和对象共同查找映射。每行至少含身份、租户、对象范围、行策略版本、列掩码版本、固定身份模式、数据源绑定版本、预期服务身份、共同可见范围标识、维护资格、映射版本、有效期和数据代次。

**实现**　管理员校验实际权限后签发范围标识。整体读取同一版本清单，拒绝重复键和缺字段。缺失、歧义、过期时业务查询回到原生，显式采集报错。不可由 SQL、客户端自报租户或相似用户名推断权限相同。

<a id="m03"></a>
## M03　复用资格与缓存键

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

**契约**　`resolve(access, session, catalog, binding, operation)` 返回授权范围或拒用原因。`Scope.object()` 定位物理对象，`keyFor(scope, version)` 复核对象、映射和有效期，编码来源、对象 UUID 及正代次。旧入口已移除。详见 [K V2 固定样例](evidence.md#key-vectors)。W、R 身份不同可以同键，二者可见范围必须一致。映射版本变化隔离旧记录。禁止用 `JdbcTableHandle.equals`、`toString()` 或原 SQL 作持久化身份。

**实现**　先判断资格，再查托管缓存。实验正例只放行无行过滤、无掩码、实际身份已核实且无代理的整表范围。即使清单误配为同一个范围标识，实际策略不符也要拒用。原生 JDBC 缓存只保留原始统计。查询内快照不能用于其他身份，实验中变更映射须先撤销旧代次并终止受影响的在途复用。

<a id="m19"></a>
## M19　固定源端身份与真实连接核验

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

**可信绑定**　D23 的 `ConnectorMetadata.getManagedStatisticsBinding(session, tableHandle)` 默认返回空，三处委托已同步。`ManagedStatisticsBinding(target, source, scanHandle)` 分离完整原表、已核实的 `Source(version, instanceId, account, roles)` 与受保护句柄。普通 target 不能进入授权接口。受保护句柄仅附带来源约束摘要，Worker 用本地配置和实际连接再核验。正式开关和工厂留给 M08。[实际类和方法](code-map.md#scope-files)

**执行连接**　沿 [DriverConnectionFactory.openConnection](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DriverConnectionFactory.java#L56) 至 [JdbcPageSource](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L114) 追踪实际连接。用于对象核实及受保护采集的连接在执行前核验 `CURRENT_USER()`、`CURRENT_ROLE()`、`@@proxy_user` 及 `@@server_uuid`，`USER()` 仅辅助比对。角色与数据可见性还需真实策略校验。实例 UUID 结合受控来源版本，不能单独作为对象证明。参见 [MySQL 身份函数](https://dev.mysql.com/doc/refman/8.0/en/information-functions.html)、[代理账户](https://dev.mysql.com/doc/refman/8.0/en/proxy-users.html)、[实例标识](https://dev.mysql.com/doc/refman/8.0/en/replication-options.html)。

**重试与拒绝**　[MySqlConfig](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlConfig.java#L25) 默认开启自动重连。托管路径关闭透明重连或在无法确保时拒绝准入，重建、复用和任务重试均复核实际连接。不能保持校验标识的优化须禁用该次下推或拒绝托管，禁止静默丢失约束。执行期发现身份不符不得继续访问错误身份的数据。第一验收点可用受控描述和真实连接验证，第二点要证明正式采集路径实际经过校验。

### 写入口与真实目标

**D39 资料归属**　管理员负责版本清单及变更通知，P1-01 提供核实结果与范围描述，P1-03 在生效前冻结并重建。单入口也要证明不存在可写旁路。不新增 Schema 授权。

**D40 实际执行约束**　优先复用正式扩展点。必要时按已确认的最小可选 SPI 传递不可变资格，包含来源版本、实例、激活和路由版本、逻辑名、最终物理端点、操作关联与重连限制。包装器完整转发，关闭范围及其他 Connector 原行为不变。实际 DBA 连接在名称映射后、发送前校验目标和实例，限制透明重连和可改变目标的 SQL 修改。无法证明一致则零发送。不得借用 M19 只读连接，不向插件暴露 P/F、PG 或统计权限。

**父范围**　Schema 从最终空检查前保护到执行终结。覆盖并发创建、CTAS 改名和移入，否则限制这些路径。将源端发送、返回、关闭、缓存及安全回调分别记入观察记录。

<a id="m04"></a>
<a id="publication"></a>
## M04　最小存储模型

```mermaid
flowchart LR
  A["K 与人工行数"] --> B["校验非负整数"]
  B --> C["Measurement"]
  S[("代次序列")] --> C
  O["M20 已绑定对象版本"] --> C
  C -->|事务发布| D[("当前版本表")]
  D --> E["回读 Snapshot 和发布时间"]
```

| 字段 | PostgreSQL 类型与约束 | 用途 |
| --- | --- | --- |
| `scope_key` | `bytea PRIMARY KEY`，实验范围的受控短键 | 存放完整 K 的规范编码，精确匹配 |
| `object_id`、`object_epoch` | 1.2 迭代新增关联，其中代次为正整数 | 与 K 的对象及代次严格一致。允许按受管对象定位过期统计，避免解码所有权限键 |
| `generation`、`batch_id` | `bigint NOT NULL`、`text NOT NULL` | 开始时以 `nextval` 预留正代次。批次 ID 由无前导零的十进制代次、冒号和随机 UUID 构成。UUID 使用 8-4-4-4-12 位十六进制分组，版本 4、变体 2，校验时忽略十六进制字母大小写。重放须保留原 ID |
| `collected_at`、`published_at` | `timestamptz NOT NULL` | 记录采集完成和发布时点，仅用代次排序 |
| `row_count` | `bigint NOT NULL CHECK (row_count >= 0)` | 保留原始整数，构造 Trino 估计时再转浮点 |
| `column_name`、`type_signature`、`ndv`、`method` | `text, text, bigint, text`，四项全空或全有，NDV 非负 | 1.5 追加。只采行数的新版清空整个列组，不拼接旧 NDV |

**时间与键**　1.2 的输入 `Measurement` 是 `Batch`、UTC 采集时刻和非负行数。采集时刻截到微秒，避免数据库时间精度引起重放误判。`Snapshot` 追加数据库生成的 `publishedAt`，该值表示写入时点，不用于排序。整张表的完整 K 来自 M03，必须先完成授权。装配与 Trino 请求生命周期归 1.3。

**实现**　复用根 POM 已管理的 PostgreSQL 驱动版本。业务 MySQL 连接与统计库连接分离，只有 coordinator 拿到统计库凭据。读写显式列名和参数绑定，凭据不得出现在日志或测试证据。

<a id="m05"></a>
## M05　原子发布与回滚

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

**异常**　发送提交后连接断开时按 M06 核对不确定结果，不能直接认定回滚成功。

<a id="m06"></a>
## M06　幂等与乱序保护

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

<a id="m07"></a>
## M07　已发布版本读取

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

<a id="m20"></a>
## M20　对象控制表、代次与恢复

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

**实现落点**　[对象管理接口](code-map.md#n17)通过 `store.objects()` 获取。`register` 按同一集群、实例、远端三分量登记全部逻辑别名，`resolve` 只读核验来源版本、别名、管理员数据代次及状态。控制行按物理唯一键去重，别名以 JSONB 数组保存并用 GIN 检索，独立权限键无需全表解码。控制编辑短事务以表级 `SHARE ROW EXCLUSIVE` 串行化范围选择与注册，受影响行按 UUID 排序锁定。在办操作未清时暂停同集群新注册，覆盖未登记的改名目标。不同对象的登记与换代也可能互相等待。普通读取不加行锁，发布只锁本次对象和当前统计行。

**状态协议**　仅在本地准入有效、PG 为 `ACTIVE` 且绑定一致时可授予版本。持锁递增 `objectEpoch` 与写入 `INVALIDATING`、操作标识在同一短事务提交。多对象按稳定顺序锁定源和目标。完成操作必须比较原操作标识及代次，迟到通知不得重新激活更新状态。确认未发生源端变化时也按新代次重新核实，不恢复旧代次。结果不明或重启后遗留的在办记录一律隔离，核实源端终态及无在途操作后才可恢复，不能按超时自动放行。

**本轮 M20**　[1.2 存储工作包](implementation.md#joint-store) 在已有 001/002 上迭代。只在读域可独立证明时，于控制锁取得后的新语句加载一致快照，严格解码别名、成员与版本。`pendingChanges` 仅辅助核对在办组。在线登记以对象描述和独立授权为输入。前置事务按完整预期旧组比对后换代，只有本次直接返回的完整 `Change` 可继续。注销也核验全组原绑定，不以缺条目表示注销。回执不明遵循[B+ 整组判定](#storage)。

<a id="storage"></a>
### B+ 的终态证据

```mermaid
flowchart TD
    A["核实统计终态所需证据"] --> B{"证据足够且允许写？"}
    B -->|否| H["保留保护，区分证据不足与冲突"]
    B -->|是| C["原组最终登记一次"]
    C -->|直接确认| D["检查本地令牌及来源版本"]
    C -->|明确未提交| I["确认未完成，进入受控处置"]
    C -->|提交回执未知| E{"有余量且允许复核？"}
    E -->|否| H
    E -->|是| F["独立连接，一次一致视图"]
    F --> G{"完整同绑定新代 ACTIVE 可证？"}
    G -->|是| D
    G -->|否| J{"已证实原写结束且仍为完整原在办组？"}
    J -->|是| I
    J -->|否| H
    D -->|匹配| K["确认当前终态，更新保护"]
    D -->|不匹配| H
```

| 拟议判定 | 最低充分证据 | M21 处理 |
| --- | --- | --- |
| `CONFIRMED_COMPLETED` | 原调用直接确认完整终态，包括核实的注销。或独立观察确认整组同绑定、目标新代、`ACTIVE`、操作 ID 全空、全套别名及来源相符且无遗漏 | 复查令牌和覆盖后按当前版本完成。复核只证明当前终态符合预期 |
| `CONFIRMED_NOT_COMPLETED` | 明确未写或回滚已确认。也可在原控制写已证明终结后，核实完整原新代组仍带同一操作 ID 且未完成 | 保持保护，登记待办，进入受控隔离。禁止使用旧代 |
| `UNCONFIRMED` | 无余量、断连、读失败、缺证据、原事务仍可能提交，或注销后只有空在办清单与残留状态 | 保留保护并告警，不能声称已回滚或已持久隔离 |
| `CONFLICT` | 代次、操作 ID、来源、别名、整组或激活版本出现明确矛盾，或状态损坏 | 禁止覆盖、升级告警、扩大隔离。若保护已破坏按安全故障处理 |

**独立读约束**　关闭或丢弃原失败连接，从权威写库取得新连接，以单条集合查询的一致视图读取预期 ID **以及** 仍带原操作 ID 的所有行，核对多出和缺少的成员。检查集群、实例、来源版本、物理名、完整别名、数据代次、对象代次和状态。避免逐对象往返、延迟副本、缓存和跨快照拼接。发现截断、坏行、重复或无法核验，整组停止。不能在一次读内证明完整性就不能确认成功。

**最容易误判的窗口**　旧 PG 事务正在提交，另一个连接可能仍看到完整 `INVALIDATING`。这只说明该读视图的状态，不能证明旧事务已回滚。没有终结证据时返回 `UNCONFIRMED`。注销、再次换代、混合终态或原空目标缺证据时不做在线成功推断。原回执丢失后不得再次执行 `completeChange`、自动 `quarantine` 抢写或重发业务动作。

**直接写与恢复的共同前提**　P1-02-D01、P1-02-D02 在失效事务内比对预期原组。P1-02-F01、P1-02-F02 固定原始绑定及每个 ID 的明确去向，注销也要先核对原别名和数据代次。P1-02-G01、P1-02-G02 在同一锁序中验证原操作、完整成员及版本，拒绝缺项、混入其他状态和旧回调。不得将缺失的映射条目解释为注销。提交后关闭异常保留已知提交证据，无法确定提交则按本节处理。

#### 预算分配

沿用 [D12](decisions.md#d12) 已批准的本地单次存储读 1 秒、写 5 秒。前置换代与最终登记是两次独立控制操作，业务耗时另计。B+ 自动复核属于最终登记这次写。连接获取、锁等待、执行、提交、核查及清理共用原截止时间。

- 用单调时钟计算，复核可用时长取读上限、原写剩余和调用方剩余中较小值，并留清理余量。若原写已耗 4.7 秒，复核与清理合计最多约 0.3 秒。预算不足直接未确认。
- 在线最多一次额外只读观察，无轮询、无第二次写。已确认回滚无需用只读次数证明同一事实。隔离写与恢复核查属于独立受控处置，不能延长客户端等待。
- 驱动超时、连接池等待、大组读取和关闭异常均需实测。原会话终结未知时不得复用。管理员显式核查另用读预算。D12 未规定整条 SQL 的生产延迟目标。

<a id="m22"></a>
## M22　对象失效与发布、批读及复核的并发保护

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
3. 若发布先提交，后续 DDL 使其不可再用。若失效先提交，旧任务不得插入或更新，即使当前行已清理。明确换代返回 `INVALIDATED`，无法核实的提交保持 `UNKNOWN`，禁止覆盖或补发。控制记录不存在时不得自动创建有效对象。缺行或活动控制行的绑定无法核实（含纯空白的集群、来源版本或远端表）时，预留抛出包含 `UNKNOWN` 的 SQL 异常且不发号，发布和复核返回 `UNKNOWN`，批读只过滤相关键。见 [P1-02-R02](evidence.md#store-delivery)。缺表或读库异常由调用方处理，复核失败仍归入 `UNKNOWN`。
4. 批读与新连接复核须在一致视图中联查有效对象和统计，区分不适用与零。提交回执丢失只按原测量复核，核验结果不推断过去是否曾生效。持锁、建连、写入和自动复核共用剩余预算。详见 [T20 时序](acceptance.md#ddl-races)。

<a id="m08"></a>
## M08　MySQL 表过程、参数与双层开关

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

**现有注册路径**　[JdbcModule.setup](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L63) 的 `procedureBinder` 和 [JdbcConnector.getProcedures](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcConnector.java#L136) 对应普通 `CALL`。[Connector.getTableProcedures](../../core/trino-spi/src/main/java/io/trino/spi/connector/Connector.java#L139) 默认返回空集合。M19 已提供 [MySqlMetadata.getManagedStatisticsBinding](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlMetadata.java#L71)，生产路径尚待装配。

**拟议装配**　[P1-03-J01](implementation.md#p1-03-j01)–[P1-03-J02](implementation.md#p1-03-j02) 在 JDBC 侧单独提供表过程集合，默认空，由 MySQL 按 catalog 开关注册。[P1-03-J03](implementation.md#p1-03-j03)–[P1-03-J06](implementation.md#p1-03-j06) 拟通过 `MySqlMetadataFactory` 复用 [DefaultJdbcMetadataFactory.create](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadataFactory.java#L46) 的事务缓存和监听器，接入 M19 与双层开关。其他 JDBC 保留原行为。第一验收点显式拒绝未完成的采集，不能发号、扫描或发布。

| Coordinator | catalog | 过程与托管效果 |
| --- | --- | --- |
| 关 | 关 | 不注册，原生统计，该范围不访问统计库 |
| 关 | 开 | catalog 可注册，Coordinator 拒绝执行，不访问统计库 |
| 开 | 关 | 不注册，原生统计，该 catalog 不访问统计库 |
| 开 | 开 | 仅表示可继续核验，须通过身份、权限、对象及事务检查 |

两处配置均为 `managed-statistics.enabled`，默认 `false`。总开关只在 Coordinator，Worker 使用本地 catalog 配置和可信执行约束，禁止持有统计库凭据。保留原生对象解析和访问控制错误顺序。能到达注册检查时，未注册返回 `PROCEDURE_NOT_FOUND`，已注册但总开关关闭返回 `NOT_SUPPORTED`。不得因后台探测、预取或 DDL 处理绕过关闭条件。

**参数**　D19 的[实验 SQL](acceptance.md#replay)只允许以下组合。1.3 为 `experimental_mode => 'ROW_COUNT'`，禁止带 `columns`。1.5 新增 `'ROW_COUNT_NDV'` 且要求 `columns => ARRAY['i_manager_id']` 或经 D1 复核的同等单列。校验显式传参及实际值，拒绝无参数、空值、空数组、重复或未知列、非法组合和 `WHERE`。不使用空数组表示行数。普通 `ANALYZE`、MySQL `ANALYZE TABLE` 及其他表过程不变。正式语义见[开放条件](../hbo-design/design-v1.md#mysql-public)。

**第二验收点约束**　表过程分析、EXPLAIN 仅生成计划及非法请求均不得产生登记、预留、扫描或发布。仅正式执行进入 [M09](#m09) 的采集路径。

<a id="m09"></a>
## M09　维护身份与执行准入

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

### 首次采集与已有对象刷新

1. 原生分析与双开关通过后，先取得候选表和可能的依赖范围，校验维护资格。已有活动对象走重新核验和 `resolve`，不重复登记。查不到授权映射不能借首次登记补权。
2. 首次登记前，在短锁内检查已获准但尚未发送及正在执行的冲突 DDL，登记观察 O。已有冲突时不开始可信解析。相同对象同时首次采集，首版建议只允许一个转换者，另一请求返回可识别的冲突，不共用用户权限或批次。
3. 在观察生效后重新核实当前来源、物理表、完整列、真实绑定、别名和授权。不得复用观察前的旧句柄或未验证的名称缓存。若新范围超出观察覆盖，放弃本轮，扩大候选范围后重新观察。持续变化时按预算停止。
4. 在同一临界区将有效观察转换为临时保护。退出锁后提交 M20 登记。记录未知时进入本地待核实，禁止扫描或另行发号。只有核实有效版本后才能构造 K V2 并预留批次。
5. M10 执行受保护的整表行数聚合。M11 先暂存，原 Trino 自动提交成功后才按原批次发布。正式登记成功、扫描失败时保留 `ACTIVE`，不得自动注销，也不得将无测量解释为零行。

**刷新已有对象**　先取得覆盖候选范围的观察或版本令牌，再以当前路由重查权限、完整列、实际句柄与有效对象版本。若解析途中换代、撤权、缓存与真实目标不符，丢弃旧结果并重新解析或拒绝。正式发号前原子核对令牌及冲突，禁止把旧列或旧测量套用新版本。扫描期间由 M22 防止迟到写入。

**双重准入**　生产路径的 `resolve`、`reserveBatch`、`publish`、`confirmBatch` 和 `readPublished` 经核心统一核准。先在短锁内登记操作资格，锁外执行 PG 事务或一致读，交付结果时核对令牌、激活及版本。M22 仍须在数据库内核验代次。本地未决即使库中 ACTIVE 也禁止新采集、发布和采用。恢复只读核查使用独立管理资格，不得据此授权发送。

<a id="m10"></a>
## M10　统计聚合计划与表过程结果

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
## M11　执行、暂存及事务后发布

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

| 统计库证据 | 本批次结论 | 维护语句处理 |
| --- | --- | --- |
| `PUBLISHED` 或 `DUPLICATE` | 已确认发布或原样重放 | 仅在未取消、未失败且满足原生完成条件时允许成功 |
| 明确未提交或同代冲突 | 本次发布失败 | 报告失败，保留已有完整版本 |
| `UNKNOWN` | 当前无法证明已发布或未发布 | 不报成功。保留原测量，只读复核，不重新发号或盲重试 |
| `SUPERSEDED` | 更新代次已生效，旧批次是否曾生效无法推断 | 不报本批次已确认发布，不覆盖新版 |
| `INVALIDATED` | 已证实对象失效或换代，独立于同对象的采集排序 | 拒绝本次发布，不重新绑定，不推断历史提交结果 |

所有分支均遵循[取消和断线规则](acceptance.md#d11-tests)。复核只更新批次证据，已取消或失败的 Trino 终态不可逆。

<a id="m21"></a>
## M21　集群内 DDL 自动失效

```mermaid
flowchart TB
  A["原生预检查"] --> B{"启用且范围可证"}
  B -->|关闭| C["原生执行，零统计库访问"]
  B -->|未知| E["封闭，零业务发送"]
  B -->|普通| O["撤销冲突观察，记录全部端点 F"] --> C
  B -->|受管| D["占用 F，事务核对整组并失效"]
  D -->|未确认| E
  D -->|本次完整 Change| V["真实连接及最终目标复核"]
  V -->|不符| E
  V -->|一致| F["业务发送和原生后置"]
  F -->|失败或未知| I["保留原生结果与保护"]
  F -->|均成功| G["证据齐全才收尾一次，回执未知按预算复核"]
  G -->|整组确认| H["更新 P 后释放对应 F"]
  G -->|仅统计未决且保护仍有效| J["原子保留占用，告警并尝试警告"]
  G -->|保护破坏| E
  I --> T["查询终态由原生状态机裁定"]
  H --> T
  J --> T
```

**M21 接入边界**　拟在 [MetadataManager 的表操作](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L1128)、[schema 操作](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L913) 和 catalog 管理路径核对原生权限、能力、来源、目标与别名。已知不支持、无变更或未授权时保留原生行为。双开且属于受管范围时，只有本次 `beginChange` 直接返回的 `Change` 才允许发送 DDL。失效回执丢失时禁止发送。调用源端前结束控制事务并释放连接。

<a id="state"></a>
### C3-S 分类与保护集合

| 分类 | 如何确定 | DDL 行为 |
| --- | --- | --- |
| 关闭或明确不相交 | 任一开关关闭，或已从可信来源、写路径和别名证明操作不会影响托管范围 | 关闭范围按 D15 零统计库访问，保留原生行为。启用前必须先排除关闭入口能写同一受管对象的旁路 |
| 允许托管、未受保护 | 范围已经初始化，所有依赖确定，索引和在途记录共同证明无冲突 | 原子登记在途后普通执行。首次观察可被撤销 |
| 正在正式登记或恢复 | 已安装临时保护，尚无可靠终态 | 不发冲突 DDL，不签发新统计资格。可有界等待后重新判定，首版建议立即返回明确冲突 |
| 正式受管 | 存在有效对象身份。即使没有当前可用统计，也可能是 `ACTIVE` | 先执行 D20、D21。仅本次新返回的完整 `Change` 可以授权发送 |
| 无法证明或异常隔离 | 索引未就绪、来源漂移、别名缺失、范围不全、未知操作或状态损坏 | 阻止受影响的相关变更、首次登记及受疑统计采用。可证明独立的范围继续工作 |

**范围不授予权限。** 普通 DDL 先完成原生权限、能力、重定向和无操作判断。统计维护仍需 D22 表过程权限、完整原始列 SELECT、Trino 目标表 INSERT 和管理员维护资格。缺映射、过期、代理、过滤、掩码或来源不符时拒绝维护。不得以 DBA 看不到统计或没有维护权限为由将其 DDL 判为普通路径。

**D39 完整性证明**　管理员在冻结窗口签发带版本的来源、可写入口、路由、名称映射及别名清单。配置、重定向、代理入口或可写权限变化前先封闭相交范围，排空后重新签发。M01/M19 用运行时实际来源交叉核实，M20 在独立授权边界内加载完整一致快照，M21 核对激活实例及当前在途。缺任一项，不得用 P 未命中推断普通表。无须枚举并登记全部未采集表。

只按 `aliases @>` 或可疑的 `cluster_id` 过滤后解码，无法发现已被过滤掉的坏行。须先证明读取域与启用范围完整对应，再严格检查物理分量、JSON 每项类型与非空字段、目录 ID、重复冲突、版本、数据代次及在办组。缺行、截断、混合开关无法分离或备份连续性不可信时禁止发布部分索引。不得越过 D15 扫描关闭范围。

**影响范围算法**　从原生确认的操作类型和有效名开始，解析来源及实际可能改变的远端名称，补齐已核实的其他逻辑入口。表重命名取旧、新两端并集，即使新名此刻不存在。Schema 或 Catalog 变更要与子范围冲突，精确表只与同一物理对象、相关名称、父级操作及必要路由依赖冲突。共同属于一个 Schema 的两张独立表不应仅因共享父名互斥。不同实例的同名表不得因字符串相同而合并。

当表名解析依赖另一个候选名称不存在时，也要保护该候选。仅对实际具有这种解析规则的路径适用。无法确定最终远端名时，先扩大至能证明完整的上级范围，无法证明则拒绝。在正式发送点重新核对来源、有效名及路由版本，禁止执行超出已保护集合的新目标。

| 数据 | 最小内容 | 更新与回收 |
| --- | --- | --- |
| P，受保护对象索引 | 范围就绪标记、有效目录与来源版本、物理对象及逻辑反向索引、代次、临时保护或隔离原因 | 从 M20 一致快照构建，再由控制器独占变更。别名与父级可用派生索引，不能独立修改。禁止 LRU、TTL 或容量压力直接淘汰 |
| F，在途操作集合 | 不复用的本地操作 ID、实例标识、类型、完整范围、阶段、观察是否撤销、关联 M20 操作及预期对象集合 | 从发放资格前记录到确认终结。普通 DDL、观察、正式转换及受管变更共用。重复或迟到回调按具体操作核对，只清理自身。未知结果保持保护 |

P 和 F 是两类逻辑数据，允许有索引和范围元信息。它们不保存统计测量、连接凭据或长期 SQL 历史。F 不能简化成每表一个布尔值。若两次操作同时在途，第一次结束不能替第二次解除保护。

**持久状态沿用 002。** `ACTIVE` 表示可核实的对象身份，统计可能尚未发布。`INVALIDATING` 和 `QUARANTINED` 保留操作 ID 及新代次。`INVALID` 注销旧归属，仍保留物理名称控制行。观察、登记提交中以及未知首次登记是进程内控制阶段，不直接增加数据库状态。尤其不能为未知首次登记伪造 `Change` 去调用 `quarantine`。

```mermaid
stateDiagram-v2
    state "普通对象" as U
    state "首次观察" as O
    state "登记提交中" as A
    state "本地待核实" as H
    state "ACTIVE" as M
    state "INVALIDATING" as D
    state "QUARANTINED" as Q
    state "INVALID" as I
    [*] --> U
    U --> O: 授权且无冲突在途
    O --> U: DDL 撤销观察或取消
    O --> A: 原子复核并安装临时保护
    A --> M: 登记已确认
    A --> H: 提交结果不明
    A --> U: 明确未提交且可安全解除
    H --> M: 独立核实完整有效身份
    H --> U: 排空并确认无登记及未决写入
    M --> D: 前置持久失效
    D --> M: 完整同绑定以新代恢复
    D --> I: 已确认旧归属注销
    D --> Q: 变更不明且隔离提交成功
    Q --> M: 人工核实后按新代恢复
    Q --> I: 人工核实后注销
    I --> O: 新请求重新核实
```

### 竞争顺序

1. **完整覆盖。** 对已开放的范围，PG 中需要保护的所有对象、逻辑别名和关联依赖必须被 P 或等效的整范围隔离覆盖。P 可以暂时扩大。数据库未决操作的空目标另由 F 或父范围隔离覆盖。索引缺项只有在完整性已经证明时才有判定意义。
2. **普通 DDL 准入原子化。** 在同一把本地短锁下复核就绪与路由、检查 P 和 F、撤销冲突观察、记录全部端点和唯一在途 ID，最后才返回普通发送资格。任何一步不成立都不得漏放。
3. **观察转正式保护原子化。** 同一把锁下复核原观察仍在、未被撤销、实例及路由版本相同、正式依赖被覆盖且无冲突，随即装入 P 临时保护并更新 F。PostgreSQL 提交在锁外完成，提交未知仍保留保护。
4. **失效先于发送，撤销确认先于解除。** 受管 DDL 仅接受本次 `beginChange` 直接返回且覆盖完整的 `Change`。重启恢复的记录、迟到回执、超时、零命中均不授权发送。不得重放源端 SQL。新代次永不倒退。
5. **锁内无外部等待。** 第一版使用一把 JVM 短期互斥锁维护 P 和 F。锁内仅做有界内存操作。禁止 JDBC、远程授权、全库枚举、等待另一请求或统计扫描。MySQL 调用期间不得保留统计库连接、事务、控制锁或目录更新锁。跨锁流程采用不可变范围和版本复核。

按范围、受保护对象、别名和在途规模分别计量，活动索引成本预期随这些条目总数增加。若内存不足，优先拒绝新增观察或登记，无法可靠记录在途时不发对应 DDL。对未知操作超龄告警，禁止以超时释放。先测锁等待和范围查询成本，再考虑分片。

| 在同一控制器中先发生什么 | 后续请求的确定行为 |
| --- | --- |
| DDL 先拿资格，尚未发送或已发送 | F 已包含该 ID。冲突采集暂缓，结束后必须重新解析，不能沿用排空前的结果 |
| 观察生效后、转正式保护前到达 DDL | 撤销重叠观察，业务 DDL 优先。无冲突表的观察保留。旧观察不得重新激活 |
| 登记提交保护已安装 | 当前目标不走普通路径。提交完成后再按新状态判定。未确认时拒绝冲突操作 |
| 已登记并在扫描时到达 DDL | 正常前置失效推进代次，迟到批次由 M22 拒绝。MySQL 自身可能有元数据锁等待 |
| 普通 DDL 发送后失联 | F 保留未知状态，隔离其两端及相关前缀。不能因取消或连接关闭就宣告终结。崩溃后走 S1 |

**正确性依据**　DDL 准入和观察转换由同一锁排序。DDL 先获准时，观察要么发现旧在途，要么已经被撤销。转换先获准时，DDL 必然看到临时保护。若 DDL 早于观察且已经终结，观察后重新解析必须取得新对象。该推理依赖真实目标、范围和权限核实，不能覆盖未受控的外部入口。

<a id="ddl"></a>
### DDL 入口、能力与物理影响

| 序号及操作 | 本版语法 | 引擎入口、原生检查 | MySQL 或目录管理路径 | 旁路风险与首轮断言 |
| --- | --- | --- | --- | --- |
| 1　`DROP TABLE` | 有，含 `IF EXISTS` | [DropTableTask](../../core/trino-main/src/main/java/io/trino/execution/DropTableTask.java) 排除视图、缺失、重定向后对有效名 `checkCanDropTable` | `dropTable → BaseJdbcClient.dropTable`，可达 | 只清原逻辑名可能遗漏权限键和别名。T17 验注销及同名重建，未授权和无操作不换代 |
| 2　`ALTER TABLE … RENAME TO` | 有 | [RenameTableTask](../../core/trino-main/src/main/java/io/trino/execution/RenameTableTask.java) 核对来源、目标占用、catalog 和 `checkCanRenameTable`。C20 再查句柄 | [MySqlClient.renameTable](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1118) 调用 JDBC 改名，可达 | T18 同次保护双端，按重定向后的名称匹配。跨 catalog、目标已有表或视图走原生拒绝。真实成功用空目标，不能用人为冲突冒充成功 |
| 3　`ALTER TABLE … DROP COLUMN` | 有，含不存在时跳过 | [DropColumnTask](../../core/trino-main/src/main/java/io/trino/execution/DropColumnTask.java) 经 `checkCanDropColumn`，核实隐藏列、唯一可见列、顶层列 | `dropColumn → BaseJdbcClient.dropColumn`，可达 | 嵌套字段走 `dropField`，不能把它当顶层列成功。T18 整表换代，保留查无此列、隐藏列等原错 |
| 4　`ALTER TABLE … RENAME COLUMN` | 有 | [RenameColumnTask](../../core/trino-main/src/main/java/io/trino/execution/RenameColumnTask.java) 对顶层列 `checkCanRenameColumn`，检查缺失、隐藏、冲突 | [MySqlClient.renameColumn](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1069) 执行原生改名，可达 | T18 检查新旧列和全表。嵌套 `renameField` 为另一分支，不做按列迁移 |
| 5　`DROP SCHEMA … CASCADE` | 有，另含 `RESTRICT` | [DropSchemaTask](../../core/trino-main/src/main/java/io/trino/execution/DropSchemaTask.java) 核对存在性，非级联先尽力查空，通过后 `checkCanDropSchema` | [MySqlClient.dropSchema](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L441) 非级联再次查空，级联直接执行删除 | 按调用者可见表枚举会漏对象。T19 预先保护整个范围，非空拒绝、检查后变化和源端拒绝分别取证 |
| 6　`ALTER SCHEMA … RENAME TO` | 有 | [RenameSchemaTask](../../core/trino-main/src/main/java/io/trino/execution/RenameSchemaTask.java) 查源、目标及 `checkCanRenameSchema` | [MySqlClient.renameSchema](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1093) 明确 `NOT_SUPPORTED` | T19 保留原生错误和权限次序。无控制写、无源端变更。不模拟新建加删除 |
| 7　`DROP CATALOG` | 有，含 `IF EXISTS`、`CASCADE`、`RESTRICT` | [DropCatalogTask](../../core/trino-main/src/main/java/io/trino/execution/DropCatalogTask.java#L60) 拒绝 `CASCADE`、系统 catalog，执行 `checkCanDropCatalog`。下传的布尔值是 `statement.isExists()` | [动态](../../core/trino-main/src/main/java/io/trino/connector/CoordinatorDynamicCatalogManager.java#L308)可达，[静态](../../core/trino-main/src/main/java/io/trino/connector/StaticCatalogManager.java#L247)不支持。都不向 MySQL 发删表语句 | T19、T20 核对注册注销、同名并发和业务表仍存。`MetadataManager` 形参名 `cascade` 不代表级联 |
| 8　`ALTER CATALOG … RENAME TO` | 无该产生式 | 解析失败，无对应 Task 和授权回调 | 不可达 | T19 验解析错误、目录与控制库不变。人工改名、删除重建仍按切源流程保护 |
| 9　`ALTER CATALOG … SET PROPERTIES` | 无该产生式 | 解析失败，`ALTER TABLE … SET PROPERTIES` 不能代替 | 不可达 | T19、T27 验解析失败。改静态文件或动态重建同名 catalog 不能用旧记录重新启用 |

| 路径 | 处理与核对 |
| --- | --- |
| 其他结构变化 | [AddColumnTask](../../core/trino-main/src/main/java/io/trino/execution/AddColumnTask.java#L132) 校验 `checkCanAddColumns`、类型、位置、默认值与约束能力。[MySqlClient.addColumn](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1032) 支持位置，带注释时明确拒绝。可达加列整表换代。`setColumnType`、`dropNotNullConstraint` 在本版 MySQL 明确不支持，保留原错和零失效。其他字段、属性、注释分支单独验证没有变更本轮依赖的结构与身份，若有则先冻结 |
| 透传与外部路径 | [JdbcModule](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L91) 注册的 [ExecuteProcedure](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/procedure/ExecuteProcedure.java#L71) 可直达 JDBC。`CALL system.execute`、外部客户端和其他集群不经过本组 Task。实验以权限拒绝透传和未登记的可写别名，或先停用整组、冻结、人工核验换代。用隔离表证明旁路存在，不能据此宣称已自动覆盖 |
| 数据及对象替换 | 同名新建不能自动取得旧登记。批量装载、`TRUNCATE`、写入或绕开标准删除的对象替换按 D14 冻结和人工调整 `dataEpoch`。控制样本禁止并发业务改写，普通 DML 不扩大为本轮自动跟踪范围 |
| 目录和身份边界 | 不同逻辑名、大小写或远程映射可指到同一物理对象。用核实后的来源三分量及全部别名匹配，不能把缺省 schema 填成空字符串。已关闭的可写别名与开启的受管别名共享源时，先限制旁路或冻结整个物理对象，禁止只更新一个入口后开放 |

**名称竞争**　CREATE、CTAS 最终改名、替换、移入目标 Schema 等要进入相交名称及父范围的冲突判断，未能覆盖时限制入口。MySQL 非级联 DROP SCHEMA 从最终空检查前至发送终结保护整个前缀，禁止并发创建或移入。透传及 TRUNCATE 走受控入口或冻结换代。

**D41 目录删除**　每次激活分配新标识，包括同配置重建。更新锁内复核原激活，锁外处理 PG。分别记录内存摘除、持久配置移除、原生安全回调和旧句柄引用。文件删除仅记录异常时不能认定持久删除。结果不一致隔离，重启按 S1 核实，无法独立核实的存储实现限制受管启用。

### 隔离范围和释放条件

| 业务变化 | 正常登记目标 | 未决时的最小安全范围 |
| --- | --- | --- |
| 同绑定顶层列变化 | 整表推进代次，核实全套原别名后回到新代 `ACTIVE` | 整个物理表、全部入口、冲突父操作，不能只保护发生变化的列 |
| 删表或改名 | 注销旧归属。改名后新名称按新身份核实，不迁移旧统计 | 旧名、改名目标即使原本为空、别名及相关父范围的冲突操作 |
| Schema 级联 | 整组按核实结果处理 | 完整前缀及相关别名。不能只保护已枚举的几张表 |
| 动态 Catalog 删除 | 核实对应激活版本的移除，处理相关绑定 | 逻辑名、激活版本、相关物理入口与重建竞争。删除目录不会向 MySQL 发送删表 |
| 无法确认来源、覆盖或进程连续性 | 暂不认定终态 | 扩到能证明完整的父范围，必要时冻结受控集群。保留原生普通查询能力 |

保护期间，M21 拒绝相交的新 DDL、首次激活、维护和不安全发布。M22 拒绝旧代。即使 PG 实际已回到新代 `ACTIVE`，本地未决状态仍须挡住相关新操作和托管采用。普通读沿用原生路径，后续规划接入须显式检查隔离。不得把未决值解释成零。

`FINALIZATION_PENDING` 仅为拟议的本地处置标签。现有 [002 控制表](../../core/trino-main/src/main/resources/managedstats/002-object-lifecycle.sql#L20) 只持久保存 `ACTIVE`、`INVALIDATING`、`INVALID`、`QUARANTINED`。收到异常并不等于已写入 `QUARANTINED`。PG 恢复前，原换代和本地门禁持续生效。对外报告区分“本地保护中”“已确认入库隔离”“当前终态已核实”。

**容量约束**　进程内保护不能按 TTL、LRU 或 D24 的测量保存期淘汰。容量紧张时先扩大范围再合并占用，无法证明完整则关闭相应准入。现有 M20 仍可能因同集群一笔未结操作阻止无关对象首次登记，无关普通 DDL 则可按分类走原生路径。

<a id="contract"></a>
### B+ 业务与统计结果矩阵

产生统计警告前须同时确认原生授权和能力、本次完整失效许可、业务执行及原生同步后处理成功、仅剩统计收尾异常、保护和独立升级仍有效。保护失效按安全故障处置。

| 场景 | 业务动作 | SQL 结果与信息 | 保护、核查与后续处理 |
| --- | --- | --- | --- |
| 权限拒绝、能力不支持、确定无操作 | 零发送 | 原生拒绝或空成功，无 B+ 警告 | 不抢先换代，不泄露受管范围 |
| 双开条件不成立或 C3-S 证明无关 | 原生 | 原生结果 | 该语句零 PG 访问。关闭入口遵循别名治理，无关操作仍与首次登记互斥 |
| 前置失效未确认、空命中、整组不符 | 零发送 | 拒绝，说明本路径未发送 | D21。核查可能已提交的失效，补查不授予发送权 |
| 已获许可，确定未发出或业务明确未生效 | 零或一次失败尝试 | 原生失败或取消 | 核实后使用新代，旧值不恢复 |
| 业务已发出，执行结果未知 | 已尝试 | 保留原生异常、超时或取消，禁止盲重试 | 整组隔离。表名存在不能证明未执行 |
| 业务成功，原生安全回调等失败 | 已生效 | 原生失败，独立记录业务副作用 | 分别修复原生状态和统计，不重复业务动作 |
| 业务及原生处理成功，统计直接或复核确认 | 已生效 | 正常成功，无待核实警告 | 按终态更新 P/F，旧值仍失效 |
| 业务及原生处理成功，统计未完成或无法判定 | 已生效 | **原生成功并尝试附 B+ 警告** | 未决保护、独立告警、进入恢复。冲突升级，禁止覆盖 |
| 随后查询清理、原生提交失败或取消胜出 | 可能已生效 | **原生失败或取消优先** | 独立记录，既有有效登记不能凭 SQL 失败倒退 |
| 新请求命中仍受保护的同名、别名或父范围 | 新请求零发送 | 拒绝新请求，说明本次未发送 | 原操作不变，不能把上次成功套到新请求 |
| 终态响应丢失 | 客户端不知 | 调用方标记未知，先核实 | 不可通过再次提交查询结果 |
| `collect_statistics` 发布未确认 | 独立采集链路 | 不得报告采集成功 | D11、D24 按原批次复核，B+ 不介入 |

### 核心结果传递与终态竞争

**选定的核心接线**　让受影响的核心 `Metadata` 入口返回轻量不可变结果（拟议 `DdlStatisticsOutcome`，仅含无需提示或待核实及脱敏关联信息），由原生 Task 统一转换为警告。对应 `MetadataManager`、`TracingMetadata`、转发实现、测试替身及直接调用方同步核对。保留 `DataDefinitionTask.execute` 的 `ListenableFuture<Void>` 和外部协议，反馈不扩展 Connector SPI。未触发托管逻辑时返回无提示结果。直接调用方即使不展示提示，控制器也必须先落实保护和告警。

禁止全局按 QueryId 暂存、线程局部传递、把客户端对象传给 PG 或抛特殊异常越过后置处理。实际 DDL 资格按 D40 在发送点兑现，Connector 不参与生成用户警告。

```mermaid
sequenceDiagram
    participant M as MetadataManager
    participant T as DDL Task
    participant W as WarningCollector
    participant Q as QueryStateMachine
    participant C as 客户端
    M-->>T: 原生同步处理完成，统计待核实
    T->>W: add 专用警告
    Note over W,C: 容量为零或已满时可能无警告
    T->>Q: 正常返回 Task future
    Q->>Q: cleanupQuery 和适用的 asyncCommit
    alt 原生成功
        Q-->>C: 正常结果与可用警告
    else 清理失败、提交失败或取消
        Q-->>C: 原生失败或取消，保留已有事实
    end
```

[DataDefinitionExecution.start](../../core/trino-main/src/main/java/io/trino/execution/DataDefinitionExecution.java#L153) 将 Task 成功送入 [transitionToFinishing](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1257)。原生清理及适用的自动提交仍可失败。[失败处理](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1325) 还可能触发事务中止或标记失败。不可把收尾待核实转成 Task 失败，也不能由 M21 直接将查询标为成功。显式事务沿用本版支持边界，语句完成不能替代之后的事务提交证明。

**异常与线程边界**

1. 原生 Task 先处理授权、能力和无操作分支。执行者抛错时区分未发送、已尝试、明确生效。无法确认按未知隔离。原生回调失败保留原异常，统计处理故障单列为次级诊断。
2. 仅在业务已确认且原生同步处理完成后的统计收尾处接收已分类的结果。不得捕获整段 `MetadataManager` 异常再统一转成功。程序缺陷、中断、取消、JVM 错误、授权错误及保护不变量破坏均不得吞掉。
3. Task 完成前同步取得有预算的处置结果并尝试附加提示。不能等待人工核实、监控送达或无上限异步任务。取消后停止新动作，保护仍在途的请求。取消本身不证明 PG 或源端停止。
4. 查询终态监听只关联审计，不能在终态后补写已发出的响应。监听只保留最小标识，不保留 Session、连接、查询对象或原 SQL。未决保护独立于 QueryInfo 和连接寿命。

控制行证据按 [M20](#storage) 解释。恢复和对外反馈见[处置手册](operations.md)。

<a id="m12"></a>
## M12　查询内预取与固定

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

<a id="m13"></a>
## M13　关系适用性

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

<a id="m14"></a>
## M14　方案 1 行数选源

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

**实现**　合并时保留所有原生列及字段。原生行数已知只表示不填行数，1.5 仍需判断列缺项。补行数后按下方选源表检查已知列。严禁回写 `CachingJdbcClient` 中的原生对象。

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

<a id="m15"></a>
## M15　展示与规划取证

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

实际用于区分扫描消费与预取命中的[手算对照](acceptance.md#scan-example)由 T08 验证。

<a id="m16"></a>
## M16　单列 NDV 采集发布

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

<a id="m17"></a>
## M17　NDV 补缺与相容性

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

<a id="m18"></a>
## M18　跨查询端到端验收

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

**主例**　按[验证手册](acceptance.md#replay)回放。采集与查询用独立会话，事先建好原生对照，发布和业务语句之间禁止预热缓存、先跑诊断或重启 coordinator。命中和拒绝分别保存原始证据。

**失败定位**　无发布先查 M19–M22 的身份和代次，再查 M04–M11，版本正确却没取到查 M01–M03、M12，取到却未采用查 M13–M17。结果错误或隔离失效立即关闭读取并保留现场。耗时只作观察，阶段 1 不设提速通过线。
