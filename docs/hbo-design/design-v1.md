# Trino Managed Statistics、HBO 与 AQP 首期总体技术方案

首期由 Trino coordinator 在两个时点选计划。初始规划先用 Managed Statistics（托管统计）和 connector 原生统计估计表扫描，再用 History-Based Optimization（HBO）纠正可匹配的局部计划估计。执行期间，Adaptive Query Planning（AQP）利用当前查询的阶段输出，在原生规则允许的范围内改善剩余工作。查询终结后，完整且可归属的执行观测成为下一次规划的历史。

本方案用于长期维护的 Trino fork，从 485 起支持。源码基线为本地 Trino `master` 的 `dbe38e991110`（`485-SNAPSHOT`）和 Presto `master` 的 `169a354a10c1`。文中链接标明可以复用的上游行为。独立统计库、Trino 的 HBO 接入和两阶段业务评分属于首期新增设计。需求及验收口径见 [requirements.md](requirements.md)。

## 1. 已定案的架构边界

| 决定 | 首期落地方式及原因 |
| --- | --- |
| 独立的 PostgreSQL 统计库 | 与作为业务数据源的 PostgreSQL 分开配置。coordinator 批量读取、事务发布，规划器和 TASK 调度器在本地决策。单库便于原子替换采集结果、冻结实验版本和复现覆盖规则，首期无需部署额外的决策服务。 |
| 管理员维护的测试权限映射 | 在 TPC-DS 隔离环境，将受控测试身份映射到集群、租户、有效数据权限范围及映射版本。发布、读取、缓存和历史匹配均使用此范围。真实生产策略的接入和核验属于试点前置工作。 |
| AQP 保守模式 | 保留原生重规划时机、规则开关、语义条件及性能门槛。原生规则给出合格候选后，项目评分可以接受或否决。未达原生门槛时不能主动触发。运行时动作限于交换分区 Join 两侧和调整分区数。 |

**交付范围。** 首期业务路径为 `retry_policy=TASK` 的 `SELECT`。HBO/AQP 覆盖 Hive、Iceberg、MySQL、MariaDB、PostgreSQL 及其跨 catalog 查询。托管采集覆盖 Hive、Iceberg、MySQL、PostgreSQL。MariaDB 使用原生表统计。维护身份可单独执行 `ANALYZE`。首期在隔离 TPC-DS 中验证，二期再扩展 `QUERY`、`NONE` 和写入语句。Presto 提供 HBO 行为参考，历史由 Trino 独立产生和使用。

## 2. 组件与查询生命周期

| 时点 | 执行者与输入 | 输出与使用方 |
| --- | --- | --- |
| 表统计维护 | 维护身份发起 `ANALYZE`。connector 确认实际表、列、分区或快照，Trino 执行统计聚合。 | coordinator 向统计库发布一份完整版本。下一条适用查询可读取它。 |
| 基础扫描估计 | connector 返回当前关系的原生统计和范围。coordinator 读取适用的托管记录、覆盖资格和权限映射。 | 按方案 4 生成有效表统计，交给 Trino 的扫描估计规则。 |
| 初始计划选择 | 规划器为可识别的过滤、投影、Join、聚合等局部生成标识，批量预取 HBO 历史。 | 合格历史修正局部估计，已有 Join 枚举与分布规则使用修正值及业务评分选择候选。 |
| TASK 阶段就绪 | 调度器收集本次查询已接受的分区输出。coordinator 区分完成值、实测下界和进度外推。 | 在原生时机比较保持当前计划与允许的 AQP 动作，只改仍可重规划的工作。 |
| 查询终结 | 关联实际执行的计划版本、成功任务尝试、阶段完成原因和算子观测。 | 合格局部样本异步发布到 HBO 历史。动作及其实际代价进入抽样诊断。 |

例如，首次执行的 SQL 将 Iceberg 事实表与经过过滤的 MySQL 维表连接。MySQL 列统计可在首个任务启动前改善过滤估计。另一条 SQL 对同一局部过滤已有实测时，HBO 可进一步纠正其输出行数。若本次执行已经产出的数据量足以推翻历史，AQP 在下一次合法时点重新判断剩余 Join。是否翻转还取决于另一侧大小和原生门槛。三种证据分别对应基础扫描、等价局部工作和本次运行。

## 3. PostgreSQL 记录与权限边界

独立统计库按用途保存四类记录。coordinator 在规划预算内批量预取本查询所需的数据，并固定所用版本。后续成本枚举读取查询内映射。TASK 重规划使用已固定的规划上下文和本次反馈。业务查询不为补齐数据同步扫描源表，也不在每次比较候选时往返统计库。

