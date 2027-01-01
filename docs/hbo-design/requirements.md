# Trino 历史优化与自适应查询规划需求

本项目在 Trino 中实现与 Presto History-Based Optimization（HBO）同类的能力。初始规划使用以往执行中观测到的局部计划统计，改善候选计划的成本估计；Adaptive Query Planning（AQP）在本次执行期间利用已经取得的证据，纠正仍来得及改变的决策。首期以一组查询的端到端净收益验收，同时衡量历史积累能否改善未见 SQL 的表现。

Managed Statistics（托管统计）为初始规划提供在目标表上预先采集的行数和列统计。即使业务 SQL、模板和局部计划都没有执行历史，规划器也能使用已发布且适用的统计。托管统计、历史节点输出和本次阶段反馈分别按各自的数据范围和时点使用。

本文保留原始 28 项需求编号。**已确认**表示项目负责人明确指定，**沿用开源**表示已有源码实现可供对齐，**采纳建议**表示本项目确定的补充要求。同一项可以有多个来源。核对基线为本地 Presto `master` 的 `169a354a10c1` 和 Trino `master` 的 `dbe38e991110`（`485-SNAPSHOT`）。这些提交用于追溯原生行为。2026-12-29 的 MySQL 托管统计专项调整按本地 `develop` 的 `0c5476a17b95` 复核，性能收益仍须实测。

## 项目目标与交付范围

| 原题 | 首期需求 | 来源 |
| --- | --- | --- |
| 1. 首次执行 | 分别覆盖三种情况：SQL 首次出现但模板有历史，整条模板首次出现但局部计划有历史，集群完全没有相关历史。三类分别报告结果。 | 已确认 |
| 2. 受益时点 | 完全冷启动时允许凭表统计选择初始计划，随后使用本次执行的实测信息。只要在同一次执行中改善后续阶段，即满足受益时点要求。 | 已确认 |
| 3. 干预与收益 | 证据薄弱、原计划已好或改动代价过高时可以保持原计划。按一组查询的净收益验收，同时披露未干预和退化的查询。 | 已确认 |
| 4. 优化目标 | 使用一组全局可配置权重，交互查询与批任务首期共用配置、分组看结果。权重同时参与初始候选选择和执行中是否采用已有 AQP 动作的判断。评分与资源约束见下文。 | 已确认用途；全局配置沿用开源；评分细则采纳建议 |
| 5. 工作负载 | 首期用 TPC-DS 数据和 SQL 验证基础能力，之后用真实工作负载试点。真实 SQL、典型耗时、并发和频率在试点前补齐。 | 已确认 |
| 6. 执行模式 | 首期支持 `retry_policy=TASK` 下的初始规划和 AQP。为二期扩展到 `QUERY`、`NONE` 保留空间，具体运行时行为在二期定义。 | 已确认 |
| 7. 语句类型 | 首期业务查询覆盖 `SELECT`。维护身份按 connector 单独发起托管采集，MySQL 使用 `ALTER TABLE … EXECUTE collect_statistics`。业务写入语句及其副作用、重试和重规划边界留待二期确定。 | 已确认 |
| 8. 数据源 | HBO/AQP 首期纳入 Hive、Iceberg、MySQL、MariaDB、PostgreSQL，包含真实跨 catalog 查询。首期托管统计覆盖其中的 Hive、Iceberg、MySQL、PostgreSQL。Hudi、DuckDB 在核对版本中向 Trino 返回空表统计，移出首期。已纳入的 connector 中个别表缺统计时，按局部计划判断。 | 已确认准入条件与托管统计范围；源码核定原生能力；验收矩阵采纳建议 |
| 9. 可改变的决策 | 执行前允许历史规模估计影响 Trino 已有成本决策，例如多表 Join 顺序、广播或分区分布。执行中限定为两项原生动作：交换分区 Join 的构建侧与探测侧、调整分区数。 | 已确认分别对齐两阶段的开源能力 |
| 10. 引擎边界 | 在 Trino 内独立采集、保存和使用 Trino 自己的历史。集成范围不含 Presto 通信、Presto 存量历史迁移或跨引擎共享。 | 已确认 |
| 11. 维护范围 | 长期维护 Trino fork，生产支持从 485 起向后续版本延续。升级时验证计划标识和历史语义的兼容性。 | 已确认 |

### 计划选择的度量口径（原题 4）

- **耗时、CPU、网络**可权衡。用端到端耗时验收速度，单列排队、规划、执行时间；CPU 使用总核秒。内部交换和外部数据源传输分别计量，只有候选间可靠且口径一致的网络数据才参与比较。未知值不能按零计算。候选的预测成本与执行后的实测成本分开记录。
- **单任务内存**作为候选计划的硬约束。可信估计显示峰值明显超过上限时排除该候选；风险无法判断时保留 Trino 原生选择。具体上限由实验标定。原生容错调度器的任务内存估计和 OOM 重试仍有各自用途。
- Trino 初始成本比较器已有 CPU、内存、网络相对成本权重。项目需另行满足耗时权衡、可靠网络计量和运行中决策要求。原生权重值或 AQP 的每任务输入大小门槛不能直接作为新增业务权重或内存硬上限。该版本的 FTE 输出字节按未压缩序列化大小计量，基础 JDBC 页源即使读到数据也可报告零字节。[成本比较器](../../core/trino-main/src/main/java/io/trino/cost/CostComparator.java) · [FTE 输出计量](../../core/trino-main/src/main/java/io/trino/execution/buffer/SpoolingExchangeOutputBuffer.java) · [JDBC 页源](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java)

### 数据源准入与跨源验证（原题 8）

五种数据源均有表统计读取路径，具体表、列或分区能提供哪些统计仍取决于元数据和采集情况。Hive 需关注分区统计的新鲜度及抽样，Iceberg 需关注快照和列统计，三个 JDBC 数据源需分别核实目标表的行数和过滤列统计。源码不能确定生产表的实际统计质量。[Hive](../../plugin/trino-hive/src/main/java/io/trino/plugin/hive/statistics/AbstractHiveStatisticsProvider.java) · [Iceberg](../../plugin/trino-iceberg/src/main/java/io/trino/plugin/iceberg/TableStatisticsReader.java) · [MySQL](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java) · [MariaDB](../../plugin/trino-mariadb/src/main/java/io/trino/plugin/mariadb/MariaDbClient.java) · [PostgreSQL](../../plugin/trino-postgresql/src/main/java/io/trino/plugin/postgresql/PostgreSqlClient.java)

Hudi 在此版本沿用 SPI 的空表统计实现，DuckDB 沿用基础 JDBC 的空实现。首期按 **connector 能否对 Trino 提供表统计**划定范围。已纳入的 connector 中遇到统计不全的表时，其他局部计划和可用的原生 AQP 仍可生效。[Hudi](../../plugin/trino-hudi/src/main/java/io/trino/plugin/hudi/HudiMetadata.java) · [SPI 默认实现](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java) · [DuckDB](../../plugin/trino-duckdb/src/main/java/io/trino/plugin/duckdb/DuckDbClient.java) · [基础 JDBC 实现](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/BaseJdbcClient.java)

五种数据源的 **10 种异构两两组合**都要把 TPC-DS 表实际放在对应 catalog，执行跨源 `TASK + SELECT` 并核对结果。深入的收益对照分别选取湖仓与湖仓、湖仓与 JDBC、JDBC 与 JDBC 的代表组合。内置 TPC-DS connector 可用于可重复的规则实验，跨源验收使用实际 connector 的统计、读取和交换路径。

<a id="managed-statistics"></a>

## Managed Statistics 首期需求（已确认）