| 记录 | 关键内容 | 可见性与失效 |
| --- | --- | --- |
| 托管采集版本 | 对象身份、数据范围、列与类型、权限范围、采集时点、指标口径、统计值 | 成功后原子发布，刷新失败保留上一份仍适用的版本。重试幂等，较早批次晚完成时不能覆盖更新版本。缓存到期触发重读，源端变化需复核或重新采集。 |
| 方案 4 覆盖资格 | 指定表和相关列统计组、适用范围、验证结论与版本 | 与统计值分别发布。表重建、权限变化、数据分布超出验证范围时撤销或复验。 |
| HBO 历史条目 | 版本化局部计划摘要、输入规模、输出布局和实测规模、置信度、来源执行 | 查询结束且成功发布后供其他查询使用。相似样本替换旧样本，可配置的 TTL 从该键最近一次成功写入起算。[Presto 历史键的过期处理](../../../presto/redis-hbo-provider/src/main/java/com/facebook/presto/statistic/RedisPlanStatisticsProvider.java#L120) |
| 抽样决策记录 | 查询与计划版本、统计来源、候选、证据类别、选择原因、最终结果及资源消耗 | 限验收和排障使用。诊断留存期独立于 HBO 的 TTL 和托管统计缓存期限，在生产试点前核实。 |

共享检查同时覆盖**集群、租户和有效数据权限**。Trino 和数据源执行原有授权，管理员的实验映射只界定哪些统计可复用。映射应能表达不同测试身份看到的对象、行和列，包括行过滤、列掩码和源端身份代理。维护身份采集的范围必须与查询身份实际可见的范围匹配。映射缺失、版本不匹配或无法证明可见范围相同时，该查询沿用其权限下的原生路径。共享记录和缓存键遵循同一边界，原始 SQL 和过滤常量不进入共享历史。当前 JDBC 统计缓存按表句柄读取，托管结果在经过权限检查的层缓存。[JDBC 缓存键](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/CachingJdbcClient.java#L495)

## 4. Managed Statistics 的采集与选源

维护入口采用 Trino 原生 `ANALYZE`，增加显式的托管采集目标。普通原生维护保留 connector 已有行为，使充分维护的原生统计可以独立充当基线。维护身份满足 Trino 的读取及目标表 `INSERT` 权限检查。复用现有扫描、聚合和统计回调，采集表行数、指定列的空值比例、去重值数、适用类型的值域及文本数据量。近似去重保留估计口径。[ANALYZE 授权](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L964) · [采集计划](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L419) · [统计聚合](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L130) · [connector 采集接口](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L762)

| connector | 采集与读取时必须匹配的范围 |
| --- | --- |
| Hive | 保留已有表、分区和指定列的原生维护。区分整表、已采分区集合及查询裁剪后的分区。托管统计须与当前范围一致，或可从完整覆盖该范围的分区统计正确合并。例如可以累加互不重叠分区的行数，跨分区的去重值数需能识别重复值。[Hive 统计读取](../../plugin/trino-hive/src/main/java/io/trino/plugin/hive/HiveMetadata.java#L940) |
| Iceberg | 保留原生扩展统计，关联实际表身份、快照、列和谓词范围。当前查询和时间旅行查询分别匹配其读取的快照。[Iceberg 采集](../../plugin/trino-iceberg/src/main/java/io/trino/plugin/iceberg/IcebergMetadata.java#L3399) · [快照统计读取](../../plugin/trino-iceberg/src/main/java/io/trino/plugin/iceberg/TableStatisticsReader.java) |
| MySQL、PostgreSQL | JDBC 先在 MySQL 验证，再用 PostgreSQL 验证复用。区分基础表、分区父表与实际读取范围。过滤、`LIMIT`、Join 下推后保留原生预计算统计的读取顺序，仅在能证明统计适用于下推关系时使用托管值。[JDBC 关系语义](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L244) · [扫描估计入口](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L55) |

**读写接入点。** 当前 Trino 通过 `MetadataManager` 将采集描述、开始和完成三步交给 connector。Hive、Iceberg 的原生目标继续走各自回调。新增的托管目标使用 connector 确认的扫描范围和指标，把聚合结果发布到独立库。MySQL、PostgreSQL 现有 JDBC 原生读取能力不能完成这条采集链路，需补托管目标的采集描述和结果发布。读取端在原始 `TableStatistics` 到扫描估计之间统一选源，规划器和 `SHOW STATS` 使用同一口径。抽样记录保留字段来源，用于追溯规划器显示的估计。[采集生命周期](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L1167) · [JDBC 原生统计读取](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadata.java#L1517) · [规划器读取表统计](../../core/trino-main/src/main/java/io/trino/cost/CachingTableStatsProvider.java#L45) · [SHOW STATS 读取路径](../../core/trino-main/src/main/java/io/trino/sql/rewrite/ShowStatsRewrite.java#L151)

**方案 4 用于首期，方案 1 是对照组。** “原生已知”按当前范围的 connector 原始字段判定，合法的 `0` 为已知。两组都先检查对象、范围、权限和计量口径，再用同一份托管值补同一缺项。对已知冲突值，方案 1 始终保留原生值。方案 4 默认也保留原生值，仅允许经过验证的指定表及相关列统计组使用托管值。合并后检查行数、非空行数与去重值数是否相容。出现矛盾时，该指标组回到原生路径，未知项由 Trino 估计。

取得覆盖资格须在代表性校准查询上相对方案 1 重复配对测量，证明端到端净收益可重复，并满足退化和资源约束。冻结覆盖范围后，用独立留出集复验。首次 SQL 也可使用同一范围的资格。新表、失效资格和证据不足的情形沿用补缺规则。用 `SHOW STATS`、`EXPLAIN` 和实际执行分别验证统计可见、计划改变和查询收益。

## 5. HBO 与初始规划

**标识与预取。** 整条 SQL 模板用于分组验收，跨查询复用按局部计划判断。在 Join 顺序和分布选择之前，为支持的局部生成规范化摘要。摘要包含 connector 数据对象、规范化表达式、节点语义和输出布局。跨 catalog 别名和同结构异表各自匹配。沿用 `IGNORE_SAFE_CONSTANTS` 的语义，忽略安全投影常量，保留普通过滤常量的区别，分区条件按 connector 的规范化语义处理。持久化只存摘要，查询内另存摘要与计划版本、fragment 和执行节点的对应关系，供回写追溯。改写或算子融合后无法证明等价的局部跳过。在预算内批量登记和预取新出现的局部，超时使用已返回的合格结果。[Presto 常量处理](../../../presto/presto-common/src/main/java/com/facebook/presto/common/plan/PlanCanonicalizationStrategy.java#L46) · [等价计划标记与预取](../../../presto/presto-main-base/src/main/java/com/facebook/presto/sql/planner/optimizations/HistoricalStatisticsEquivalentPlanMarkingOptimizer.java#L113) · [Trino 估计器接入点](../../core/trino-main/src/main/java/io/trino/cost/StatsCalculatorModule.java#L41)

**估计合并。** 先计算 Trino 原生规则在有效扫描统计上的估计，再按局部标识、各输入的行数与字节数匹配历史。采用首个相似输入，默认匹配阈值为 `0.1`，每个键最多保留 10 条历史。输入统计列表为空时保留 1 条。相似新样本替换旧样本。一条合格历史即可参与，且置信等级至少达到被替代估计的等级。同项两侧均为 `NaN` 可通过该项比较，仅一侧未知则不通过。匹配失败只影响对应局部。[Presto 默认配置](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoryBasedOptimizationConfig.java#L22) · [匹配与更新](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoricalPlanStatisticsUtil.java#L69) · [置信度合并条件](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoryBasedPlanStatisticsCalculator.java#L195)

Trino 现有节点估计保存行数与各 symbol 的统计，并按请求的输出列计算大小。首期在估计链和缓存中补充来源、置信等级、实测字节所对应的布局和口径。相同布局和口径才可使用历史总字节，部分投影仍按可用列统计估计。历史行数不会生成未观测到的列去重数。托管文本列数据量、物理读字节、页输出大小和网络传输量分别记录。缺少可比的输入字节时保留未知。[Trino 节点估计](../../core/trino-main/src/main/java/io/trino/cost/PlanNodeStatsEstimate.java#L42) · [Presto 输入规模来源](../../../presto/presto-main-base/src/main/java/com/facebook/presto/sql/planner/CachingPlanCanonicalInfoProvider.java#L171)

<a id="planning-reads"></a>

### 5.1 统计库访问对查询规划的影响与保护机制

本节落实[需求 22、24–26](requirements.md#planning-reads)。设计目标是让一次查询能限制自己等待统计库的时间，统计库持续异常时也能保护其他查询。具体参数按第 8 节分步实测。

#### 5.1.1 查询规划开销

| 时点 | 可能增加的耗时 | 如何归因 |
| --- | --- | --- |
| 初始扫描估计前 | 核验范围、收集表键、读取托管统计及覆盖资格 | 记录本次规划等待、读库批数和最终采用的字段 |
| 初始 Join 枚举前 | 登记局部摘要、批读 HBO 历史、校验并匹配输入 | 分开记录登记、读库和本地匹配。即使没有命中也会付出开销 |
| 候选比较和 TASK 重规划 | 使用查询内已固定的记录和本次反馈 | 统计本地 CPU，核对新增统计库读取次数为零 |
| 维护和终态发布 | 维护语句采集与提交、历史异步回写及必要的提交复核 | 分别计量写入耗时和资源竞争。业务规划不等待这些写入 |

同步等待读库会增加规划时间（Planning Time），短查询尤其敏感。记录实际阻塞区间，重叠部分只计一次。端到端时间已包含规划时间，计算净收益时避免重复扣除。

#### 5.1.2 统一读取预算

coordinator 在授权通过、首次准备可用的统计键时，用单调时钟为本查询建立唯一的读取截止时刻。若上层有更早的截止时刻，取较早者。托管统计、覆盖资格和 HBO 共用该时刻，后登记的局部也沿用它。每次排队、借用或新建连接、执行、取回、解码和固定结果前，重新计算剩余时间。各次等待上限取单次操作上限与剩余时间中的较小值。驱动的连接或语句超时只能约束局部环节，调用方仍需按总截止时刻停止等待。

例如，表统计读完时若已耗尽预算，HBO 直接沿用原估计。若尚有余量，HBO 只能用余下的时间。并行批次也在同一时刻停止等待。两次预取之间的规划工作会消耗余量，读库阻塞时间仍单独测量。预算耗尽不终止正常规划。1.2 的单次存储读写保护值不作为查询默认值。

#### 5.1.3 数据库连接管理

coordinator 限制统计读取的在途请求数、连接数和排队长度。队列已满或剩余时间不足时直接回退。候选方案包括有界连接池复用和限制并发的按需建连，比较冷连接、稳态借用、并发饱和和故障后的资源回收。规划读与维护、历史写分别限制资源，防止慢写占满读侧容量。复用前清理事务、会话状态及超时设置，无法确认连接可用时丢弃。连接复用不共享用户的统计结果。

#### 5.1.4 批量预取与查询内缓存

按第 3 节的权限和对象范围分组，表统计按完整范围键去重，历史按权限范围与局部摘要去重。多表 Join 批量读取，自连接和多个估计器复用同一结果。并发请求同一键只登记一次，在途请求也参与去重。新局部只增量预取尚未登记的键。固定每键的合格版本或未采用原因，后续枚举只查本地映射。查询结束释放映射，下次查询重新判定可见版本。

#### 5.1.5 超时与降级

到期后停止派发和等待，取消在途操作，回收连接与并发名额。若驱动未及时退出，继续限制未释放的资源，记录实际释放时间，不让迟到结果改写快照。只使用截止前已完整返回且通过校验的记录，不拼接不同版本的字段。托管值不可用时回到原生表统计，覆盖资格缺失时按方案 1 补缺，历史不可用时保留基于有效表统计的节点估计。禁止同步补扫源表。原生授权错误和查询取消继续向上传递。

#### 5.1.6 故障熔断与恢复

按 coordinator 及目标统计库隔离读取故障。连续连接失败或统计库响应超时达到触发条件后熔断，后续请求跳过排队和借连接。正常未命中、权限不匹配、查询取消和本地预算在发请求前耗尽均不计为库故障。冷却后只放行有限的恢复探测，其他请求继续回退。探测失败重新熔断，成功达到恢复条件后再开放读取。探测也受预算与并发限制，禁止集中重试。该机制只处理暂时的可用性问题，第 7 节的人工停用优先，恢复探测不得重新开启已停用的能力。

#### 5.1.7 性能验证与验收

在相同数据、权限、资源、并发、预热和缓存条件下重复配对，保留每轮参数、样本量和原始数据。按原生耗时分档，分别覆盖短查询、多表 Join、自连接、冷启动和高并发。在原生字段已知且计划相同的样本上开关托管读取，测量引入预取的额外开销。固定表统计，按第 9 节用 H/B 衡量历史接入的增量，单列未命中、命中未采用和实际采用。

按查询记录去重前后键数、批次、排队、建连或借用、执行与取回、超时回退和资源释放。分别计算实验组和对照组的规划 P95、端到端 P95，再报告绝对差及相对增幅。另报 coordinator CPU、吞吐、失败率和连接峰值。分别注入慢响应、断连、资源饱和及恢复，核对结果一致、请求有界、熔断期间普通请求零读库、恢复后新查询可命中。先在校准集测量并冻结参数和退化边界，再用留出集判定，缺少实测依据的参数保持待定。

## 6. 两阶段评分与保守 AQP

全局可配置权重用于初始候选比较，也用于执行中选择保持计划或接受合格动作。初始规划在 `ReorderJoins` 和 `DetermineJoinDistributionType` 尚有候选可以比较时引入评分，保留原生选择以便回退，并限制额外枚举。已有 Trino 成本比较器按估计 CPU、内存和网络加权，新评分另行预测耗时、CPU 和可靠计量的网络消耗。预测与事后实测分别记录。[成本比较器](../../core/trino-main/src/main/java/io/trino/cost/CostComparator.java#L54) · [Join 候选枚举](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/ReorderJoins.java#L301) · [Join 分布选择](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/DetermineJoinDistributionType.java#L98)

1. **先检查单任务内存。** 根据构建侧、分区输入和可用的倾斜信息估计峰值范围。可信预测明显超限的候选不能通过项目评分。风险无法判断时沿用原生选择。若当前计划有内存风险而原生规则没有可行替代，记录该风险，由原生资源限制和重试机制处理。
2. **在同一基准上比较可改变的成本。** 用隔离实验校准的算子吞吐、并行度和交换代价预测关键路径耗时与 CPU 核秒。各候选按共同基准归一化，交互与批任务共用权重、分组验收。内部交换与外部源传输分别计量，只有候选间可靠且同口径的网络量才纳入。基础 JDBC 页源的 `getCompletedBytes()` 可返回零，实验中该值按缺测处理。初始规划比较全程，运行时只比较剩余工作，同时计入新增交换、撤销推测工作与重启成本。[JDBC 页源计量](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L263)
3. **执行中先过原生门槛。** `TASK` 调度器在尚未启动的非叶阶段首次就绪时考虑重规划。分区 Join 翻转要求原构建侧同时超过绝对大小门槛和相对探测侧的比例门槛。分区数调整要求可重规划的 hash 分区输入达到压力门槛，原生候选只会把分区数提高到配置目标值。总开关、动作开关和原生规则先决定是否产生候选，项目评分随后接受或否决。未达门槛时保持当前计划。沿用原生 fragment 复用和重分片机制，使用自然到达的证据。[TASK 调度入口](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L541) · [阶段就绪判定](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java#L1187) · [Join 翻转门槛](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/AdaptiveReorderPartitionedJoin.java#L210) · [分区调整门槛](../../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/AdaptivePartitioning.java#L125)

| 运行时证据 | 在合法重规划时点的处理 |
| --- | --- |
| 上游自然完成且输出完整 | 用同口径的本次规模修正历史或初始估计，重新评估下游。列分布无实测时保留原估计。 |
| 已接受的成功分区给出实测下界 | 只要下界足以推翻旧规模判断就纠正。动作本身仍需满足其余条件。例如一侧下界已超过历史总量，还需另一侧大小才能判断是否翻转。 |
| 仅有进度外推 | 保留完成比例、分区代表性、倾斜和误判代价。证据不足可放弃动作。 |

Trino 已在 `RemoteSourceStatsRule` 中把上游 fragment 的运行时规模带入下游估计。项目另存完成原因、已接受任务尝试的观测值和外推值。`BY_PROGRESS` 按进度外推，也会设置 `isAccurate=true`。保留 `AdaptivePlanner` 使用该标志复用 fragment 的语义，动作评分则按上表判断证据。输出缓冲区的分区字节快照采用压缩编码，需要严格下界时使用已接受尝试的精确累计值或可验证的保守界。未压缩序列化页大小衡量交换输出，网络费用另按可靠计量计算。[下游运行时估计](../../core/trino-main/src/main/java/io/trino/cost/RemoteSourceStatsRule.java#L95) · [进度外推](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/ByTaskProgressOutputStatsEstimator.java#L61) · [fragment 复用](../../core/trino-main/src/main/java/io/trino/sql/planner/AdaptivePlanner.java#L390) · [快照编码](../../core/trino-main/src/main/java/io/trino/execution/buffer/SpoolingOutputStats.java#L79) · [页字节计量](../../core/trino-main/src/main/java/io/trino/execution/buffer/SpoolingExchangeOutputBuffer.java#L205)

## 7. 终态回写、回退与诊断

TASK 调度期间保留每个逻辑分区最终被接受的成功 attempt，以及阶段自然完成或被提前结束的原因。Trino 在父阶段结束时可通过 `finishSubStages()` 和 `doFinish(true)` 将仍在运行的子阶段标为完成，单看 `StageState.FINISHED` 会误收部分输出。查询终结后，用实际计划版本关联完整阶段、已接受的尝试和算子统计。失败查询的自然完成阶段可以贡献。零输出、提前终止、被替换、动态过滤使输入不可比或输出无法归属的节点跳过。OOM、失败和重启代价进入诊断。相同的逻辑工作只累计一次。写入按查询、计划版本和局部工作幂等，并发更新按键合并。[Trino 分区尝试去重](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java#L2571) · [强制结束子阶段](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java#L2597) · [算子输出归并](../../core/trino-main/src/main/java/io/trino/sql/planner/planprinter/PlanNodeStatsSummarizer.java#L149) · [Presto 样本筛选](../../../presto/presto-main-base/src/main/java/com/facebook/presto/cost/HistoryBasedPlanStatisticsTracker.java#L139)

历史注册或读取超时，保留当前节点原估计及可用的托管统计。托管统计不可读或不适用，回到原生表统计。统计库异常时业务查询仍可走原生规划和可用的原生 AQP，历史回写失败不改变查询结果。管理员可分别开关历史采集与使用，按模板、动作或全局停用。持续退化先由人工确认。对象重建、权限变化、失败阶段或引擎升级影响历史时，仅清理或复验受影响的记录。总量近似但分布突变须单列验证。

对验收与排障样本，记录初始和最终计划、表统计版本与来源、HBO 命中及置信度、运行时证据种类、原生规则资格、评分及动作、最后的耗时与资源。应能区分无合法触发机会、证据不足放弃、合格动作被评分否决和执行后无净收益。

## 8. 分阶段开发顺序与逐项验证

**排期已确认。** 先建立原生对照，再用 MySQL 打通第一条托管统计链路。逐项验完 Hive、Iceberg、MySQL、PostgreSQL 的托管统计及方案 4 后，开始 HBO。HBO 先采集、后参与初始规划，单独验证收益后再接入业务评分。最后改造已有 AQP，先验证运行时证据，再分别启用两项动作。MariaDB 以原生统计参加跨 catalog 验收。

| 阶段 | 到阶段末能回答的问题 | 对照或产物 |
| --- | --- | --- |
| 0 · 原生基线 | 相同数据和配置下，原生计划、结果和耗时有多大波动？ | 可重放的 B、A 对照 |
| 1 · MySQL 最小闭环 | 一条 `ANALYZE` 发布的统计，下一条业务查询真的用到了吗？ | 一张真实表、一个缺统计的列、采用来源及结果 |
| 2 · 四源与方案 4 | 四个 connector 各自在哪个数据范围可以补缺？哪些已知值有证据支持覆盖？ | 各源的正反例、经验证的覆盖范围或保留原生的结论 |
| 3 · HBO 历史写入 | 一条历史能否追溯到正确的计划、任务尝试和完整输出？ | 可回读的历史样本，业务查询继续使用阶段 2 选定的表统计 |
| 4 · HBO 初始估计 | 历史修正本身对下一条查询的估计、计划和耗时有什么影响？ | 固定表统计、关闭 AQP 的 H/B 对照 |
| 5 · 初始候选评分 | 内存约束和业务权重分别改变了哪一个合法候选的选择？ | 同一冻结历史下，分别对照 Join 顺序与分布 |
| 6 · 保守 AQP | 本次执行的证据何时足以接受或否决一个原生动作？ | 分区 Join 翻转和分区数调整各自的接受、否决与无触发样本 |
| 7 · 组合验收 | 五源跨 catalog 的结果是否正确？未见 SQL 的净收益能否重复？ | 第 9 节的归因对照、留出集结果和学习曲线 |

以下每个编号是一次可单独实现和验证的工作，按编号顺序推进。**直接依赖**列只列该单元实际消费的前置成果。阶段边界是已选的交付顺序，例如 HBO 技术上也可消费原生表统计，项目仍先验完四源托管统计。MySQL 打通后先以 PostgreSQL 验证 JDBC 复用，再依次接 Hive、Iceberg，后二者可以各自验证。每次只打开本行新增的行为，用相同输入和上一版对照，记录结果、适用范围及相应的失败或回退案例。验证失败先定位到本行，恢复上一个通过的配置。局部模块用定向测试，两项能力交接时用真实 `TASK + SELECT` 验证，完整性能矩阵留在阶段 7。

### 阶段 0　建立可重复的原生对照

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 0.1 原生 B 基线 | 无 | 在隔离环境固定 TPC-DS 数据、参数、并发、缓存条件与运行顺序。对 MySQL 小查询和含 Join 的查询记录结果、初始计划、规划与端到端时间、CPU、单任务峰值内存和能可靠计量的网络指标。按原生耗时分档，重复运行得到自然波动。为短查询单列未接入统计库时的规划 P95 和 coordinator CPU。预先分开校准查询与按时间留出的未见 SQL。 |
| 0.2 原生 AQP 对照 A | 0.1 | 用受控查询一次只放开一项原生动作，再记录两项均打开时的 A 组。留下至少一个可触发的规则样例和一个无触发样例。重看实际计划和结果即可区别“开关已开”和“动作已执行”。 |

第一个可复用产物是原生对照的输入、开关、结果和计划。原生规则的正反例可从现有测试取样，跨 catalog 的性能数据随对应数据源接入后补齐。[原生 Join 规则测试](../../core/trino-main/src/test/java/io/trino/sql/planner/iterative/rule/TestAdaptiveReorderPartitionedJoin.java#L195) · [已有计划复用测试](../../core/trino-main/src/test/java/io/trino/sql/planner/TestAdaptivePlanner.java#L99)

<a id="phase-1"></a>

### 阶段 1　先在 MySQL 打通一张表

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 1.1 统计对象与测试权限范围 | 0.1 | 用同一张表的两个受控身份验证管理员映射。同租户且有效范围相同时能匹配。跨租户、行过滤或列掩码改变可见数据、源端代理范围不明、映射过期时，均拒用原记录。检查读取和缓存使用同一范围。 |
| 1.2 PostgreSQL 发布一份表行数<a id="step-1-2"></a> | 1.1 | 对独立统计库写入一份已知行数并回读版本。分别重试、注入发布失败、让旧采集晚完成。读者始终看到最新一份完整且适用的发布。此时只建托管统计所需记录。 |
| 1.3 MySQL 托管 `ANALYZE` 采表行数 | 1.2 | 在真实普通表上用维护身份采一次，发布值与同一数据上的 `COUNT(*)` 一致。撤去所需读取或 `INSERT` 权限后采集失败，已有版本仍可验证。 |
| 1.4 在扫描估计中接入方案 1 | 1.3 | 只对表行数验证读取、权限和来源。用受控缺项证明可补值，用原生已知值和合法的零证明保留原生。统计库超时或范围不符时，查询按原生路径完成。按[读取保护验收](../phase1/acceptance.md#planning-reads)验证查询级截止时间、连接管理、取消与回收，记录规划开销。 |
| 1.5 增加一个过滤列的去重值数 | 1.4 | 在原生确实缺该指标的 MySQL 列上显式采集。下一条独立查询经 `SHOW STATS`、`EXPLAIN` 和执行结果验证补缺、扫描估计和正确性。近似去重按其估计口径核对。 |

<a id="phase-1-gate"></a>

**阶段通过条件。** 维护身份能发布，业务身份在适用范围内能读到，不同权限的业务身份不能复用。MySQL 原生可能已提供表行数，因此行数用来证明采集发布，缺失的列指标用来证明托管统计进入业务规划。优化器保留原计划的样本也记录其来源和估计。[MySQL 原生缺统计测试](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlTableStatisticsMySql8Histograms.java#L88) · [Trino 扫描估计测试](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java)

<a id="phase-2"></a>

### 阶段 2　逐项补足指标、数据源和方案 4

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 2.1 空值比例 | 1.5 | 用全空、部分空和无空值列逐个核对，区分未知与测得的零。 |
| 2.2 适用类型的值域 | 1.5 | 对同一列核对最小值和最大值。空表或不适用类型保留未知。 |
| 2.3 文本列数据量 | 1.5 | 用长度已知、含空值的文本验证数据量口径。诊断可将它与整表输入字节、网络字节区别开。 |
| 2.4 业务 PostgreSQL 适配 | 2.1、2.2、2.3 | 复用已验证的 JDBC 采集和选源逻辑。先验普通表，再验分区父表与实际读取范围。对两种 JDBC 源回放过滤、`LIMIT` 和 Join 下推，范围无法匹配时保留原生预估。 |
| 2.5 Hive 适配 | 2.1、2.2、2.3 | 先验整表，再验指定分区和裁剪后的查询。对比原生维护与托管维护，验证部分分区不能使用整表行数，分区间重复值不会被重复累加为去重数。 |
| 2.6 Iceberg 适配 | 2.1、2.2、2.3 | 先验当前快照，再切换快照并回读历史快照。证明确实命中对应版本，快照、列或谓词范围不符时回退。 |
| 2.7 方案 4 按表和列统计组尝试覆盖 | 1.5 | 仅在隔离校准实验给指定范围试用候选覆盖，保留原始字段、来源和资格版本。固定 B 组规划与执行开关，用相同统计与方案 1 配对，只改变覆盖已知值的资格。故意制造关联指标矛盾，验证整组回退。覆盖资格与表统计共享读取预算，模拟资格读取超时，核对只补缺且不追加等待。 |
| 2.8 发布或撤销覆盖资格 | 2.7 | 仅对第 4 节要求的可重复净收益且满足退化、资源约束的范围发布资格。用一条新的适用 SQL 验命中，再验证表重建、权限变化及分布越界后的撤销。普通业务查询只能读取已发布的资格。 |

**进入 HBO 的条件。** 四类托管数据源分别通过采集、发布、业务读取、刷新失败、权限隔离和范围回退。保留“当前原生、充分维护的原生、方案 1、方案 4”四种可重放的统计条件，分别记录采集与刷新成本。若某范围的覆盖收益落在自然波动内，实验结论就是继续原生优先，方案 4 在该范围仍可补缺。阶段完成看选源是否正确和证据是否齐全，不要求四个源各自产生一条覆盖资格。[PostgreSQL 分区表用例](../../plugin/trino-postgresql/src/test/java/io/trino/plugin/postgresql/TestPostgreSqlTableStatistics.java#L178) · [Hive 缺分区统计用例](../../plugin/trino-hive/src/test/java/io/trino/plugin/hive/TestShowStats.java#L715) · [Iceberg 快照统计读取](../../plugin/trino-iceberg/src/main/java/io/trino/plugin/iceberg/TableStatisticsReader.java)

覆盖资格可以在阶段 2 独立验证。按业务权重核算配对查询的实测值，根据基线波动确定本轮判定边界。可用隔离测试记录验证具备资格时的读取分支，真实表资格以配对实测结果为准。阶段 5 才把同一业务目标用于执行前预测。若正式验收采用的权重或边界有变，受影响的资格在打开留出集前重新验证。

### 阶段 3　HBO 先采集，只写历史

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 3.1 过滤与投影的局部计划标识 | 1.1 | 用两条 SQL 验证安全投影常量变化时可共享，普通过滤常量、输入表、catalog 或有效权限变化时能区分。保存版本化摘要，检查共享记录中没有原始 SQL 或常量。 |
| 3.2 记录实际执行版本与任务尝试 | 0.2 | 在 TASK 调度侧关联计划版本、fragment、逻辑分区和被接受的成功尝试，记录自然完成与强制结束。分别用任务重试、原生 AQP 改写和提前结束的非空输出验证归属。 |
| 3.3 从终态生成一个合格局部样本 | 3.1、3.2 | 用可手工复核的小查询校验输出行数、布局及对应字节。失败查询中自然完成的阶段可贡献。提前终止、零输出、被替换、算子输出不可归属或动态过滤使输入不可比的局部均跳过。 |
| 3.4 相似输入的选择与替换 | 3.3 | 用固定样本验证首个相似输入、阈值 `0.1`、每键最多 10 条、空输入列表保留 1 条及第 5 节的 `NaN` 规则。读历史和更新历史复用同一套比较。 |
| 3.5 PostgreSQL 幂等回写历史 | 1.2、3.3、3.4 | 查询终结后发布样本。重复回调只计一次，保留容量内的非相似样本在并发写同一键时都可查到。验证写入刷新 TTL、到期失效、在途历史不可见，以及写库失败时业务查询结果正确。阻塞历史写入，验证规划读取仍有独立资源，业务查询不等待回写。 |

**阶段通过条件。** 同一 SQL 开关历史采集各跑一次，初始计划保持可比，开启时能从库中反查一条真实样本到对应的成功尝试。故意使子阶段提前结束，再检查历史中没有该局部的完整样本。此时即能定位采集错误，不必等规划器开始使用历史。[Presto 局部标识用例](../../../presto/presto-main-base/src/test/java/com/facebook/presto/sql/planner/TestCanonicalPlanHashes.java#L73) · [Presto 样本选择用例](../../../presto/presto-main-base/src/test/java/com/facebook/presto/cost/TestHistoricalPlanStatistics.java#L37) · [Trino 提前结束路径](../../core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java#L2597)

### 阶段 4　让历史只影响初始估计

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 4.1 批量预取与查询内缓存 | 1.4、3.5 | 与采集分设使用开关，先只记录命中和来源。自连接、多表 Join 和新局部按键去重，候选枚举零读库。用托管预取部分耗时和耗尽预算两组样本，分别证明 HBO 只能用余量或直接跳过。验证无历史、部分超时、过期和权限不匹配。仅保留合格命中，其余局部沿用原估计。 |
| 4.2 用合格历史修正局部行数 | 4.1 | 先在实际保留过滤或投影局部的计划上验证。由查询甲产生历史，查询乙复用。置信等级足够时只修正已观测行数，等级不足时保留原估计。比较前后计划、输出行数和查询结果。 |
| 4.3 增加相同输出布局的历史字节 | 4.2 | 对完整布局与裁掉一列的投影分别回放。只在布局、计量口径均匹配时采用历史总字节，列分布和网络消耗各自保持原有证据来源。 |
| 4.4 开放 Join 局部历史 | 4.3 | 用两条 SQL 共享同一等价 Join，运行原生 Join 成本比较。改变输入对象或使任一输入规模不匹配时，局部回退。 |
| 4.5 开放聚合局部历史 | 4.3 | 验证两条 SQL 复用等价聚合。改变分组键时拒绝旧样本，估计可以追溯到实际聚合输出。 |

在 4.1 为两类读取接入[故障熔断与恢复](#planning-reads)。用可控制的时钟和故障序列依次验证正常、熔断、有限探测、重新熔断和恢复。确认未命中不会触发熔断，人工停用时探测不能重启读取。阶段 7 复验真实并发下的行为。

**阶段通过条件。** 冻结表统计和历史，关闭 AQP 及新增评分，得到 H/B 单项对照。分别验证同模板新 SQL、整条模板新但局部有历史、完全冷启动和已积累历史的重复查询。记录成功纠正和放弃纠正的样本，按原始耗时分档检查短查询及未命中开销。定向失效、采集和使用分别停用时，其他局部仍可规划。[Presto 历史采集回归入口](../../../presto/presto-tests/src/test/java/com/facebook/presto/execution/TestHistoryBasedStatsTracking.java) · [Trino 节点估计](../../core/trino-main/src/main/java/io/trino/cost/PlanNodeStatsEstimate.java#L42)

### 阶段 5　单独验证两阶段共用的评分，再接入初始规划

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 5.1 单任务内存硬约束 | 0.1 | 用已知构建侧和分区大小的候选，分别验证可行、可信预测超限、风险未知三种结果。超限候选不能因低耗时得分被选中，风险未知时沿用原生选择。 |
| 5.2 耗时与 CPU 的可比评分 | 0.1 | 在校准集上记录预测关键路径耗时和 CPU 核秒，与事后实测对照。对同一对候选只改变全局权重，确认能解释选择及其变化。交互与批任务共用配置，分组看结果。 |
| 5.3 可比的网络成本 | 5.2 | 分别验证内部交换与源端传输。两候选均有可靠同口径计量时加入评分。仅一侧可测或基础 JDBC 页源在已读行时仍固定返回零，记录缺测，用剩余可比项判断。可靠计数器测得的零可以参与比较。 |
| 5.4 接入初始 Join 顺序选择 | 5.1、5.3 | 只在 `ReorderJoins` 比较已有合法候选。固定表统计与历史，对同一多表 Join 开关该处评分，复核候选、选择原因及结果。增加候选数量，核对成本比较期间统计库访问次数为零。 |
| 5.5 接入初始 Join 分布选择 | 5.1、5.3 | 只在 `DetermineJoinDistributionType` 对照可用的广播或分区候选。原生限制排除的广播方案仍不可选。关闭新增评分能重放原生比较结果。 |

**阶段通过条件。** 关闭 AQP，把同一份冻结历史分别用于 H 组和开启初始评分的诊断查询，每次只改变一处候选比较。验证 5.4 和 5.5 可分别解释，并保留 H 组原生成本比较结果，供正式归因使用。[Join 顺序回归入口](../../core/trino-main/src/test/java/io/trino/sql/planner/iterative/rule/TestReorderJoins.java) · [Join 分布回归入口](../../core/trino-main/src/test/java/io/trino/sql/planner/iterative/rule/TestDetermineJoinDistributionType.java)

### 阶段 6　最后改造已有 AQP，一次放开一个动作

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 6.1 本次执行的完成值与实测下界 | 0.2、3.2 | 复用任务尝试的归属，在本查询内累计已接受分区的输出。用已知行数、字节和一次重试，验证下界不超过最终完整值、重试不重复计数。需要严格字节下界时使用精确累计值或经验证的保守界。 |
| 6.2 单独标记进度外推 | 6.1 | 用相同进度、不同倾斜程度的样例对照。完成比例、代表性和误判代价可追溯，`BY_PROGRESS` 即使带 `isAccurate=true` 也可与完整实测区分。此步保持原生动作和 fragment 复用行为。 |
| 6.3 只记录合格候选的剩余成本 | 5.1、5.3、6.2 | 固定与 A 组相同的初始计划和表统计，在原生合法时点对保持计划与已有候选计算剩余成本，计入新增交换、撤销和重启。先只记录判断，重放相同运行时证据时，实际动作及 fragment 复用与原生 A 组一致。在执行中断开统计库，核对重规划没有新增读请求或等待。 |
| 6.4 接入分区 Join 两侧互换 | 6.3 | 在原生候选已产生时分别验证接受和否决。构建侧低于绝对门槛或两侧比例不够时，即使评分偏好翻转也维持当前计划。实测下界推翻历史时及时纠正估计，再核验另一侧及动作资格。 |
| 6.5 接入提高分区数 | 6.3 | 用可重规划的 hash 输入验证压力门槛上下两侧。只对原生提高到配置目标值的候选接受或否决。回归已复用 fragment、广播子树和局部交换的原有行为。 |

**阶段通过条件。** 分别只开 6.4、只开 6.5，再按原生次序开启两者。完全冷启动也能用本次反馈。无合法机会、证据不足、评分否决、已执行却无净收益四种结果可以分别解释。一次查询内的反馈来自调度器，既可在终态历史发布之前使用，也无需访问统计库或增加等待。[Join 低于门槛用例](../../core/trino-main/src/test/java/io/trino/sql/planner/iterative/rule/TestAdaptiveReorderPartitionedJoin.java#L204) · [分区调整回归入口](../../core/trino-main/src/test/java/io/trino/sql/planner/optimizations/TestAdaptivePartitioning.java#L102) · [分区输出快照测试](../../core/trino-main/src/test/java/io/trino/execution/buffer/TestSpoolingOutputStats.java)

### 阶段 7　只做组合验证和收益归因

| 编号及交付 | 直接依赖 | 本次验证及通过条件 |
| --- | --- | --- |
| 7.1 联合开关、故障与诊断回放 | 2.8、4.4、4.5、5.4、5.5、6.4、6.5 | 抽取一次真实查询串起表统计来源、局部历史、初始计划、运行时证据、原生候选、动作和最终成本。分别验证统计库超时、回写失败及按模板、动作、全局停用。已有原生 AQP 在适用时仍可执行。按[第 5.1 节](#planning-reads)在高并发下注入连续故障再恢复，对齐熔断状态变化、探测次数、统计库连接数和查询回退记录，核对快速回退、探测限流、再次熔断及资源回收。 |
| 7.2 五源跨 catalog 正确性 | 2.4、2.5、2.6、7.1 | 将 TPC-DS 表实际放到对应 catalog，五种业务源的 **10 种异构两两组合**逐对运行 `TASK + SELECT`。用固定快照和参数核对基线与组合的结果。MariaDB 一侧使用原生表统计。 |
| 7.3 在校准集归因 | 2.8、7.2 | 在湖仓与湖仓、湖仓与 JDBC、JDBC 与 JDBC 中各选代表组合深入测量。按第 9 节运行四种统计条件和 B/H/A/C，分别给出单项、组合及覆盖已知值的增量。分档测量短查询和未命中开销，冻结资格、业务权重、读取预算、连接与并发限制、熔断恢复参数及资源和退化边界。 |
| 7.4 在未见 SQL 验净收益 | 7.3 | 打开按时间隔离的固定留出集，对比 C 与 B、C 与 A。只改变可用的更早历史量生成学习曲线。本轮结果不回流。按三类首次执行及充分历史分别报告，完全冷启动单列本次收益和额外开销。按冻结边界逐档复核短查询和未命中退化，不用总体净收益抵消超限。 |

首期验收需要可重复的查询组净收益，同时满足正确性、失败率、内存、尾延迟及短查询退化边界。发现退化时，先按 7.1 的记录定位到具体来源、估计或动作，重放该编号的最小用例，再复测受影响的组合。基线数值、性能收益和适合覆盖的表范围均由实验得出。

## 9. 组合验收的实验口径

“当前原生、充分维护的原生、方案 1、方案 4”是表统计的四种条件。下表四组是优化能力的另一维度，在每种统计条件下分别对照。方案 1 与方案 4 使用同一批托管结果和相同补缺项，固定 HBO、AQP、数据、资源与参数，单独衡量覆盖原生已知值的增量。

| 实验组 | 初始规划 | 执行中 |
| --- | --- | --- |
| B 基线 | 原生规划 | 关闭 AQP |
| H 仅历史 | 与 B 使用相同的原生成本比较，仅加入 HBO 估计修正 | 关闭 AQP |
| A 仅原生 AQP | 与 B 相同 | 显式开启原生 AQP 总开关及两项动作 |
| C 组合 | HBO 修正估计，业务评分比较初始候选 | 启用两项原生动作，按保守模式结合本次证据和业务评分决策 |

每轮四组读取同一表统计条件，H 和 C 使用同一份冻结历史，本轮测试结果不回流到本轮样本。H、A 分别相对 B 给出 HBO 估计修正和原生 AQP 的单项收益。C 相对 B 给出总体收益，C 相对 H、A 给出完整组合的增量。该增量包含新增评分的影响。解释具体动作时，在同一隔离条件下每次只切换初始评分或运行时评分，做配对诊断。A 组显式记录动作开关和触发结果，当前源码中总开关与两项动作开关默认值不同。[Trino AQP 默认值测试](../../core/trino-main/src/test/java/io/trino/execution/TestQueryManagerConfig.java#L118) · [自适应计划回归测试](../../core/trino-main/src/test/java/io/trino/sql/planner/TestAdaptivePlanner.java)

验收计入采集、刷新、历史读取、规划及实际撤销和重启成本。按模板等权汇总净收益，另报整批耗时和资源消耗。端到端耗时同时拆分为排队、规划和执行时间。同步检查结果一致性、失败率、单任务峰值内存、尾部退化，以及短查询和未命中查询的规划 P95、端到端 P95 与 coordinator CPU。具体权重、内存上限、读取和规划预算、净收益与退化阈值在基线测量后、正式验收前冻结。生产负载、真实权限来源和留存要求在试点前核实。