在 Trino fork 内实现按表、按列显式采集、持久化、刷新和读取托管统计。按目标 connector 对齐 Starburst Enterprise（SEP）有公开证据的 SQL、能力和行为边界。优先复用 Trino SPI、扫描、聚合和执行机制。记录产品版本、适用范围及差异理由，不推断未公开实现。MySQL 与 PostgreSQL 有 [SEP 功能矩阵](https://docs.starburst.io/latest/connector/starburst-connectors.html)依据，Hive、Iceberg 属于本项目扩展。阶段 1 的 [D13–D26](../aqp-desgin/decisions.md#sep-decisions) 已确认，具体证据与未决产品行为见[证据目录](../aqp-desgin/research.md#sep-evidence)。

### MySQL 对外契约与实验边界

[SEP 2026.6.x MySQL 文档](https://docs.starburst.io/latest/connector/mysql.html)定义两个正式用法。省略 `columns` 采集表及全部列，传入列名数组时采集表及指定列。正式能力须覆盖行数、NDV、空值比例、适用类型的范围和文本数据量，并验证多列刷新一致性。[公开指标](https://docs.starburst.io/latest/optimizer/managed-statistics.html)限定能力目标，算法、存储和冲突策略另行取证。

```sql
-- 正式能力目标，阶段 1 尚不开放
ALTER TABLE mysql.phase0.item EXECUTE collect_statistics;
ALTER TABLE mysql.phase0.item EXECUTE collect_statistics(columns => ARRAY['i_manager_id']);
```

阶段 1 仅在隔离实验中给同一过程增加临时参数 `experimental_mode`。1.3 仅接受 `'ROW_COUNT'` 且不带列，1.5 增加 `'ROW_COUNT_NDV'` 并要求指定一个已核实的整数列。未实现的调用、空数组、重复列、未知列及过滤请求在采集前拒绝。完成 2.1–2.3、全列与部分刷新验收后，按[正式开放条件](design-v1.md#mysql-public)移除临时参数。保留 Trino 普通 `ANALYZE`、MySQL 服务端 `ANALYZE TABLE` 和其他 JDBC connector 原有行为，不新增托管 `ANALYZE` 入口。

### 采集与适用范围

首期在隔离的 TPC-DS 环境验证四类数据源的采集、发布和规划读取。业务查询仍以 `retry_policy=TASK` 执行 `SELECT`。生产是否启用，在隔离实验和生产试点条件具备后评估。MariaDB 继续使用自身原生统计，参与 HBO/AQP 和跨 catalog 验收；与其 Join 的另一侧可以使用托管统计。

| 数据源 | 原生基线与托管统计验收要点 |
| --- | --- |
| Hive | 保留已有 `ANALYZE` 对表、分区及指定列的采集能力。原生维护与托管采集应可分别验证；核对整表、指定分区和分区裁剪后的统计范围，防止把整表行数当作部分分区的行数。[Hive 原生采集](../../plugin/trino-hive/src/main/java/io/trino/plugin/hive/HiveMetadata.java) |
| Iceberg | 保留已有扩展统计采集。托管统计应能追溯至对应的数据快照与列；切换快照、查询历史快照时，须验证统计仍适用于实际读取的数据。[Iceberg 原生采集](../../plugin/trino-iceberg/src/main/java/io/trino/plugin/iceberg/IcebergMetadata.java) |
| MySQL | JDBC 路径先在 MySQL 验证。原生索引统计与直方图均缺失时，connector 可能只返回表行数。用该场景验证关键列补缺，再用原生统计维护充分的场景验证局部覆盖的增量。[MySQL 统计读取](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java) |
| PostgreSQL | 在 MySQL 之后验证同一套采集、发布和选源规则。原生基线使用 PostgreSQL 维护后能被 connector 读取的统计；对分区表区分父表估计和查询实际读取的数据范围。[PostgreSQL 统计读取](../../plugin/trino-postgresql/src/main/java/io/trino/plugin/postgresql/PostgreSqlClient.java) |

- **采集内容。** 支持表行数，以及指定列的空值比例、去重值数、适用类型的值域和文本列数据量。近似去重应标明为估计值。可只采 Join、过滤和聚合用到的关键列；业务查询只读取已发布结果，不同步扫描源表补统计。[Trino 统计聚合](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java)
- **启用范围**　Coordinator 和每个 MySQL catalog 分别配置 `managed-statistics.enabled`，均默认关闭。两处同时开启才进入托管核验。任一关闭时该范围走原生路径，托管库零连接、零语句。Worker 不持有统计库凭据。
- **权限与身份**　维护者须通过表过程授权、全列 `SELECT`、Trino 目标表 `INSERT` 和管理员维护资格检查。限定同集群、同租户、同对象和等价有效数据权限。阶段 1 只允许独立核实的固定 MySQL 服务账号，核实实际执行连接。代理、凭据透传或覆盖、身份未知或不符、行过滤和列掩码均拒绝托管。读者无需维护权限。将来开放代理须按用户隔离。
- **发布与确认**　只接受独立自动提交。采集完成先暂存，Trino 提交成功后再发布。只有确认本批次成功或同载荷幂等且语句未失败、未取消，才可报成功。未确认禁止盲重试。刷新失败仅允许继续使用仍适用的完整旧版。取消和断线不能证明数据库回滚。
- **对象变化**　对受管对象的集群内 DDL，在源端变更前持久化失效，失败则拒绝该 DDL。旧任务迟到、同名重建、重启或改换实例均不得恢复旧统计。结果不明保持隔离。外部变更、数据重载和绕过标准 DDL 的透传操作继续受管理员冻结和换代控制。关闭期间不访问统计库，重新启用须复核来源及代次。统计库故障时业务查询仍按[读取保护](#planning-reads)回退。
- **时效与使用边界。** 区分实际采集范围、采集时间、持久化结果、coordinator 缓存有效期和 HBO 历史 TTL；缓存重读不会重新采集源数据。过滤、`LIMIT` 或 Join 下推后，仅可采用对当前关系仍成立的统计，保留原生下推预估路径。表行数可为 HBO 的输入规模比较提供证据；文本列大小不能直接充当整表输入字节或实测网络流量。执行中仍依据本次阶段反馈判断 AQP 动作。[JDBC 表句柄](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java) · [Trino 扫描估计](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java)

<a id="ddl-protection"></a>

### 受管对象保护与业务 DDL 反馈（已确认）

以 Trino `485-SNAPSHOT`、`6236ac968ca4` 为联合评审基线。[D27–D43](../aqp-desgin/decisions.md#joint-decisions) 是本项目的交付约束。业务实验仍以 MySQL 单表为主，另用多入口、多表和两实例验证隔离。

| 使用场景 | 必须满足的行为 |
| --- | --- |
| 部署与启用 | 单集群、单活动 Coordinator。管理员维护带版本的物理来源、可写入口、路由和别名。启用前排除关闭入口、透传、替换和外部写入旁路。无法证明完整时停用相关托管能力，变更入口前冻结并重新核实。 |
| 首次采集与刷新 | 授权用户首次真实执行可在线登记对象，无须全量登记普通表。登记不授予权限。已有对象也要复核当前结构、权限、来源和版本。分析及仅生成计划不得产生登记、发号、扫描和发布。 |
| DBA 变更 | 沿用原生身份和权限，保护范围覆盖全部受影响对象，与 DBA 的统计资格独立。已知不支持、拒权及确定无操作不写控制库。双开且证明无关的普通 DDL 即使热运行断库也保持原生路径，零统计库连接申请及 SQL。 |
| 受管变更 | 未取得本次完整持久失效回执、真实执行连接或最终目标不符时零发送。改名覆盖空目标和别名，父级操作保护子范围。变更后不得复活旧值。已发送且结果未知时不得改报成功或自动重发。 |
| 业务成功、统计收尾异常 | 仅当业务与同步后置均成功且保护与独立告警有效，保留原生结果并尝试提示“统计待核实，请勿重试”。取消、清理和提交失败优先。客户端不读警告仍须能发现、隔离和处置。采集发布未确认不得降级成功。 |
| 异常与恢复 | 目录摘除和持久状态分别核实。重启先封闭相关准入、排除旧写者并证明排空。无法补证时保持冻结，允许人工整范围换代及重新登记。不得用等待时长或清空待办推定安全，不承诺完整还原历史。 |
| 正常查询与投产 | 不可信的统计回退原生。新查询和重新绑定不复用旧代。只开放已验证客户端和部署范围，生产前须演练失联、告警缺样、受控恢复和容量上限。 |

按[联合验收矩阵](../aqp-desgin/acceptance.md#joint-gates)逐项验证，未授权的部署和多活场景不在首版生产承诺内。

### 原生与托管统计的优先级

SEP 公开资料说明同一 catalog 内各表可以采用不同采集方式，未证实字段冲突优先级、整表切换或未指定列继承规则。阶段 1 按 D26 采用项目方案 1，对照保存原生值、托管值、最终值、策略版本与采用原因。1.4 准入前复核证据，若改变业务语义须经负责人确认。方案 4 仍为阶段 2 起的独立项目实验，不代表 SEP 产品规则。

“原生已知”以 connector 对当前数据范围返回的原始指标为准。合法的 `0` 是已知值，规划器为未知项推算出的数字仍属于估计。采用托管值前，须核对数据对象、范围、有效权限和指标口径；行数、去重值数与空值比例等关联指标还须彼此相容。无适用托管值时，保留原生已知项，其余交由 Trino 现有规则估计。

| 同一指标的状态 | 方案 4 · 阶段 2 起验证局部覆盖 | 方案 1 · 阶段 1 实验及后续对照 |
| --- | --- | --- |
| 原生未知、托管值适用 | 用托管值补齐 | 采用完全相同的补缺规则与数据 |
| 原生已知，与托管值冲突 | 默认使用原生值。仅在通过隔离验证的指定表及相关列统计组内，允许覆盖相应的原生已知值 | 始终使用原生已知值 |
| 托管不可读、已失效或适用范围不匹配 | 本次回退至原生路径 | 本次回退至原生路径 |

方案 4 授予的是**限定范围内的统计来源选择资格**。须在代表性查询组上重复配对测量，相对方案 1 取得可重复净收益且满足原定退化和资源约束，才能启用覆盖。资格可供相同适用范围内的首次 SQL 使用。新表或证据不足时只补缺；表重建、权限变化、数据分布超出已验证范围时，撤销或重新验证受影响的资格。采得的具体数值仍按各自的数据范围和时效刷新。抽样诊断应能还原采用了哪个来源、补了哪个缺项、为何允许覆盖或为何回退。

## 历史采集与复用

| 原题 | 首期需求 | 来源 |
| --- | --- | --- |
| 12. 模板与局部计划 | 整条模板用于业务分组和验收，统计复用依据规范化后的等价局部计划及其输入对象。不同 SQL 可以共享同一对象上相同的一段 Join 或聚合。不同表之间不直接移用绝对行数或字节数，也不自动合并跨 catalog 别名。 | 局部匹配沿用开源；验收分组采纳建议 |
| 13. 参数变化 | 默认采用 `IGNORE_SAFE_CONSTANTS`。可忽略安全的投影常量，普通过滤常量保留，分区条件按 connector 的规范化语义处理。一天与一年、普通客户与热点客户即使属于同一报表模板，也要分别检验历史是否适用。 | 沿用开源 |
| 14. 学习内容 | 首版积累节点输出行数、字节数等规模统计，改善估计并由此改善计划。不同动作的相对收益在隔离实验中比较，首期交付不依赖在线训练动作收益模型。 | 已确认采纳建议 |
| 15. 有效样本 | 查询结束时，从最终尝试中已完成的阶段采集。失败查询的完整阶段可以贡献样本；未完成、取消、提前终止的阶段不能把部分输出写作完整规模统计。沿用上游对零输出节点的排除，重试按逻辑工作去重。失败、OOM、重试代价可用于诊断。 | 沿用开源；诊断用途采纳建议 |
| 16. 样本数量与冲突 | 一条满足匹配及置信度条件的历史即可影响估计。按上游顺序取首个相似输入；新样本替换相似旧样本。默认输入匹配阈值为 `0.1`，每个键最多保留 10 条，输入统计列表为空时保留 1 条。 | 沿用开源 |
| 17. 历史失效 | 沿用输入规模匹配和失败阶段定向清理。表重建、有效权限改变或升级影响计划标识时，只隔离或复验受影响的记录。集群资源变化时重新判断资源约束。总量近似但分布突变须单列回归，规模阈值无法识别所有此类变化。 | 开源已有机制，按影响范围失效采纳建议 |
| 18. 可见时点 | 本次执行可即时使用自身反馈。其他查询在前一条查询结束且历史成功发布后可复用；并行查询之间不共享在途观测，首期无固定跨查询可见时限。 | 沿用开源；已确认暂无业务时限 |

匹配时同时检查规范化标识、各输入表的行数与字节数，并要求历史置信度至少达到原估计的置信等级。沿用 Presto 的未知值比较规则：同一输入指标两边均为 `NaN` 时通过该项比较，仅一边未知时该项不通过。局部条件不满足时保留该节点原估计。相同业务模板或相同表总量，本身不足以证明两个过滤结果具有相同规模。[规范化策略](../../../presto/presto-common/src/main/java/com/facebook/presto/common/plan/PlanCanonicalizationStrategy.java) · [匹配与更新](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoricalPlanStatisticsUtil.java) · [默认匹配配置](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoryBasedOptimizationConfig.java) · [置信度与回退](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoryBasedPlanStatisticsCalculator.java) · [样本采集和失效](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoryBasedPlanStatisticsTracker.java)

## 运行时纠错与干预代价

| 原题 | 首期需求 | 来源 |
| --- | --- | --- |
| 19. 决策信号 | 使用阶段就绪状态、阶段输出行数与各输出分区字节、Join 两侧大小、当前分区数和按输入量估计的每任务压力。区分已完成实测、已观测下界与进度外推；倾斜用于评估外推可靠性。并发、外部源负载用于解释实验波动。 | 原生信号沿用开源；已确认证据分级 |
| 20. 实测与历史冲突 | 可信实测下界已足以改变候选选择时，在下一个合法重规划时点立即纠正。只有外推时须考虑已完成分区的代表性、数据倾斜和误判代价；证据不足可放弃动作。 | 已确认 |
| 21. 等待与重做 | 在尚未启动的非叶子阶段首次就绪等原生触发条件下，使用自然到达的证据。沿用原生触发次数和边界，不为探测主动等待、重复执行或重做已完成工作。原生推测执行可能带来的撤销和重启计入实际成本。 | 沿用 Trino |
| 22. 开销预算 | 对短查询和未命中查询按原始耗时分档，衡量新增规划 P95、端到端 P95 和 coordinator CPU，区分未命中历史与命中后放弃干预。按[统计库读取要求](#planning-reads)限制总等待，基线测量后冻结绝对开销及相对增幅上限。 | 采纳建议；已确认暂无预设红线 |
| 23. 替代计划证据 | 在隔离的 TPC-DS 环境中，以相同数据、参数与资源比较允许的候选。生产自然出现的计划差异可供观察，首期不安排生产查询主动试错。 | 已确认采纳建议 |

例如，某个 Join 构建侧历史上输出 100 MB，本次已经输出 1 GB，此时可以确认原规模估计偏低。是否应当交换两侧，还取决于另一侧大小、规则门槛和资源约束。若 1 GB 仅是由少数已完成分区推算出的总量，则须先判断这些分区是否有代表性。Trino 的 `BY_PROGRESS` 也可能标记为 `isAccurate=true`，因此决策解释必须保留证据种类。[阶段触发条件与输出](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java) · [进度外推](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/ByTaskProgressOutputStatsEstimator.java) · [Join 翻转](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/AdaptiveReorderPartitionedJoin.java) · [分区调整](../../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/AdaptivePartitioning.java)

## 共享、故障与决策解释

| 原题 | 首期需求 | 来源 |
| --- | --- | --- |
| 24. 共享与留存 | 仅在同一集群、同一租户且有效数据权限相同的范围内共享匹配的规模统计。原始 SQL 和常量不进入共享历史。统计记录使用可配置的过期时间，每次成功写入刷新对应键的 TTL。抽样诊断记录限验收与排障使用，生产留存要求在试点前核实。 | TTL 沿用 Presto；共享边界与诊断留存采纳建议 |
| 25. 故障与停用 | 托管统计与历史读取共用时限，超时保留已验证的合格记录，其余逐项回退。统计库持续故障时快速跳过读取，恢复时限制探测并发。可用的原生 AQP 继续执行。历史采集和使用可以分别开关；管理员可按模板、动作或全局停用。持续退化先由人工确认。 | 超时处理和基础开关沿用开源；停用粒度、共享预算和故障保护已确认 |
| 26. 决策解释 | 验收与排障人员能对抽样查询还原初始计划、命中的局部历史及来源、本次观测及证据种类、候选采用或放弃的原因、计划变化及最终耗时和资源消耗。能区分无触发机会、证据不足而放弃、已执行动作但没有收益。 | 计划与来源信息沿用开源；抽样解释要求采纳建议 |

Presto Redis provider 的 `SETEX` 提供的是从最近一次写入起算的键过期行为。持续更新的键可以持续留存。Trino coordinator 的近期查询清理有独立的数量和时间条件。核对的源码中未找到适用于本项目持久化诊断记录的统一最长保留天数。[Presto TTL 配置](../../../presto/redis-hbo-provider/src/main/java/com/facebook/presto/statistic/RedisProviderConfig.java) · [Presto 历史读写与超时](../../../presto/redis-hbo-provider/src/main/java/com/facebook/presto/statistic/RedisPlanStatisticsProvider.java) · [Trino 近期查询清理](../../core/trino-main/src/main/java/io/trino/execution/QueryTracker.java) · [自适应计划记录](../../core/trino-main/src/main/java/io/trino/sql/planner/plan/AdaptivePlanNode.java) · [查询完成事件](../../core/trino-main/src/main/java/io/trino/event/QueryMonitor.java)

<a id="planning-reads"></a>

### 统计库读取对业务查询的保护要求（第 22、24–26 项补充，已确认）

| 业务场景 | 必须满足的要求 | 主要验证步骤 |
| --- | --- | --- |
| 短查询和无命中查询 | 同一查询从首次预取开始共用一个截止时刻。排队、获取连接、执行、取回与校验计入预算。表统计、覆盖资格、局部历史和后续批次均不得重置它 | 1.4、2.7、4.1 |
| 多表、重复引用和并发访问 | 先检查权限再按完整键去重批读。查询内复用命中与回退决定，成本枚举和运行时重规划不追加读库。连接和等待队列有上限，读写资源彼此隔离 | 1.4、3.5、4.1、5.4、6.3 |
| 慢响应、部分返回或连续故障 | 只使用按时完成校验的记录，拒收迟到结果。超时停止等待，取消请求并释放资源。连续故障触发临时熔断，受限探测通过后恢复。原生权限检查、用户取消和人工停用始终有效 | 1.4 验单次故障，4.1 验局部回退和熔断，7.1 验并发故障与恢复 |
| 收益与退化 | 按查询追溯统计来源、读库次数、实际等待和回退原因。区分未命中、未采用、预算耗尽及熔断跳过。分别报告短查询、复杂查询和高并发下的开销与结果正确性 | 0.1 建立对照，7.3 校准，7.4 留出复验 |

[总体设计第 5.1 节](design-v1.md#planning-reads)给出计时、降级及复验方式。维护采集与历史发布分别计量，业务查询无需等待发布完成。存储层单次操作的实验保护值不能代替查询级预算。

## 验收与试点

### 托管统计的独立收益与对照实验

在同一批 TPC-DS 数据和 SQL 上，分别比较以下条件。四类支持的数据源均须验证维护身份采集、发布后下一条业务查询可读取、刷新失败回退、权限隔离及各自的数据范围。用 `SHOW STATS`、`EXPLAIN` 和实际执行分别核对规划器可见的统计、计划选择和最终收益。[SHOW STATS 的规划估计路径](../../core/trino-main/src/main/java/io/trino/sql/rewrite/ShowStatsRewrite.java)

| 统计条件 | 比较目的 |
| --- | --- |
| 当前原生统计 → 充分维护的原生统计 | 确认哪些缺口通过已有维护手段即可解决 |
| 充分维护的原生统计 → 方案 1 | 衡量托管统计**只补未知项**带来的增量 |
| 方案 1 → 方案 4 | 使用相同原生基线、同一批托管结果与相同补缺项，唯一变量是是否允许已验证的局部覆盖，衡量**替换原生已知值**的增量 |

用校准查询做候选覆盖的配对实验，冻结覆盖范围后，用独立留出的未见 SQL 验证。每种统计条件下均按第 27 项比较 B/H/A/C，四组使用同一份表统计，使用历史的组读取相同的冻结历史。比较方案 1 与方案 4 时，保持 HBO、AQP、数据、资源和参数一致。分别报告统计覆盖与估计误差、计划变化、查询组端到端净收益，并计入源端采集和刷新成本、附加规划开销及 coordinator 资源。沿用结果正确性、单任务内存、失败率、P95 和短查询退化约束。仅估计更准而未观察到可重复净收益时，保留原生优先。

### 27. 分两步证明收益（已确认）

**第一步衡量各项能力的贡献。** 四组均使用 `TASK`，固定数据快照、SQL 参数、资源与并发条件，控制冷热缓存和运行顺序。使用历史的组读取相同的冻结历史。显式记录 AQP 总开关、两项动作开关和实际触发情况；该 Trino 快照中总开关与动作开关的默认值不同。[AQP 配置默认值测试](../../core/trino-main/src/test/java/io/trino/execution/TestQueryManagerConfig.java)

| 组别 | 执行前 | 执行中 | 回答的问题 |
| --- | --- | --- | --- |
| B 基线 | 原生规划 | 关闭 AQP | 相同执行条件下的基准表现 |
| H 仅历史 | 历史参与初始选择 | 关闭 AQP | H 相对 B，历史优化单独带来的收益 |
| A 仅原生 AQP | 与 B 相同 | 启用原生 AQP 及两项动作 | A 相对 B，原生 AQP 单独带来的收益 |
| C 组合 | 历史参与初始选择 | 启用两项动作，并按项目要求结合当前证据与权重决策 | C 相对 B 的总收益，以及 C 相对 H、A 各自的增量 |

C 含项目新增的运行时判断，故 C 相对 A 的增量同时包含历史和新增判断的影响。四组对照可以量化组合能力的价值；需要解释某次具体动作时，使用第 23 项的隔离候选对照。

**第二步验证组合能力的净收益。** 使用按时间隔离、未参与学习的 SQL，对比 C 与 B、C 与 A。将历史查询与匹配、额外规划、等待以及实际发生的撤销、重启计入端到端结果。按模板等权汇总，同时报告整批耗时和资源消耗；分别列出第 1 项的三类首次执行和已有充分历史的重复查询。

### 28. 证明系统能从历史积累中持续受益（采纳建议）

- **未见 SQL 的净收益。** 在固定留出集上衡量组合能力对耗时和资源的实际改善，同时报告失败率、尾部退化及显著退化查询比例。所有实验组须验证结果正确性。
- **随历史量增长的学习曲线。** 固定留出 SQL、数据和配置，只改变可用的更早历史量，重复配对测量。从同模板历史和局部计划历史两类分别观察改善与饱和点。完全冷启动组单独验证本次执行能否受益及其开销。测试结果不得回流到同一轮历史。
- **诊断指标。** 记录节点行数与字节数的估计误差、难例与隔离实验中最佳已测候选的差距，以及未命中和短查询开销。命中率、动作次数可帮助解释结果；是否通过验收取决于真实净收益与退化边界。

### 数值确定时点

| 时点 | 必须完成的事项 |
| --- | --- |
| TPC-DS 基线测量后、正式验收前 | 重复运行相同配置，测出环境自然波动。据此标定并冻结新增业务权重、单任务内存上限、规划读取总预算、连接与并发上限、排队容量、批量大小、熔断和恢复条件、短查询及未命中开销上限、最低有意义净收益与允许的尾部退化。首期没有预设业务红线。 |
| 生产试点前 | 收集代表性生产 SQL、耗时分布、频率和并发；核实试点表及近期分区的可见统计、更新时效和典型谓词下估计与实测的偏差；确认生产诊断留存要求。 |
| 二期开始时 | 细化 `QUERY`、`NONE` 及写入语句的覆盖范围、执行安全和验收边界。 |
