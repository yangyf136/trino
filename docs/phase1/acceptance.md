# 阶段 1　测试与验收

[技术设计](design-v1.md) · [工程实施](implementation.md) · [研发进度](progress.md) · [技术决策](decisions.md) · **测试验收** · [编号规范](implementation.md#numbering)

**当前结论**　负责人已确认步骤 1.1 正式交付。M01–M03 已通过 [P1-00 技术验收](#p1-01-review)并[合入本地 `develop`](#p1-01-merge)。步骤 1.2 [整改](#p1-02-r01)后已获 P1-00 批准交付并[合入本地 `develop`](#p1-02-merge)。[P1-00 前置复核](#p1-03-entry)通过，负责人已[确认 D11 并批准启动 1.3](decisions.md#p1-03-start)。[D13–D26](decisions.md#sep-decisions) 已确认。旧验收只覆盖当时范围。按 [D25 最新安排](decisions.md#scope-delivery)，[1.1 迭代已验收并合入](#scope-integration)，负责人已批准启动 1.2 迭代。[1.2 迭代首次送审](#store-iteration)后，P1-00 退回 P1-02-R02。[整改复测](#p1-02-r02)完成，待独立复验。[联合回归与重建核验](#iteration-check)、[1.3 两个验收点](#sep-tests)和阶段终验均未执行。阶段 0 的 S01–S09 归档与各步实测结果见[证据索引](#results)。

**通过的关键证据**　从业务 `queryId` 能追到扫描节点实际使用的列去重值数（NDV）、统计来源和采集版本，并能与该身份的原生查询结果逐行核对。只有发布成功、`SHOW STATS` 有数或执行更快，均不足以判定通过。允许优化器保留原计划。

<a id="gates"></a>

## 1　分步验收标准

| 步骤 | 本次交付 | 退出条件 |
| --- | --- | --- |
| 1.1 | 对象与权限范围 | 维护人和同范围读者可以共享。跨集群、跨租户、行过滤或掩码改变数据、代理或身份未知、映射过期均不共享。查库和缓存判定一致。本轮新增 M19，独立验证真实连接和新版 K 后向 P1-02 交接 |
| 1.2 | 独立 PostgreSQL 发布行数 | 人工给定的行数能带版本回读。重复、失败和乱序完成都不能破坏最新完整版本。本轮新增 M20、M22，验证失效后旧批次不能重新发布、读取或复核为有效 |
| 1.3 | MySQL 表过程采集及保护 | 两项改造通过[集成复验](#iteration-check)并重建分支后，联调身份、开关、DDL 与并发保护。经确认后真实采集行数，与同一冻结输入的 `COUNT(*)` 一致。验证撤权、[D11 提交与取消](#d11-tests)和[增量矩阵](#sep-tests) |
| 1.4 | 在扫描估计中接入方案 1 | 受控未知行数能补。原生已知值含合法零保留。超时或范围不符时业务查询沿原生路径完成。完成[读取保护与开销取证](#planning-reads) |
| 1.5 | 一列 NDV 与独立业务验证 | 在真实缺项上证明发布、采用、估计与结果正确，并给出拒用反例。近似去重按估计口径核对 |

每步都要覆盖正例、拒绝或失败路径和相关回归。关闭托管能力时，与原生对照核对结果，并通过独立统计库访问记录确认零访问。按[模块表](progress.md#deps)选定向用例。集成验收要记录真实上下游交接，夹具测试不能代替。阶段结论按[总体设计的阶段通过条件](../hbo-design/design-v1.md#phase-1-gate)核对维护身份、同范围读者与异权读者的实际行为。

<a id="test-levels"></a>

### 1.1　测试层次与分步回归

改造前执行 T0 原生基线，模块完成执行 T1 定向测试，步骤交付执行 T2 集成与相关回归，P1-06 执行 T3 独立回归与真实业务验收。这里的 T0–T3 表示测试层次，具体用例按附录的 [T01–T30](design-v1.md#test-map) 登记。

| 步骤 | 定向范围 | 集成与回归重点 |
| --- | --- | --- |
| 1.1 | [T01 对象识别与列绑定](design-v1.md#t01)、[T02 权限映射与范围键](design-v1.md#t02) | D7 默认方法和包装器、JDBC 句柄及 D8 权限。用受控身份核对真实授权和映射，验证对象、范围及缓存键一致。M08 装配后补测实际 MySQL 调用链 |
| 1.2 | [T03 统计存储与版本回读](design-v1.md#t03)的行数部分 | 真实 PostgreSQL 双连接、原子回滚、并发重试、乱序、回执丢失及范围键隔离 |
| 1.1、1.2 迭代 | [分别验收身份和存储](#sep-tests) | 原分支各自运行 T0、T1 和相关 T2，固定交付与实测提交。1.2 合入后做[联合回归](#iteration-check) |
| 1.3 第一验收点 | T01–T03、[T11–T30 的基础场景](#sep-tests) | 重建分支后，P1-03 完成真实源端、控制库、开关、DDL 与资源回归 |
| 1.3 第二验收点 | [T04 参数](design-v1.md#t04)、[T05 采集](design-v1.md#t05)、[T06 提交](design-v1.md#t06)、[T11–T30](#sep-tests) 适用部分 | 原生 ANALYZE、其他过程、计划、真实表过程执行、权限、[发布及取消](#d11-tests)与第一轮完整回归 |
| 1.4 | [T01](design-v1.md#t01)、[T07 查询内快照与超时](design-v1.md#t07)、[T08 扫描估计与预计算](design-v1.md#t08)、[T09 统计选源与补缺](design-v1.md#t09)、[T10 跨查询验证与回退](design-v1.md#t10)的适用场景 | 原生缓存、预计算、行数采用、展示、查询清理及异常回退。受控 NDV 输入可用于规则断言，真实 NDV 用例留到 1.5 |
| 1.5 | [T03](design-v1.md#t03)、[T04](design-v1.md#t04)、[T06](design-v1.md#t06)、[T09](design-v1.md#t09)、[T10](design-v1.md#t10) 的列组及端到端场景 | 重跑前序适用测试，验证行数与 NDV 同版、缺项补齐及发布后的第一条真实业务查询 |

测试按方法和场景登记。区分原有失败、环境受阻、新增失败、跳过与后续步骤尚未具备的用例。缺少必需证据时保持待验或受阻。不得修改预期或跳过失败用例来取得通过结论。

<a id="baseline"></a>

## 2　阶段 0 实测基线

实测归档位于 `AQP/phase0-native` 的 `aac4ddd3ecab`，运行号 `20261209T144506Z`。该提交与设计基线的差异限于 `docs/phase0/`。归档报告记录 S01–S09 通过，实验服务已关停。环境为 MySQL 8.0.41、TPC-DS `sf1`、一个 coordinator、两个 worker 和共享 exchange。服务端运行标识为 `484-803-gdbe38e9`，与 Maven 版本标识分别登记。

以下命令在仓库根目录只读核对证据，不依赖当前工作树保留实测文件。

```bash
P=docs/phase0/runs/20261209T144506Z
git show "aac4ddd3ecab:$P/report.md"
git show "aac4ddd3ecab:$P/data/before/item-stats/columns.json"
for table in item date_dim store_sales; do
  git show "aac4ddd3ecab:$P/data/before/$table/rows.json"
  git show "aac4ddd3ecab:$P/data/before/$table-stats/rows.json"
done
git show aac4ddd3ecab:docs/phase0/sql/cal/Q.sql
git show "aac4ddd3ecab:$P/b/plans/Q/rows.json"
```

[候选表](decisions.md#tables)中的 `mysql.phase0.item` 归档行指纹为 `97972E36CC45A151`，原生行数为 `18000.0`，四列统计均为空。Q52 的 `item` 扫描已有 `constraint on [i_manager_id]` 且估计行数为 `?`，因此必须保留下推前后两条取证路径。重建环境后先复核实际值。不得使用留出集 H1、H2 调试。

<a id="verification"></a>

## 3　验证手册

### 3.1　先跑原有测试，再做增量回归

以下命令供后续研发执行。先记录实际基线提交、JDK、Maven、镜像摘要、命令和退出码。按[构建说明](../../.github/DEVELOPMENT.md#building)准备与该提交匹配的模块依赖。下列命令假定依赖已就绪。修改 SPI 后须先重建相应依赖，避免误用旧的本地 SNAPSHOT。

```bash
./mvnw -pl core/trino-main -Dtest=TestAnalyzer,TestTableScanStatsRule,TestQueryStateMachine,TestTracingMetadata,TestTracingConnectorMetadata test -B -ntp
./mvnw -pl lib/trino-plugin-toolkit -Dtest=TestClassLoaderSafeWrappers test -B -ntp
./mvnw -pl plugin/trino-base-jdbc -Dtest=TestJdbcPlugin,TestJdbcTableHandle,TestCachingJdbcClient test -B -ntp
./mvnw -pl plugin/trino-mysql -Dtest=TestMySqlPlugin,TestMySqlTableStatisticsMySql8Histograms test -B -ntp
./mvnw -pl plugin/trino-lakehouse -Dtest=TestLakehouseMetadata test -B -ntp
./mvnw -pl testing/trino-tests -Dtest=TestGetTableStatisticsOperations test -B -ntp
```

改后重跑同一组并对比原有失败。按 [T01–T30](design-v1.md#test-map) 选择本阶段已落地的测试。下列命令覆盖多个交付步骤。两项原分支改造及重建后的 1.3 各自按[前置回归](#p1-03-entry)的范围建立基线，包含起点已有的上游增量用例，新增类仅在实际落地后加入对应测试组。检查每个模块的 `target/surefire-reports/`，登记执行数、失败及跳过原因。已有 [MySQL 8 的 testNotAnalyzed](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlTableStatisticsMySql8Histograms.java#L88) 调用 `abort(...)`，不能把该类构建成功当成原生缺项场景已通过。

```bash
./mvnw -pl core/trino-main -Dtest=TestManagedStatisticsConfig,TestManagedStatisticsScope,TestManagedStatisticsRecovery,TestPostgresManagedStatisticsStore,TestManagedStatisticsPublication,TestManagedStatisticsQuery,TestManagedStatisticsMerger,TestTableScanStatsRule test -B -ntp
./mvnw -pl plugin/trino-mysql -Dtest=TestMySqlManagedStatisticsMetadata,TestMySqlManagedStatisticsIdentity,TestMySqlManagedStatisticsDdl,TestMySqlCollectStatistics,TestMySqlManagedStatisticsQuery test -B -ntp
```

- **核对接口升级面**　C01、C02、C23 复跑 [TestTracingConnectorMetadata](../../core/trino-main/src/test/java/io/trino/tracing/TestTracingConnectorMetadata.java#L24)、[TestClassLoaderSafeWrappers](../../lib/trino-plugin-toolkit/src/test/java/io/trino/plugin/base/classloader/TestClassLoaderSafeWrappers.java#L47)、[TestLakehouseMetadata](../../plugin/trino-lakehouse/src/test/java/io/trino/plugin/lakehouse/TestLakehouseMetadata.java#L77)。C07 复跑 [TestTracingMetadata](../../core/trino-main/src/test/java/io/trino/tracing/TestTracingMetadata.java#L24)。保持原生 JDBC 缓存的 [testGetTableStatistics](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/TestCachingJdbcClient.java#L601) 通过。

<a id="environment"></a>

### 3.2　环境与原生对照

1. 从归档提交的 `docs/phase0/commands.md` 复用 S04 的节点、exchange 和 S05 的 `item` 单表投影。独立重建，不覆盖阶段 0 归档。核对版本、三节点状态、源端身份、普通表类型、列顺序及原生维护记录。若使用不同 schema，统一替换对象名与映射，不能复用旧键。
2. 冻结数据，登记代次。按 [Q7 / D8](decisions.md#approved) 准备下面的受控身份，登记映射版本、起止时间、数据代次及脱敏的实际授权核验结果。用实际访问控制规则核对行过滤、掩码及源身份，不能只改管理员映射模拟实际权限。各变体每次只改变一项。
3. 准备独立 PostgreSQL，记录实例版本、读写账号权限、schema、读写预算、故障控制方式。实验连接不得指向业务 MySQL 或业务 PostgreSQL。配置中只引用密钥来源。禁用托管读取建立原生对照，MySQL 的 `statistics.enabled` 保持开启。
4. 为每个业务和诊断会话预先设置相同 B 组条件。两次测试仅切换托管读取或指定的故障因素。所有服务启动与会话准备都在最终发布前完成。
5. 按 [M08](design-v1.md#m08) 分别记录 Coordinator 与 catalog 的 `managed-statistics.enabled`，保持 MySQL 原生统计配置独立。验证正式执行连接的固定身份、角色、实例和凭据策略，禁止记录秘密。两套实例及 DDL 测试仅用隔离副本，严禁在原始归档和共享业务库上演练删除或换代。
6. 001 为既有存储，增量部署 002 后登记所有权、受限读写角色、锁等待、有效对象及清理方式。W/R/X 实验、DDL 故障测试和后续规划验收使用各自可复现的冻结窗口，恢复后重新核验权限、数据指纹和代次。

| 身份 | Trino 与源端条件 | 预期 |
| --- | --- | --- |
| W | 有表过程执行权限、完整列可读、有目标表 `INSERT`、有维护资格 | 可采集，发布版本归属经核实的可见范围 |
| R | 与 W 同集群、租户和可见范围，仅业务读取 | 能使用合格版本，不能代替 W 采集 |
| X | 有自己的合法查询权限，分别变更租户、行过滤、列掩码、代理或映射版本 | 不可复用 W 的版本，只与 X 自己的原生结果比对 |

```sql
SET SESSION retry_policy = 'TASK';
SET SESSION fault_tolerant_execution_adaptive_query_planning_enabled = false;
SET SESSION fault_tolerant_execution_adaptive_join_reordering_enabled = false;
SET SESSION fault_tolerant_execution_runtime_adaptive_partitioning_enabled = false;
```

基准会话核对冻结输入。第一条沿用原列序和校验口径。第二条以同类型、同算法的 Trino 聚合作独立参照，检查计划确认聚合实现，必要时在单独参考会话关闭下推。记录精确值和近似值的差异。原生行数是估计，不要求它与 `COUNT(*)` 始终相等。

```sql
SELECT count(*), to_hex(checksum(ROW(i_item_sk, i_manager_id, i_brand_id, i_brand)))
FROM mysql.phase0.item;

SELECT approx_distinct(i_manager_id), count(DISTINCT i_manager_id)
FROM mysql.phase0.item;

SHOW STATS FOR mysql.phase0.item;
```

1.5 验收前确认 `i_manager_id` 的 `distinct_values_count` 确实为空，并取证 connector 原始字段未知。若已知，暂停该样例，检查数据指纹、索引、直方图及维护状态。不能用抹除原生值代替真实列缺项。W 开始前，R 和 X 各跑一次下节 C 和 D 组语句，保留自己的原生结果、计划和来源。

<a id="replay"></a>

### 3.3　正向回放

**A　1.3 第二验收点仅采表行数。** 以下两段是 [D19](decisions.md#d19) 批准的项目临时语法，须在对应代码实现后分别执行。1.3 不执行 B–D。W 独立自动提交，保存预留批次、对象代次、版本 V1、行数与发布确认。与同一冻结输入的 `COUNT(*)` 比较。分别撤销表过程、全列读、`INSERT` 和维护资格，验证 V1 仍可回读。受控未知行数在 T09 独立验证。

```sql
ALTER TABLE mysql.phase0.item
EXECUTE collect_statistics(experimental_mode => 'ROW_COUNT');
```

**B　1.5 同版采集行数与 NDV。** 恢复授权并确认托管读取已按实验方案启用。W 对相同数据发布 V2。成功后不得改表、更新原生统计、插入探测查询、预热缓存或重启 coordinator。

```sql
ALTER TABLE mysql.phase0.item
EXECUTE collect_statistics(
    experimental_mode => 'ROW_COUNT_NDV',
    columns => ARRAY['i_manager_id']
);
```

**C　发布后的第一条业务查询。** R 使用另一连接立即执行。选取归档 Q52 已有的单列等值条件，在投影中保留过滤列便于追踪。结果按行多重集与原生 B 比较，含重复行和空值。必须取得本次业务 `queryId` 的实际消费记录。

```sql
SELECT i_item_sk, i_manager_id, i_brand_id
FROM mysql.phase0.item
WHERE i_manager_id = 1;
```

**D　独立复核。** 同一冻结窗口内由 R 分别执行，每条语句保留自己的 `queryId`。`SHOW STATS` 核对行数、NDV 和未采列，`EXPLAIN` 比较扫描或过滤估计与计划结构。不得拿诊断查询的采用记录代替 C 的记录。

```sql
SHOW STATS FOR mysql.phase0.item;

EXPLAIN (TYPE DISTRIBUTED)
SELECT i_item_sk, i_manager_id, i_brand_id
FROM mysql.phase0.item
WHERE i_manager_id = 1;
```

如果发生过滤下推，追查[预计算来源](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/Rules.java#L29)。另开成对诊断会话，设置 `SET SESSION allow_pushdown_into_connectors = false`，托管读取关、开各跑一次 C 和 D，观察 `TableScan → Filter` 的估计。此诊断只帮助隔离[下推规则](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushPredicateIntoTableScan.java#L129)影响。若真实业务查询缺乏采用证据，保持待验状态。

<a id="negative"></a>

### 3.4　反例与证据清单

| 每轮只改变一项 | 判定标准 | 定位 |
| --- | --- | --- |
| W 撤读、撤 `INSERT`、改到受限范围 | 语句各自失败，已发布的适用版本仍可读 | [M09](design-v1.md#m09)、[T05](design-v1.md#t05) |
| 聚合不完整、原事务失败、统计库写失败、提交回执丢失 | 确认未提交则保留旧版。回执不明则按原批次复核，不能观察到部分列组 | [M11](design-v1.md#m11)、[T03](design-v1.md#t03)、[T06](design-v1.md#t06) |
| 两批倒序完成、旧回调重放 | 当前代次不倒退，同批不重复生效 | [M06](design-v1.md#m06)、[T03](design-v1.md#t03) |
| R 读取后换 X，再换回 R | X 不显示、不采用 W 的版本或受限值，R 仍可命中 | [M03](design-v1.md#m03)、[T02](design-v1.md#t02)、[T10](design-v1.md#t10) |
| 切换数据代次、列类型或映射版本 | 旧记录不可复用，重新发布后才恢复 | [M01](design-v1.md#m01)、[T01](design-v1.md#t01)、[T02](design-v1.md#t02) |
| 无记录、响应超过配置预算、非法载荷 | 业务查询按原生完成，无同步补扫，原因可区分 | [M12](design-v1.md#m12)、[T07](design-v1.md#t07) |
| 对象与数据代次不变，查询期间 V2 刷成 V3 | 老查询仍用 V2，新查询取 V3，异权身份均不可共享 | [M12](design-v1.md#m12)、[T07](design-v1.md#t07) |
| 已知零、NDV 越界、受限句柄 | 保留零、冲突整组回退、预计算优先 | [M17](design-v1.md#m17)、[T08](design-v1.md#t08)、[T09](design-v1.md#t09) |
| 再次只采行数 | 新版不带旧 NDV，原生未知字段仍未知 | [M16](design-v1.md#m16)、[T10](design-v1.md#t10) |

**每轮记录**　提交和运行版本、环境摘要、DDL 及前后指纹、双层开关、可信来源版本、数据代次、对象代次、映射版本与脱敏身份、实验标签、会话开关、各语句 `queryId`、采集批次、第一个业务扫描节点、实际采用版本、原始及托管值、实际值、字段来源、策略版本、拒用原因、初始计划、结果摘要、读库次数与耗时。明确区分原生值、托管实测、近似 NDV 和引擎推估。

**恢复与复验**　出现错误结果或越权命中时先停托管读取，保留现场并用相同输入重放 B。发布失败不清空库。对象或权限已变化时撤销对应代次，不得仅因上版完整就继续使用。按失败模块及其直接、间接后继复验，再跑 A–D。五步都必须有正反例，不能用通过单测或计划变快替代终验。

<a id="d11-tests"></a>

#### 步骤 1.3　D11 发布与取消验收（待执行）

按 [D11 方案 A](decisions.md#p1-03-start) 和 [M11](design-v1.md#m11) 执行。先用 W 发布 V1。刷新时用受控 future 或同步屏障暂停指定环节，另一连接按完整 K 查询 PostgreSQL。每轮分别记录 Trino 终态、客户端是否收到结果、批次确认结果和库内实际版本。仅断开客户端不能证明服务端已收到取消。

| 测试组与操作 | 必须观察到的结果 |
| --- | --- |
| T04、T05　普通查询、裸 `ANALYZE`、非法过程参数、显式事务或缺少有效自动提交事务 | 原生行为与基线一致。其他 JDBC catalog 不新增过程。非法或不合格的托管请求在发号和采集前拒绝 |
| T05　W 独立自动提交，分别采集冻结表和空表 | PostgreSQL 行数与同一数据的 `COUNT(*)` 相同，零值可读。撤读、撤 `INSERT`、撤维护资格、加过滤或掩码、代理、身份未知或不符时分别拒绝，V1 保持不变 |
| T06　统计回调完成后暂停原事务，另测无效载荷、清理失败和原事务提交失败 | 原事务未成功时只见 V1，失败时不调用发布。重复回调只移交一次，不双写 |
| T06　原事务已成功，延迟发布确认并提前消费结果页 | 确认前语句不能成功结束。仅 `PUBLISHED` 或 `DUPLICATE` 可放行未取消、未失败的语句。幂等重放不改变发布时间 |
| T06　分别在原事务提交前取消、在原事务已提交但发布任务仍排队时取消 | 不调用发布，迟到的回调不能触发写入，仍见 V1 |
| T05、T06　发布已开始时分别取消和断线，覆盖统计库已经提交但回执未到的窗口 | 按原批次复核。若已提交，可见完整新版。取消终态不被迟到的成功覆盖，不把断线当作回滚证据 |
| T06　统计库明确回滚、回执丢失、复核不可用或已有更高代次 | 明确失败保留旧版。应答丢失用原测量换连接复核。`UNKNOWN` 不盲重试，`SUPERSEDED` 不倒写，`INVALIDATED` 不换绑，三者均不报本批次发布成功 |
| T05、T06　分别关闭任一层开关，重放原生对照并检查资源 | 结果或错误码与原生一致。统计库记录显示协调端零连接、零语句。成功、失败和取消后均无残留连接或查询上下文 |

**交付证据**　用 `queryId` 关联脱敏范围标识、代次、批次、行数、原事务提交、发布开始、库端提交、取消或断线、复核及资源释放。没有发号的反例记录调用计数。区分受控故障注入与真实连接中断。1.3 通过独立统计库验值，扫描采用和 NDV 留待后续步骤。

<a id="sep-tests"></a>

#### 1.1、1.2 迭代验收与 1.3 两轮联调

[实施顺序](implementation.md#iteration)以实际责任和依赖为准。T11–T27 依次对应交接清单 SB-T01–SB-T17。T28–T30 覆盖重启、停用和执行约束传递。测试组只表示验证范围，各轮登记到具体方法、分支、运行号、环境及证据，禁止把未实现的部分计为通过。

| 交付范围 | 必须独立提供的证据 |
| --- | --- |
| P1-01 · 1.1 原分支 | T01、T02 和 SPI、JDBC、MySQL 原生回归。用真实连接和受控扫描验证 T15、T16、T24、T27、T30 的身份部分。提供 K 正反例、认证链及固定来源核验结果，说明哪些正式入口条件仍待集成。P1-00 复核、负责人确认后登记交付 SHA，按审批合入 `develop` 后再交给 P1-02 |
| P1-02 · 1.2 原分支 | 核实以 P1-01 的 `develop` 合入提交为起点，用交接样例核对 K。原 T03 和批次 ID 反例全量保留。在真实 PostgreSQL 上演练 001 → 002 迁移与回退，隔离旧 K。用独立事务和屏障覆盖 T17–T21、T26–T29 存储部分。不得将合成 DDL 回调算作 Trino 真实 DDL。独立确认交付后再单独报批合入 |
| 第一验收点 · P1-03 负责 T2 | 在[重建后的分支](#iteration-check)复核上游两份交付，回放原七模块和改动相关回归。验 T11–T13 的开关、注册和原生部分、T15–T21、T24、T27–T30 的基础保护场景。用真实 MySQL、PostgreSQL 和 Trino DDL 联调，列出尚需真实采集和后续查询的断言。交 P1-00 审查，等待负责人确认 |
| 第二验收点 · P1-03 负责 T2 | 重跑前序回归，按 T04–T06 和 T11–T30 逐项核对 1.3 范围。真实表过程覆盖参数、授权、计划、真实执行连接、采集时发生 DDL、D11、复核、重启及释放。确认无未完成的 1.3 必测断言后交 P1-00 |
| 留在 1.4、1.5 | 1.4 补验 T15、T20、T29 的真实查询快照、选源及回退，按 D17 复核证据，按 D26 验项目策略。1.5 增加 T14、T23、T30 的 NDV 与指定列路径。正式全列默认行为留给 2.1–2.3 之后 |

<a id="iteration-check"></a>

**分步合入与 P1-03 恢复条件**　按[第 7.1 节](implementation.md#branch-order)分开记录交付审查、Git 集成和分支重建。以下三项依次核验。

1. **两项交付**　分别记录 T0、T1、T2 的起点、实测与交付 SHA、命令、退出码、真实日志、映射和负责人确认。确认 P1-02 使用 P1-01 已验版本，按实际 merge-base 区分交接文档与存储改动。上游变化时重验受影响项。
2. **分步合入及联合复验**　核对两次合入审批、顺序、父提交和集成树。若同步改写了未推送的本轮提交，核对前后映射、补丁和测试，按最终提交验收。在集成后的 `develop` 重跑[原七模块回归](#p1-03-entry)和两项增量用例，验证由可信绑定定位登记对象、取得有效代次后编码 K，再预留、发布和回读。失效后必须拒绝旧批次。登记 CI 或本次批准的例外。任一项缺失时暂缓重建。
3. **分支重建**　核对旧 P1-03 的文档与待交接改动均已保留，确认重建时两个合入提交均为最新 `develop` 的祖先。记录新分支起点、与 `develop` 的 merge-base 及初始空差异。基线变化先复验受影响部分。P1-00 核对准入后，在新分支建立 1.3 的 T0，单独执行后续两轮 T2。

| 组别 | 验证环境 | 输入、观察及判定 |
| --- | --- | --- |
| <a id="at11"></a>[T11 双层开关](design-v1.md#t11) | 插件与集成 | 四种组合分别执行采集、读取及 DDL。仅双开继续准入，其他组合核对原生统计及该范围托管库零连接、零语句 |
| <a id="at12"></a>[T12 表过程注册](design-v1.md#t12) | 真实 MySQL 插件 | 仅在启用的 MySQL catalog 注册。检查不注册与总开关关闭的不同错误，验证双开后执行描述 |
| <a id="at13"></a>[T13 原生兼容](design-v1.md#t13) | JDBC、MySQL、核心回归 | 原生 ANALYZE、源端维护、其他 JDBC、普通查询和同名非托管过程的结果、权限、回调及等待不变 |
| <a id="at14"></a>[T14 参数与默认语义](design-v1.md#t14) | 分析器与 MySQL | 区分缺参、空值、空数组、重复或未知列、错误类型、WHERE。1.3 只接受 ROW_COUNT，1.5 另验 NDV 与单列，非法请求零发号 |
| <a id="at15"></a>[T15 固定账号和权限](design-v1.md#t15) | 真实 MySQL 与访问控制 | W、R 权限等价时同键，R 不能维护。X 异权、跨租户、过滤或掩码拒用。分别撤销过程、整表读、INSERT、维护资格 |
| <a id="at16"></a>[T16 代理与凭据](design-v1.md#t16) | 真实连接与受控注入 | 覆盖认证到原始、原始到当前身份的代理，用户或密码额外凭据、同名覆盖、角色变化、未知身份、透明重连。实际验证失败不得执行采集 SQL 或发布 |
| <a id="at17"></a>[T17 同名重建](design-v1.md#t17) | MySQL 与 PostgreSQL | DROP 后同名同结构重建，所有权限范围的旧记录与迟到任务均无效，新采集可用 |
| <a id="at18"></a>[T18 表与列 DDL](design-v1.md#t18) | 双数据库 | 表重命名覆盖旧名及目标名，删除列、重命名列或支持的结构变更整表换代。核对无关对象 |
| <a id="at19"></a>[T19 schema 与 catalog](design-v1.md#t19) | 静态及动态 catalog | 级联删除、动态 DROP CATALOG 核实全部受影响对象。MySQL 不支持的 schema 改名、静态删除和缺少语法的两类 ALTER CATALOG 保留原生错误 |
| <a id="at20"></a>[T20 采集与 DDL 并发](design-v1.md#t20) | 真实双连接及受控屏障 | 逐项执行下方八种顺序。首验覆盖存储及 DDL，第二验收点接真实采集，涉及查询快照的部分在 1.4 补验 |
| <a id="at21"></a>[T21 DDL 失败](design-v1.md#t21) | 真实双库及故障注入 | 未授权无失效。统计库故障或失效未确认时源端零执行。区分明确未变、已变但回执丢失、状态登记失败，未知保持隔离 |
| <a id="at22"></a>[T22 计划无副作用](design-v1.md#t22) | 分析器、逻辑和分布式计划 | 仅分析、验证、普通 EXPLAIN 不发号、不采集、不发布。拒绝托管 EXPLAIN ANALYZE，验证序列化、打印、匿名化及原生计划 |
| <a id="at23"></a>[T23 聚合执行位置](design-v1.md#t23) | 真实 MySQL | 对照下推与非下推，留存 SQL、计划、源端扫描、返回行数和传输量。冻结表及空表与独立 COUNT 一致 |
| <a id="at24"></a>[T24 资源回收](design-v1.md#t24) | 实际连接及故障注入 | 成功、失败、取消、断线、身份拒绝、连接复用和重试后确认 MySQL、PostgreSQL 连接及执行器名额归还，查询上下文清除 |
| <a id="at25"></a>[T25 提交后取消](design-v1.md#t25) | 受控 future 与 PostgreSQL | 原事务成功但发布排队时取消，写入调用数为零。发布中取消保留取消终态，独立连接验证实际结果 |
| <a id="at26"></a>[T26 结果未知](design-v1.md#t26) | 真实 PostgreSQL、可控时钟 | 模拟提交回执丢失、复核失败、换代、过期及限额饱和。仅原测量只读复核，最多 15 分钟，不延长写预算或补发 |
| <a id="at27"></a>[T27 切换数据源](design-v1.md#t27) | 两个独立 MySQL 实例 | 同名静态 catalog、表名与结构相同，来源改变或不可证时拒绝旧绑定，重新登记换代后才能采集 |
| <a id="at28"></a>[T28 重启恢复](design-v1.md#t28) | PostgreSQL 与协调端重启 | 保留失效和隔离状态，旧操作完成通知不能覆盖新代次。不自动恢复内存测量、不重放未决批次 |
| <a id="at29"></a>[T29 关闭与再启用](design-v1.md#t29) | 双数据库 | 关闭期间执行 DDL，统计库零访问。重新启用前核实实例和对象并换代，禁止旧值自动恢复 |
| <a id="at30"></a>[T30 执行约束传递](design-v1.md#t30) | 分布式 MySQL 与重试注入 | 投影、聚合下推、序列化、重新建连及任务重试后保持身份约束，无法保持则拒绝或禁用该次下推，不能追加逻辑批次 |

<a id="ddl-races"></a>

**T20 并发顺序**　使用可控 future、事务屏障和独立观察连接，禁止用固定睡眠猜测先后。每轮记录受控对象标识、数据代次、对象代次、批次、操作标识、锁获取、提交次序、查询终态和新读者结果。存储测试用独立读事务观察，集成后再与实际源端和业务查询比对。

| 编号 | 控制顺序 | 通过条件 |
| --- | --- | --- |
| T20-1 | A 预留旧批，DDL 完成后 A 发布 | `INVALIDATED`，无插入或覆盖 |
| T20-2 | A 先提交，DDL 随后成功 | 已发布旧值不再可用 |
| T20-3 | 分别让发布与失效先持有控制行锁 | 两种顺序结果可解释，锁与操作超时可控，无跨源长事务 |
| T20-4 | 删除后同名同结构重建，新任务再采集 | 新对象只见新代次，旧任务不能覆盖 |
| T20-5 | 删除失效统计行后放行旧批 | 即使主键缺失也不能插入，失效依据仍存在 |
| T20-6 | 原查询固定旧快照，换代后另一查询重新规划 | 存储拒绝旧代次。1.4 验新查询不复用，已完成规划保留取证，重解析不套旧值 |
| T20-7 | 源端 DDL 成功，最终登记失败或进程重启 | 保持隔离。核实后才可按新代次启用，旧操作通知无效 |
| T20-8 | A 采集期间变更同名 catalog 的实际来源 | 不向新来源发布旧测量，管理员重新绑定后再采集 |

**D12、D24 资源边界**　读 1 秒、写 5 秒为已批准的 1.2 单次操作保护，锁等待和回执丢失后的自动复核共用相应剩余时间。分别观测调用方停止等待和资源实际释放。独立未决记录最多保留 15 分钟，测试条数与内存上限、到期、提前确认、重启和迟到回调。只读复核不持有查询上下文、结果页或连接。1.4 另测端到端规划预算。

<a id="planning-reads"></a>

### 3.5　步骤 1.4 读取保护与规划开销

按 [D12](decisions.md#d12-planning) 和 [M12](design-v1.md#m12) 验证。先用 [T07](design-v1.md#t07) 的受控时钟与调用计数验证边界，再用 [T10](design-v1.md#t10) 的行数场景对接 1.3 真实发布、独立 PostgreSQL 和 MySQL。业务语句保持 B 组 `TASK + SELECT`，各身份与各自的原生对照核对结果。

| 场景与操作 | 通过条件 | 必留证据 |
| --- | --- | --- |
| 关闭读取，再以同一身份打开。重复引用同一张表，触发多个 provider，并在查询中刷新版本 | 关闭时零访问。开启后每个合格键至多一次逻辑读取，枚举无新增访问。旧查询版本不变，新查询可见新发布 | 去重前后键数、批次、统计库访问记录、采用版本 |
| 先消耗部分排队或建连时间，再延迟执行、取回或解码。另一轮在取连接前耗尽全部时间 | 各环节共用原截止时刻。余量耗尽后不再发请求或等待，不重置超时。已固定值不被迟到响应覆盖 | 首次截止时刻、各环节剩余时间、实际停止等待与释放时刻，列出超出预算的样本及原因 |
| 限制可用连接，分别制造队列满、读锁等待、断连和查询取消 | 连接、队列和并发数有界。读取失败时沿用原生估计，无同步补扫。用户取消仍为取消。故障解除后无残留请求、借出连接或查询上下文 | 连接与并发峰值、拒绝或取消原因、客户端和库端回收记录、恢复后新查询 |
| 用原生已知行数的短查询和自连接反复配对，分别测冷连接与稳定复用 | 计划及统计来源可比，保留未命中和命中未采用样本。先验证结果一致，再说明新增规划开销及波动 | 配置、数据规模、并发、预热、重复次数、样本量、规划与端到端 P95、coordinator CPU、读库阻塞时间 |

逐轮按 [M15](design-v1.md#m15) 的 `queryId` 串联读库、选源、扫描与结果。分开记录规划线程停止等待和底层资源实际释放，重叠的等待区间只计一次。对照组与实验组均保留原始值，报告绝对差和相对增幅，基线为零时只报绝对差。

1.4 以预算约束生效、正确回退、资源回收和测量证据齐全为退出条件。不能用 1.2 的锁等待时间替代业务规划实测。具体预算和容量待校准，双模块共享与熔断恢复按[后续阶段](../hbo-design/design-v1.md#planning-reads)复验。

<a id="results"></a>

## 4　实际结论与证据索引

| 范围 | 代码或归档提交 | 实际结论 | 证据位置 |
| --- | --- | --- | --- |
| 0.1 原生对照 | `aac4ddd3ecab`（归档） | 报告记录 S01–S09 通过，本次未重跑 | `docs/phase0/runs/20261209T144506Z/report.md`，按[基线命令](#baseline)读取 |
| P1-PREP 文档基线 | `ba9150705165` → `de89d841e17c` → `b7e30ef33426` | 本地已集成，负责人批准该次文档合入的 CI 例外 | [交接及 Git 复核](progress.md#handoff)，下方 P1-00-01 记录仅覆盖文档 |
| P1-PREP 原生基线 | `b7e30ef33426` | 474 通过、5 跳过、0 失败、0 错误 | [20261213T092856Z](#prep-t0)，不计作 1.1 功能验收 |
| 1.1 M01–M03 | `9ed3a8c66a7c` → `e02c9f2d11a8`（实测）→ `d0d3d47affdd`（合入） | [P1-00 技术验收通过](#p1-01-review)，[负责人已确认正式交付](decisions.md#p1-01-delivery) | [本地 T2](#p1-01-tests) · [逐文件改动](../P1-01.md) · [合入核验](#p1-01-merge) |
| 1.2 M04–M07 | `0b8d849b7df4` → `3d5385a8249b` → `58a455619da3` | [已集成，P1-02-R01 已关闭](#p1-02-merge)。T03 17 项通过，T2 共 521 通过、5 既有跳过、0 失败、0 错误 | [准入](#p1-02-tests) · [首轮](#p1-02-results) · [整改](#p1-02-r01) · [逐文件清单](../P1-02.md) |
| 1.1 迭代 · M01–M03、M19 | `7263aabe2246` → `4fa80d9a0791` → `45b2255bfcb8` | 技术验收通过，已确认交付并合入。另跑安全类保留 3 个基线同现错误 | [本轮取证](#p1-01-iteration) · [合入记录](#scope-integration) |
| 1.2 迭代 · M04–M07、M20、M22 | `d99a5a87a796` → `8ac6047003ad` → `ee76884c1440` | T2 600 通过、5 既有跳过。定向 verify 31 项通过，待独立验收 | [证据](#store-iteration) · [交接](../handover/phase1/P1-02-iteration.md) |
| 联合回归与分支重建 | — | 待 1.2 独立验收并合入后执行 | [核验条件](#iteration-check) · [旧分支快照](progress.md#p1-03-base) |
| 1.3 第一验收点 | 新起点待登记 | M08 基础、M21 及上游联调未执行 | [分工](implementation.md#iteration) · [待验场景](#sep-tests) |
| 1.3 第二验收点 | — | 真实表过程及第二轮 T2 未执行，须先经第一验收点确认 | [原准入历史](#p1-03-entry) · [D11 待验](#d11-tests) |
| 1.4 M12–M15 | — | 未验证 | — |
| 1.5 M16–M18 | — | 未验证 | — |
| 阶段 1 总体验收 | — | 未验证 | — |

每次测试验收后按运行号追加记录，保留失败轮次。按下表登记基线、定向测试、集成与回归。证据给出可定位的脱敏报告路径或链接。未执行、跳过、环境受阻与用例失败分别标注。再将结论关联到[进度表](progress.md#deps)。

| 运行号 / 日期 | 步骤 / 模块 / 用例 | 基线与被测提交 | 环境与命令 | 退出码及执行、失败、跳过数 | 与基线差异及结论 | 证据 / 遗留项 |
| --- | --- | --- | --- | --- | --- | --- |
| P1-00-01 / 2026-12-13 | P1-PREP 文档 | `dbe38e991110` 上的本地草稿与方案 C 文档 | `./mvnw -o -f docs/pom.xml test -B -ntp` | 改前、改后均为 0。84 个保留标识符及 Thrift IDL 校验通过，无 JUnit 用例 | 文档模块结果一致，未执行 T0 或 T01–T10 | 根 POM 未启用 `docs`，`-pl docs` 选取失败，改用独立 POM。管理文档另行检查，见下文 |
| P1-00-02 / 2026-12-29 | D13–D26 设计与迭代交接 | `0c5476a17b95` 上的七份工作区文档 | `./mvnw -o -pl docs test -B -ntp` | 改前、改后退出码均为 0。84 个保留标识符及 Thrift IDL 校验通过，无 JUnit 用例 | 未执行功能 T0–T3 或远端 CI | [专项文档核验](#sep-doc-check) |
| P1-00-03 / 2026-12-29 | D25 分支顺序调整 | `757d06a7137f` 上的六份工作区文档，见[分支快照](progress.md#p1-03-base) | `./mvnw -o -pl docs test -B -ntp` | 沙箱内基线因 Maven 缓存锁未能启动，获准重试后改前、改后均退出 0，84 个保留标识符及 Thrift IDL 通过 | 另核对七份 Markdown 的本地引用、三份启动指令及模块归属。49 条依赖无环，221 组映射一致，24 张图内容不变 | 仅核验文档。未执行功能测试、合入或分支重建 |

**P1-00-01 管理文档检查**　逐一解析五份 Markdown 的相对路径、章节锚点和源码行号，核对[模块台账](progress.md#deps)与[附录 A](design-v1.md#mapping)双向关系。18 个模块、42 个映射编号共 85 组对应，差异为 0。28 条模块依赖均指向前序模块。3 个 Bash 代码块分别执行 `bash -n`，退出码均为 0。此项只检查脚本语法。远端和独立检出复验见[遗留事项](progress.md#issues)。

<a id="sep-doc-check"></a>

**P1-00-02 专项文档核验**　首次在沙箱内运行基线时，Maven 无法取得本地缓存锁，获准重试后通过。文档模块不校验这七份 Markdown，另用 Pandoc 按 GFM 解析，检查本地相对链接、锚点、行号范围和 6 段 Bash 语法。22 个模块的 49 条依赖无环，[设计附录](design-v1.md#mapping)与[进度台账](progress.md#deps)的 86 个编号、221 组映射一致。本机使用 Typora 的 Mermaid 和离线 Chrome 渲染 24 张图，均生成 SVG。核验只覆盖文档，原 T2 不计入本轮新增能力的验收。

<a id="prep-t0"></a>

### 4.1　P1-01 准入复核 · 20261213T092856Z

**范围**　2026-12-13，提交 `b7e30ef33426`，Trino `485-SNAPSHOT`，Temurin 25.0.4，Maven 3.9.16，Docker 29.10.1。MySQL 8.0.41（arm64）镜像为 `mysql@sha256:bf577825b52ab281d6281fb281eabbfdc73507eda8f2c2745790251533ef0306`。本轮只验证改造前的原生行为，未执行托管功能 T01、T02。

**复现与证据**　取[第 3.1 节](#verification)第一组命令的六个模块和 13 个测试类，按原顺序分别用逗号连接为 `M`、`T`。本地日志保存在 `target/p1-01-review/20261213T092856Z/`，含命令、提交、起止时间及退出码。构建产物未入库。

| 轮次与日志 | 执行命令 | 退出码及结果 |
| --- | --- | --- |
| `T0-01.log` | `./mvnw -pl "$M" -am -Dtest="$T" -Dsurefire.failIfNoSpecifiedTests=false test -B -ntp -fae` | 1。六个构建依赖模块无匹配用例，目标类未执行 |
| `T0-02.log` | 同上，另加 `-DfailIfNoTests=false` | 1。Airbase 430 的 Surefire 配置固定了 `failIfNoTests=true`，仍在依赖模块停止，目标类未执行 |
| `prerequisites.log` | `./mvnw -pl "$M" -am test-compile -B -ntp` | 0。52 个模块编译完成。后续仅在目标模块运行测试，移除两项空匹配参数 |
| `T0-03.log` | `./mvnw -pl "$M" -Dtest="$T" test -B -ntp -fae` | 1。前四个模块报告 453 例，0 失败、0 错误、1 跳过。`trino-tests` 要求重新打包 JDBC 驱动，MySQL 模块未执行 |
| `jdbc-package.log` | `./mvnw -pl client/trino-jdbc package -DskipTests -B -ntp` | 0。仅按[构建说明](../../.github/DEVELOPMENT.md#building)生成依赖包，不计入通过数 |
| `T0-04.log` | 完整重跑 T0-03 命令，不带跳过参数 | 0。六个模块全部构建成功，核对本轮生成的 13 份 Surefire XML，未累加早期轮次 |

**T0-04 实测**　各模块的原始报告为 `target/surefire-reports/TEST-*.xml`。运行目录的 `T0-summary.json` 记录各测试类的结果、报告路径与 SHA-256。下表按 Surefire 口径统计，总数包含跳过项。

| 模块 | 测试类 | 总数 | 通过 | 跳过 | 失败 / 错误 |
| --- | ---: | ---: | ---: | ---: | ---: |
| `core/trino-main` | 5 | 323 | 322 | 1 | 0 / 0 |
| `lib/trino-plugin-toolkit` | 1 | 1 | 1 | 0 | 0 / 0 |
| `plugin/trino-base-jdbc` | 3 | 128 | 128 | 0 | 0 / 0 |
| `plugin/trino-mysql` | 2 | 23 | 19 | 4 | 0 / 0 |
| `plugin/trino-lakehouse` | 1 | 1 | 1 | 0 | 0 / 0 |
| `testing/trino-tests` | 1 | 3 | 3 | 0 | 0 / 0 |
| **合计** | **13** | **479** | **474** | **5** | **0 / 0** |

**跳过项与证据边界**　五项均来自改造前的测试源码。复跑时逐项对照，不能仅比较总数。

- [TestAnalyzer.testInWithNumericTypes](../../core/trino-main/src/test/java/io/trino/sql/analyzer/TestAnalyzer.java#L3253) 标有 `@Disabled`，注释指出数值类型拓宽待支持。
- MySQL 统计测试基类在 [testAverageColumnLength](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/BaseTestMySqlTableStatisticsTest.java#L237) 中说明未报告平均列长，[testPartitionedTable](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/BaseTestMySqlTableStatisticsTest.java#L244) 标明未实现，[testMaterializedView](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/BaseTestMySqlTableStatisticsTest.java#L273) 调用 `abort("")`，未给出明确原因。
- [testNotAnalyzed](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlTableStatisticsMySql8Histograms.java#L90) 因 MySQL 8 自动计算统计主动中止。此次容器测试不能证明当前 `item.i_manager_id` 原生 NDV 缺失，也未验证 W、R、X 的真实权限。

<a id="p1-01-tests"></a>

### 4.2　P1-01 步骤 1.1 · 20261213T094959Z

2026-12-13，`feature/phase1-statistics-scope`。Temurin 25.0.4、Trino 485-SNAPSHOT、Maven 3.9.16、Docker 29.10.1，MySQL 8.0.41 arm64 镜像摘要与[准入复核](#prep-t0)一致。日志位于本地 `target/p1-01/20261213T094959Z/`，未提交构建产物。源码与方法按[代码清单](../P1-01.md)核对。

| 日志（扩展名 `.log`） | 退出码 | 结果与处理 |
| --- | --- | --- |
| `T0` | 0 | 在 `9ed3a8c66a7c` 重跑原生基线。479 例，474 通过、5 跳过，无失败和错误。 |
| `T01-red` | 1 | 缺少 `ManagedStatisticsTarget`、默认方法及 `MySqlMetadata`，新增测试无法编译。 |
| `SPI`、`M01` | 0、0 | 打包 SPI 并通过 8 例，随后包装器、JDBC、MySQL 等 33 例通过。 |
| `T02-red`、`M02` | 1、0 | 新映射类缺失导致编译失败，实现后配置、访问控制及有效期共 6 例通过。 |
| `M03-red`、`M03` | 1、0 | 缺少 `ScopeKey` 等符号，新增测试无法编译。实现后 16 例通过并重建主模块包。 |
| `IT-01` | 0 | MySQL 4 例通过，含原生 SQL 读写和 1.1 接口联调。 |
| `T01-schema-red`、`T01-schema-red2` | 1、1 | 两次各 2 例失败。缓存把另一张远端表的 INT 识别为 BIGINT。首轮 POINT 实际映射为 VARBINARY，不能构造遗漏列。改用 BIT(10) 后先证实 JDBC 只返回 id，再复现残缺结构仍被接受。 |
| `T01-schema` | 0 | 源端独立取列并核对列序后，MySQL 6 例全部通过。 |
| `T2` | 0 | `e02c9f2d11a8` 的 7 个模块均通过格式、编译与定向回归。18 份 XML 共 509 例，504 通过、5 跳过、0 失败、0 错误。 |
| `docs` | 0 | `./mvnw -o -pl docs test -B -ntp` 验证 84 个保留标识符及 Thrift IDL。另核对阶段 1 五份文档与交付清单的 713 处本地链接、4 个 Bash 代码块语法、11 个 Java 文件及 5 个代码提交，均通过。 |

**受控身份与冻结窗口**　`testControlledIdentities` 使用临时 MySQL、一个 coordinator 和一个 worker。表为 `mysql.tpch.scope_item`，初始两行。集群和租户均为 `test`，catalog 实例 ID 从事务取得，映射版本、行策略版本和掩码版本均为 `1`，可见范围标识均为 `full`。用 `CURRENT_USER()` 核对固定源账号。受控时钟为 2026-12-13 00:30 UTC，清单生效区间为当日 [00:00, 01:00) UTC。该时钟只用于验证清单。完成初始化后冻结 `load-1`，撤销映射、重建空表并确认 0 行后登记 `load-2`，新旧键不同。

| 受控身份 | 实际 SQL 和权限核对 | 复用判定 |
| --- | --- | --- |
| W | SELECT、INSERT，写入两行，读取 2 行 | 维护资格成立，生成键 |
| R | SELECT，读取 2 行，INSERT 被拒 | 与 W 同键，X 检查后再次验证仍同键 |
| X | SELECT 受 `i_item_sk > 1` 限制，读取 1 行 | 即使管理员标注同范围也返回 `ROW_FILTER` |

**证据边界**　另用 Trino 文件访问控制验证列掩码、部分列授权和清单误授维护资格。跨租户变体按 W→R→X→R 比较内存中字节键和 Java 对象键。没有接入独立统计库，未做真实查库或库端访问计量。测试显式将原生句柄传给新接口，生产装配在 M08 后复验。原生 13 类的计数与 T0 逐类相等，5 个跳过方法与[准入记录](#prep-t0)一致。本地 `T2-summary.json` 含各 XML 路径、SHA-256、计数和跳过名称。

**复现**　以第 3.1 节的六模块及 13 类为 M、T。先在改前提交运行首条测试命令，再在代码提交运行末条。依赖已按准入记录准备。以下均在仓库根目录执行。

```bash
M=core/trino-main,lib/trino-plugin-toolkit,plugin/trino-base-jdbc,plugin/trino-mysql,plugin/trino-lakehouse,testing/trino-tests
T=TestAnalyzer,TestTableScanStatsRule,TestQueryStateMachine,TestTracingMetadata,TestTracingConnectorMetadata,TestClassLoaderSafeWrappers,TestJdbcPlugin,TestJdbcTableHandle,TestCachingJdbcClient,TestMySqlPlugin,TestMySqlTableStatisticsMySql8Histograms,TestLakehouseMetadata,TestGetTableStatisticsOperations
./mvnw -o -pl "$M" -Dtest="$T" test -B -ntp -fae
./mvnw -o -pl "core/trino-spi,$M" -Dtest="$T,TestColumnMetadata,TestConnectorViewDefinition,TestManagedStatisticsScope,TestManagedStatisticsConfig,TestMySqlManagedStatisticsMetadata" airstyle:check test -fae -B -ntp
```

<a id="p1-01-merge"></a>

### 4.3　P1-01 步骤 1.1 本地合入 · 2026-12-19

负责人[批准本次跳过 CI](decisions.md#history)。本地 `develop` 的合入提交为 `d0d3d47affdd`，第一父提交是 `9ed3a8c66a7c`，第二父提交是保留的功能分支交付点 `97573d417558`。本次未推送。

- **代码核对**　`git diff --exit-code d0d3d47affdd^2 d0d3d47affdd --` 返回 0。`git diff --name-only e02c9f2d11a8 d0d3d47affdd` 只列出 5 份文档，T2 对应的源码和构建配置未变。
- **证据范围**　沿用第 4.2 节本地结果，509 例中 504 通过、5 个既有跳过、0 失败、0 错误。本次按授权跳过 CI，无 CI 通过记录。

<a id="p1-01-review"></a>

### 4.4　P1-00 对步骤 1.1 的独立技术验收

**M01–M03 技术验收通过。** P1-00 按[分步标准](#gates)复核了 [P1-01 交接记录](../handover/phase1/P1-01.md)和[代码映射](design-v1.md#mapping)。本次以 `9ed3a8c66a7c` 为基线，验收本地 `develop` 合入提交 `d0d3d47affdd`。

| 模块 | 复核依据与结果 |
| --- | --- |
| [M01 统计对象与范围](design-v1.md#m01) | [T01](design-v1.md#t01) 6 例通过。已验证原表列序和投影绑定，缓存错列、JDBC 遗漏列两项反例修复后均通过。 |
| [M02 管理员权限映射](design-v1.md#m02) | [受控身份联调](#p1-01-tests)中，W、R 均能读取 2 行，R 写入被拒。X 只能读取 1 行，即使清单声明同范围也被拒用。列掩码、代理未知和映射过期均拒用。 |
| [M03 复用资格与缓存键](design-v1.md#m03) | M02、M03 共用的 [T02](design-v1.md#t02) 16 例通过。W、R 同键，跨集群、跨租户隔离。同名重建并更新 `dataEpoch` 后新旧键不同。内存中的完整字节匹配与 Java 缓存判定一致。 |

**提交与证据复核**　交付点 `97573d417558` 和合入点均为本地 `develop` 的祖先，两者文件树一致。5 次代码提交和 2 次文档提交共涉及 16 个文件，11 个 Java 文件均与[代码清单](../P1-01.md)对应。实测提交至合入点仅变更 5 份文档。

本次复核[运行号 `20261213T094959Z`](#p1-01-tests) 的原始证据，未重跑 Maven。按 `SHA256SUMS` 核验 15 份文件，按 `T2-summary.json` 核验 18 份 Surefire XML，摘要和计数均一致。T2 共 509 例，504 通过、5 跳过、0 失败、0 错误。T0 的 13 个测试类逐类计数及[既有跳过项](#prep-t0)不变，新增 22 例与补跑的 8 例 SPI 测试均通过。

**后续验证**　[T03](design-v1.md#t03) 用真实 PostgreSQL 验证 M04 写入和 M07 回读均使用 `ScopeKey.encoded()` 的完整字节，并与缓存判定对照。[M08](design-v1.md#m08) 装配后复验 MySQL 实际调用链，按 [I03](progress.md#issues) 留存关闭时独立统计库零访问证据。同名同结构重建仍须按 [D3](decisions.md#decisions) 撤销旧映射并更新数据代次。

**正式交付**　[负责人已确认 1.1 正式交付](decisions.md#p1-01-delivery)。本地合入、跳过 CI 和保留功能分支的授权见[合入记录](#p1-01-merge)。按[现行代码管理规范](../code-manage.md#合并顺序)，CI 不阻塞准入。

<a id="p1-02-tests"></a>

### 4.5　P1-02 准入复核和测试记录

2026-12-19，`feature/phase1-statistics-store`。本地目录 `target/p1-02/20261219T103644Z/`，构建产物不入库。

**交接复核**　[独立交接文档](../handover/phase1/P1-01.md)第 8 节保留提交当时的状态，后续以 [P1-00 验收](#p1-01-review)、[负责人确认](decisions.md#p1-01-delivery)和[合入记录](#p1-01-merge)为准。`develop` 与 `origin/develop` 均为 `10a6b77c239b`，包含 `97573d417558` 和 `d0d3d47affdd`。合入点与第二父提交的树一致，其后至起点只改文档。改前核对 1.1 的 15 份文件摘要和 T2 的 18 份 XML，均一致。旧 XML 已另存于本轮 `P1-01/`。

**T0**　使用[1.1 的 M、T、S、B、A 变量](implementation.md#p1-01-handoff)，在起点执行 `./mvnw -o -pl "core/trino-spi,$M" -Dtest="$T,$S,$B,$A" airstyle:check test -fae -B -ntp`。退出码 0，7 个模块成功。18 个类共 509 项，504 通过、0 失败、0 错误、5 个既有跳过，逐类计数与 1.1 T2 一致。见 `T0.log`、`T0.exit`、`T0-summary.json` 和 `T0/`。

**环境**　[D9、D12](decisions.md#p1-02-start) 已确认。首次拉取镜像时 Docker Hub 响应超时，重试成功。`docker image inspect postgres:18` 核对 arm64 和摘要 `sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579`，`docker run --rm --network none postgres:18 postgres --version` 返回 18.7（Debian 18.7-1.pgdg13+5）。此项仅核对镜像，不能代替真实发布测试。

<a id="p1-02-results"></a>

### 4.6　P1-02 步骤 1.2 实测 · 20261219T103644Z

**结论**　2026-12-20 本地 T03、七模块回归和主模块定向打包验证通过。代码截至 `4367b00c59df`，工作树与[准入轮次](#p1-02-tests)相同。本节保留首轮记录。P1-00 此后提出阻断问题，见 [P1-02-R01](#p1-02-r01)。

**运行条件**　Trino 485-SNAPSHOT、Temurin 25.0.4、Maven 3.9.16、Docker 29.10.1。测试连接实际返回 PostgreSQL 18.7 和 pgJDBC 42.7.15。使用上节的 arm64 镜像。每轮新建独立 Testcontainers 实例，在 `managed_stats` 一次部署 001，每例清空测试表，容器关闭即销毁。初始化及故障注入使用容器建库账号，读取反例切换为只有 schema 使用权和表查询权的 `stats_reader`。该角色不能取序号或发布。未连接业务 PostgreSQL。W、R、X 的范围来自受控映射及测试访问控制，不能代替后续 MySQL 真实授权验收。

**复现命令**　在仓库根执行。M、T、S、B、A 沿用[步骤 1.1 的变量](implementation.md#p1-01-handoff)。离线命令依赖已有 Maven 缓存。T03 仅需 Docker 和 PostgreSQL，跨模块回归还运行已有 MySQL 用例。

```bash
C=TestPostgresManagedStatisticsStore
./mvnw -o -pl core/trino-main -Dtest="$C" -Dincludes='**/*PostgresManagedStatisticsStore.java' airstyle:format test -B -ntp
./mvnw -o -pl "core/trino-spi,$M" -Dtest="$T,$S,$B,$A,$C" airstyle:check test -fae -B -ntp
./mvnw -o -pl core/trino-main -Dtest="$C" airstyle:check verify -B -ntp
```

#### 执行记录

下表轮次对应本机 `target/p1-02/20261219T103644Z/` 下的同名 `.log` 和 `.exit`。早期轮次按当时代码执行，累计用例不重复相加。方法、场景和预期见 [T03 映射](../P1-02.md#t03)。

| 轮次 | 退出码 | 结果及处置 |
| --- | --- | --- |
| `docs-prep`、`decisions` | 各 0 | `./mvnw -o -pl docs test -B -ntp`，验证准入和决策记录对应的文档模块 |
| `M04-red` → `M04` | 1 → 0 | 部署脚本缺失，初始化报错。增加 N05 后 2 项通过，提交 `b7113b5d7afd` |
| `M05-red` → `M05` | 1 → 0 | 新存储类尚不存在，测试编译失败。实现预留和事务发布后 3 项通过，提交 `e13963e65380` |
| `M06-red` → `M06` | 1 → 0 | 缺少分类和复核 API，测试编译失败。实现后 8 项通过，提交 `cf7bb6188d44` |
| `M07-red` → `M07` | 1 → 0 | 缺少读接口和快照类型，测试编译失败。实现后 13 项通过，但持锁读写分别耗时 1,002 和 5,003 毫秒，超出 D12 预算 |
| `D12-red`、`D12-repro` | 各 1 | 新测试引用了未命名的 lambda 参数，先修正测试编译。增加预算断言后 14 项中 `testLockTimeouts` 失败，锁等待为 1,005 和 5,003 毫秒 |
| `D12` | 0 | 保留原预算和断言，加入服务端语句超时与网络清理余量。14 项全过，锁等待为 907 和 4,522 毫秒。与 M07 一起提交 `4367b00c59df` |
| `T2` | 0 | 7 模块、19 类、523 项。518 通过、5 既有跳过、0 失败、0 错误。T03 14 项全过，持锁读写分别为 913 和 4,520 毫秒 |
| `verify` | 0 | 主模块定向 14 项通过，持锁读写分别为 909 和 4,523 毫秒。确认 JAR 含存储类与字节一致的 001 脚本。按当前构建配置，SpotBugs 与 PMD 未执行 |
| `docs-final` | 0 | `./mvnw -o -pl docs test -B -ntp` 通过。另对五份管理文档、代码清单和交接文档核对本地链接，862 处目标有效。14 个 T03 方法均与 Surefire 报告及源码对应 |

**T2 对照**　逐类比较 18 个基线类的测试方法、出现次数和跳过状态，均一致。跳过项为 `TestAnalyzer.testInWithNumericTypes` 及 `TestMySqlTableStatisticsMySql8Histograms` 的 `testNotAnalyzed`、`testAverageColumnLength`、`testMaterializedView`、`testPartitionedTable`。T2 新增一类 14 项。原始报告及摘要见 `T0/`、`T2/`、`T0-summary.json`、`T2-summary.json`、`comparison.json`。打包核对见 `package.txt`，本地证据完整性见 `SHA256SUMS`。

#### D12 时间与故障证据

单次操作通过单调时钟计算剩余预算。登录时使用当次剩余时间，服务端 `statement_timeout` 取开连接时剩余毫秒的九成。每个阻塞阶段重新设置网络超时，保留最多 25 毫秒用于错误传播和关闭连接。提交异常后的自动复核沿用剩余写预算。事后独立 `confirmBatch` 使用读预算。获取连接耗尽调用方 50 毫秒预算的测试验证了超时和关闭。

| 人工行数 | 预留代次（毫秒） | 发布（毫秒） | 读回（毫秒） |
| --- | ---: | ---: | ---: |
| 0 | 9.299 | 13.871 | 9.511 |
| 18,000 | 8.530 | 9.488 | 9.923 |
| 9,223,372,036,854,775,807 | 6.420 | 7.760 | 7.961 |

耗时来自 T2 的 `testRoundTrip`，每个值各一次本机单键调用，含连接。仅为保护值验证，不据此推断生产性能或确定 1.4 预算。

- **事务**　数据库触发器在写入后抛错，首写失败无记录，刷新失败保留旧行。提交前同步使用独立读连接，放行后再次查询。并发测试等待 `pg_locks` 确认竞争，覆盖旧批晚到和同批重试。
- **回执**　JDBC 代理在真实提交或回滚后抛异常，覆盖缺失、原版、旧版、新版及复核不可用。复核使用新连接，未分配新代次。模拟的是客户端丢失提交应答，未进行物理断网或数据库主备切换。
- **读取**　W、R 的键及返回值一致，异租户 X 和旧映射不命中。损坏批次不污染同次批读的合法键，已返回的快照不随刷新变化。空集未获取连接。此步未装配生产开关，完整业务查询关闭后库端零访问仍按 [I03](progress.md#issues) 跟踪。

<a id="p1-02-r01"></a>

### 4.7　P1-02-R01 批次 ID 校验整改 · 20261219T170817Z-R01

**原验收结论保留**　P1-00 对 `032a5cbb5573` 暂不通过。原有 `testMixedBatch` 将批次 ID 改成 `wrong`，只能覆盖前缀丢失。M06、M07 共用的 `Batch` 构造器允许代次正确但 UUID 非法的记录。此次只整改该缺陷，由 P1-00 复验。

**对照条件**　沿用[首轮 T2 环境与命令](#p1-02-results)，隔离 PostgreSQL 18.7、pgJDBC 42.7.15。2026-12-20 本机运行目录 `target/p1-02/20261219T170817Z-R01/`。先校验首轮 110 份证据摘要，再运行原 T03。仅改测试后执行 `red`，生产源码仍与 `032a5cbb5573` 一致。修复前后测试源码 SHA-256 相同，见 `red-source.sha256`、`fixed-source.sha256` 及 `tests-only.patch`。

| 用例 | 修复前在真实 PostgreSQL 上的观察 | 修复后 |
| --- | --- | --- |
| `testMixedBatchWithInvalidUuid(Path)` | 混合读取多返回了 `8:wrong` 对应的 18,000 行记录 | 只返回合法范围的零行快照 |
| `testConfirmBatchWithInvalidUuid` | 正常发布后只损坏 UUID，复核抛出 `SQLException: Conflicting statistics for the same generation` | 损坏前返回 `PUBLISHED`，损坏后返回 `UNKNOWN` |
| `testBatchIdFormat` | 直接构造 `7:wrong` 未抛出预期的参数异常 | 接受合法随机 UUID，拒绝错代、前导零、非法字符、缩写、错误版本或变体及附加内容 |
| `testDuplicateAndConflict` | 原例使用 `:other`，会被新的格式校验提前拦截 | 改用相同代次和另一个合法 UUID，仍断言业务冲突异常、载荷与发布时间不变 |

**复现**　`baseline` 使用 `./mvnw -o -pl core/trino-main -Dtest=TestPostgresManagedStatisticsStore airstyle:check test -B -ntp`。在单独的原提交检出中，仅引入修复提交对测试文件的改动即可复现 `red`。该轮只格式化测试文件。修复后 T03、T2 及定向 `verify` 依次对应[上节三条命令](#p1-02-results)。本地 `.log`、`.exit`、`*-summary.json` 和 XML 按轮次保存。

| 轮次 | 退出码 | 执行 | 通过 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `baseline` 改前原 T03 | 0 | 14 | 14 | 0 | 0 | 0 |
| `red` 仅改测试 | 1 | 17 | 14 | 2 | 1 | 0 |
| `T03` 修复后 | 0 | 17 | 17 | 0 | 0 | 0 |
| `T2` 七模块、19 类 | 0 | 526 | 521 | 0 | 0 | 5 |
| `verify` 主模块定向 | 0 | 17 | 17 | 0 | 0 | 0 |

**结果**　修复提交 `b937dce61be0bde8a12eae3d0669cf3d44d0da88`。对照首轮 523 项 Surefire 用例，逐类、逐方法比较次数和状态，原 518 项通过及 5 项跳过保持一致，仅新增上述 3 项通过。原测试只替换一个冲突输入，未删除或弱化断言。见 `comparison.json`、[源码与测试映射](../P1-02.md#r01)。定向 `verify` 生成的 JAR 中 `Batch` 与本轮编译产物一致，见 `package.txt`。本地证据清单见 `SHA256SUMS`。SpotBugs 与 PMD 按现有构建配置未执行。本次按整改通知不执行远端 CI。

**剩余边界**　格式校验无法证明 UUID 的生成来源或识别被替换成另一个合法 UUID 的数据。合法同代异批仍按冲突处理。未迁移或清理现存数据库记录。首次验收暂不通过，后续交付结论见[合入记录](#p1-02-merge)。

<a id="p1-02-merge"></a>

### 4.8　P1-02 步骤 1.2 本地合入 · 2026-12-28

**交付依据**　[负责人确认](decisions.md#p1-02-delivery) P1-00 已批准 P1-02 交付。[P1-02-R01](#p1-02-r01) 已关闭。该次合入仅覆盖 M04–M07 人工行数存储，后续批准见 [D11 与 1.3 启动记录](decisions.md#p1-03-start)。

**版本核对**　合并第一父提交为 `0b8d849b7df4`，第二父提交为 `58a455619da3`。按[交接命令](../handover/phase1/P1-02.md#commits)查询合并 SHA。重放前后 9 个提交逐一核对标题与变更路径，5 个代码提交的补丁相同。重放后文件树 `cf33ec590e01ed402b4c1bf1eb4a5aea1f4cbeb5` 与合并预演一致。合并时仅追加或修订 7 份交付与管理文档，保留 `develop` 的 D12 规划读取保护设计。

**本轮实测**　沿用[4.6 的 T2 和 verify 命令](#p1-02-results)。JDK 25、PostgreSQL 18.7、pgJDBC 42.7.15。两轮测试均使用真实隔离库。耗时取 `testLockTimeouts` 单次日志，仅核对读 1 秒、写 5 秒的保护值。

| 工作树及命令 | 结果 | 持锁读 / 写 |
| --- | --- | --- |
| 重放前 `7e6d3c4e3395`，七模块 T2 | 19 类 526 项，521 通过、0 失败、0 错误、5 既有跳过，包含 T03 全部 17 项 | 911 / 4514 ms |
| 重放后合并工作树，主模块定向 `verify` | T03 17 项全部通过，0 失败、0 错误、0 跳过。按构建配置未执行 SpotBugs 和 PMD | 912 / 4520 ms |

**证据边界**　T2 跳过方法与 4.6 记录一致。本次未执行远端 CI。4.6、4.7 的原始目录在本机未找到，旧轮次依据已提交的记录，未重新校验旧文件。新日志、退出码、XML、结果摘要和提交映射仅在本机保存，可在仓库根目录执行 `(cd target/p1-02/20261227T162929Z-merge && shasum -a 256 -c SHA256SUMS)`。其他工作树需重新执行测试。

<a id="p1-03-entry"></a>

### 4.9　P1-00 总体复核与 P1-03 原准入记录

本节保留原范围的实测证据。当前恢复开发还须满足[两项改造分步合入与重建条件](#iteration-check)。

**复核通过**　P1-01 和 P1-02 的交付点 `97573d417558`、`58a455619da3` 均为本地 `develop` 合入点 `368a4a0c39ac` 的祖先。两步分别有 11 个和 4 个代码、配置或测试文件与清单一致，P1-02 重放前后 5 个代码补丁一致。[P1-02-R01](#p1-02-r01) 保持关闭。

**前置回归**　P1-00 在 `58a455619da3` 重跑[第 4.6 节七模块 T2 命令](#p1-02-results)。该提交与 `368a4a0c39ac` 仅差 7 份文档。MySQL 8.0.41、PostgreSQL 18.7、pgJDBC 42.7.15。退出码 0，7 个模块、19 类 526 项，521 通过、5 既有跳过、0 失败、0 错误。T01、T02、T03 分别为 6、16、17 项，均通过。持锁读写单次为 914 和 4,515 毫秒，满足 D12 存储预算。

**证据与边界**　本机 `target/p1-00-review.Y040O3/` 的 `trees.txt`、`T2.log`、`T2.exit`、`summary.json` 记录版本、日志摘要及逐方法结果。与[合入轮次](#p1-02-merge)按类、方法、次数及状态对比一致。未执行远端 CI。这一轮只验证 M01–M07，不计作 1.3 的改前 T0、真实托管采集或关闭时零访问证据。

<a id="p1-01-iteration"></a>

### 4.10　P1-01 步骤 1.1 迭代 · 20261229T151655Z

**本地 T2 通过，P1-00 已独立复核。** 2026-12-29 至 12-30，`feature/phase1-statistics-scope` 从 `7263aabe2246` 到 `4fa80d9a0791`。T2 和额外的完整安全类分开记录。送审时无远端 CI 或本次豁免，后续批准见[合入记录](#scope-integration)。提交、方法、受控版本和未接通的路径见[本轮交接](../handover/phase1/P1-01-iteration.md)。

**环境**　Trino 485-SNAPSHOT、Temurin 25.0.4、Maven 3.9.16、macOS 26.7.3 arm64、Docker 29.10.1。MySQL 8.0.41 镜像 `mysql@sha256:bf577825b52ab281d6281fb281eabbfdc73507eda8f2c2745790251533ef0306`，PostgreSQL 18.7 镜像 `postgres@sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579`，PostgreSQL JDBC 42.7.15。仅使用隔离容器及测试表。

**证据位置**　仓库本地 `target/p1-01/20261229T151655Z/`。`start.txt` 记录准入快照。下表每个名称对应 `.cmd`、`.meta`、`.log`、`.exit` 和本轮复制的 XML。`summary.json` 按类及用例记录计数、跳过、失败和摘要。`SHA256SUMS` 用于核对。目录为构建产物，清理 target 前需保留。旧验收见[第 4.2 节](#p1-01-tests)。

| 轮次 | 退出码 | 证据与结论 |
| --- | --- | --- |
| `T0`、`T0-baseline` | 1、0 | 首次启动的 zsh 变量冲突造成模块列表为空。修正后 7 模块 19 类 526 项，521 通过、5 跳过。 |
| `red` | 1 | 原始基线上四个预期失败。无可信认证、会话凭据覆盖、同名不同实例和失效代次仍可得到旧键。两项来源场景使用真实 MySQL，代次为受控输入。保留 `red.patch`。 |
| `T1-spi`、`T1-jdbc` | 0、0 | 分别 17、156 项通过。早期 JDBC 与认证复跑有重叠，按各自命令、日志和类名归属，排除混入的其他 XML。 |
| `T1-auth`、`T1-auth-recheck`、`auth-control` | 1、1、1 | 前两轮各 45 项中 42 通过、3 错误。串行复跑仍出现。用 `git archive 7263aabe2246` 提取的基线复跑安全类，26 项中同样 23 通过、3 错误。 |
| `T1-auth-focus` | 0 | 26 项通过，包括直接认证链、会话复制、密码认证及真实查询会话。 |
| `T1-mysql`、`T1-mysql-2`、`T1-mysql-3` | 1、0、0 | 初次测试使用未直接声明的 Jackson 依赖，依赖检查阻止 MySQL 测试。改用 JDBC 已有测试编解码器，后两轮 20、22 项通过。 |
| `T1-key`、`T1-key-2`、`T1-resume` | 1、0、0 | 测试清单内账号宿主的百分号未转义，16 项及 T03 初始化报错。修正测试文本后两轮各 54 项通过。 |
| `T1-guard-red`、`T1-guard` | 1、0 | 先复现提供器子类动态取凭据和受保护句柄用普通连接读统计，15 项中 2 项失败。修复后 44 项中 40 通过、4 既有跳过，见 `guard-red.patch`。 |
| `T1-retry`、`T1-retry-2` | 0、0 | 分别 6、12 项通过。前者实际 TASK 重试成功，后者再覆盖换源拒绝、连接回收和撤权。 |
| `T2`、`T2-verify` | 0、0 | 8 模块、32 类，每轮 591 项中 586 通过、5 既有跳过，0 失败、0 错误。未累加。两次均通过 Airstyle，verify 各模块 Checkstyle 为零。 |
| `T2-security` | 1 | 单独完整复跑 `TestResourceSecurity`，26 项中 23 通过、3 错误，见下文。 |
| `guide`、`docs`、`docs-final` | 0、0、0 | 学习材料中的 5 个类共 35 项通过。文档模块检查通过，包括 84 个保留标识符及 Thrift IDL。 |

**基线对照**　原 19 类均执行。`TestManagedStatisticsScope` 从 14 例增至 16 例，`TestJdbcTableHandle` 从 2 例增至 3 例，其余原类数量不变。追加 13 类 62 项。5 个跳过与 T0 同名，同[原跳过说明](#prep-t0)，分别为数值拓宽、平均列长、分区、物化视图和 MySQL 自动统计。未据此认定原生 NDV 缺失。

**额外认证错误**　`testJwtWithJwkAuthenticator`、`testJwtAndOAuth2AuthenticatorsSeparation`、`testJwtWithRefreshTokensForOAuth2Enabled` 在读取本机测试 JWK 时失败。原始和当前日志中均出现服务端 `Deflater has been closed` 及客户端 EOF。已核对两轮错误方法完全一致，尚未定位底层原因。这三项不能计为通过，也未调整测试或认证配置绕开。P1-00 可先用下方安全类命令复核环境。

| 组别 | 方法与数据 | 本轮观察及边界 |
| --- | --- | --- |
| T01、T02、T03 | `TestMySqlManagedStatisticsMetadata` 6 项、`TestManagedStatisticsScope` 16 项、配置 2 项、真实 PostgreSQL 存储 17 项 | 原表绑定和直接投影、V1 隔离、W/R/X 的字节与缓存一致性、17 个原存储测试均通过。T03 使用受控对象版本，没有 002 控制表。 |
| T15 | `testControlledIdentities`、`testMappingCannotGrantAccess` | 两行冻结表 `scope_item`，W、R、X 原生计数 2、2、1。W/R 同键，R 维护被拒，X 过滤、掩码、缺列均拒用。实际文件访问控制配合测试认证证明，另用 Trino 测试访问控制分别撤 W 的 INSERT、单列读，改清单撤维护资格，均拒绝。 |
| T16 | `testDirectAuthentication`、`testSelfAssertion`、`testCredentialOverride`、`testUnknownProviderCannotClaimFixedCredentials`、`testReusedConnectionRoleDrift`、`testProxyAndUnknownIdentity` | 两段代理和返回同名、无证明、同名凭据配置、密码覆盖及未知提供器拒用。复用连接上真实执行 SET ROLE 检出角色变化。MySQL 代理字段异常是受控注入。 |
| T24、T27 | `testUnsafeReconnectAndCancellation`、`testDisconnectBeforeExecution`、`testSameNameDifferentServer`、`testProtectedStatisticsRequireVerifiedConnection` | 实际 MySQL 连接，关闭页源模拟取消，执行前断线、透明重连、错实例和复用拒绝均核对关闭或拒绝。错误实例不会准备扫描 SQL。未声称完整请求取消或跨库发布已验。 |
| T30 | `testProtectedPushdownAndRetry`、`testBindingAcrossRetries` | 先在页源层做投影、聚合、JSON 及新客户端重放。再用测试 catalog、文件系统 exchange、1 个 Coordinator 和 2 个 Worker，禁止 Coordinator 扫描。`T2-verify` 查询 `20261229_194503_00000_szpp3` 在已核验连接上注入一次故障，真实 TASK 换连接重试后 COUNT 为 2。查询 `20261229_194515_00001_szpp3` 在投影重试时切换至另一 MySQL 的同名同结构单行表，连接被拒绝并关闭。未注册正式过程，未发号。 |

**复跑**　先核实实测提交与模块依赖。原 T0 使用下列前 7 模块和前 19 类，T2 用全部模块和类。原始命令在运行目录，以下为等价分组，最后一条用于独立诊断既有错误。

```bash
M=core/trino-spi,core/trino-main,lib/trino-plugin-toolkit,plugin/trino-base-jdbc,plugin/trino-mysql,plugin/trino-lakehouse,testing/trino-tests
T=TestAnalyzer,TestTableScanStatsRule,TestQueryStateMachine,TestTracingMetadata,TestTracingConnectorMetadata,TestClassLoaderSafeWrappers,TestJdbcPlugin,TestJdbcTableHandle,TestCachingJdbcClient,TestMySqlPlugin,TestMySqlTableStatisticsMySql8Histograms,TestLakehouseMetadata,TestGetTableStatisticsOperations,TestColumnMetadata,TestConnectorViewDefinition,TestManagedStatisticsScope,TestManagedStatisticsConfig,TestMySqlManagedStatisticsMetadata,TestPostgresManagedStatisticsStore
A=TestSession,TestQuerySessionSupplier,TestHttpRequestSessionContextFactory,TestSessionPropertyDefaults,TestTestingTrinoClient,TestJdbcPageSource,TestJdbcPageSourceProvider,TestReusableConnectionFactory,TestExtraCredentialProvider,TestCredentialProvider,TestMySqlClient,TestMySqlManagedStatisticsIdentityVerifier,TestMySqlManagedStatisticsTaskRetry
./mvnw -o -pl "$M,testing/trino-testing" -Dtest="$T,$A" airstyle:check verify -fae -B -ntp
./mvnw -o -pl core/trino-main -Dtest=TestResourceSecurity test -fae -B -ntp
```

**交接复核**　运行目录内的 `audit.py` 检查了 9 份 Markdown 的 1,844 处本地链接和 36 段 Bash 语法，核对 22 个模块的 225 对双向映射及 49 条依赖。M08 中的 N07 只保留停用记录。另核对两轮 TASK 重试日志、测试报告和 4 组 K V2 独立编码结果。

<a id="p1-01-review-request"></a>

**P1-00 送审复核**　2026-12-30《P1-01-验收摘要》的快照为 `210b1d0f8cab`。请按[交接第 2 节](../handover/phase1/P1-01-iteration.md)确认从实测代码到本次送审尖端只有文档变化，再对照[34 个 Java 文件](../P1-01.md#iteration)检查改动范围。原运行目录的 `SHA256SUMS` 已核对 321 份文件，含 190 份 XML。归档中有多轮重复用例，执行数按 `summary.json` 的轮次分别读取。请在仓库根目录复核，保留原日志与退出码。

```bash
run=target/p1-01/20261229T151655Z
(cd "$run" && shasum -a 256 -c SHA256SUMS)
python3 "$run/audit.py"
```

`audit.py` 同时读取当前文档与本机同级学习手册。上文 1,844 处链接和 36 段 Bash 属于原快照。送审复查记录保存在 `target/p1-01/20261229T234405Z-review/`。文档模块测试、归档校验和 `audit.py` 均退出 0，更新后共检查 1,889 处本地链接、37 段 Bash。本次只改文档，沿用原 Java 实测结果。请分别比较 `auth-control` 与 `T2-security` 的错误方法、`T0-baseline` 与两轮 T2 的跳过方法，记录差异及验收意见。

**待验**　P1-02 实际签发并在事务内复核对象代次。P1-03 接入 M08/M21，取双开关、零库访问、DDL 和重新登记证据，再完成 M09–M11 表过程权限、采集与发布、取消清理和单批次重试。不能将这里的测试 catalog 替代[两轮联调](#sep-tests)。

<a id="scope-integration"></a>

### 4.11　P1-00 独立验收与 1.1 迭代合入 · 2026-12-30

**通过，负责人已确认。** 固定交付 SHA 为 `45b2255bfcb8331910d42e54a6d1390825917b5a`。基线 `7263aabe2246`，实测 `4fa80d9a0791`。核对 [34 个 Java 文件及提交](../P1-01.md#iteration)和后续两笔文档提交。实测后仅有 Markdown 变化。

**证据复核**　独立核验 321 份归档（含 190 份 XML），对照两轮 T2 的方法与结果，各 586 通过、5 个原有跳过，0 失败和错误。实际连接、撤权、TASK 重试换源拒绝与关闭符合本步范围。独立重算四组 K V2 均为 282 字节，与原始字节及断言一致。复核没有重跑数据库测试。双 Worker 环境证明重新建连，未证明任务一定跨节点迁移。

**保留 I07**　单跑完整安全类在对照与送审代码均为 23 通过、3 错误。对照目录的 4,368 份源码及构建文件与原基线一致。两轮同一组 JWK 获取错误不阻断本步，根因未定，不计入通过项。联合回归时另行复测。

**合入与交接**　本地 `develop` 的合入提交为 `d99a5a87a7960b05354ada93b20268c430e7178a`。第一父提交 `7263aabe2246`，第二父提交为固定交付，合入树与交付树一致。P1-02 原分支从 `58a455619da3` 快进至该合入点。保留本地备份 `backup/develop-20261230` 和 `backup/feature/phase1-statistics-store-20261230`。负责人批准[本次本地 CI 例外及 1.2 启动](decisions.md#scope-delivery)。未推送本次合入，不沿用至 1.2 交付。

<a id="store-iteration"></a>

### 4.12　P1-02 步骤 1.2 迭代 · 20261230T013804Z

**本地自验通过，申请 P1-00 独立验收。** [上游实测和批准](#scope-integration) → 本地 `develop` 及 merge-base `d99a5a87a796` → 分支文档交接 `8ac6047003ad` → [五笔独立增量](../P1-02.md#iteration) → 实测 `ee76884c14403eac98805b4100144486ba615a7f`。上游实测后仅有 Markdown 变化。运行前只获取指定 origin 的引用，远端 P1-01 仍为 `45b2255bfcb8`，远端 develop 为 `7263aabe2246`。本轮未推送、未合入、未执行 CI。交付和集成审批分别办理。

**环境与输入**　macOS 26.7.3 arm64，Temurin 25.0.4、Maven 3.9.16、Trino 485-SNAPSHOT、Docker 29.10.1，Testcontainers PostgreSQL 18.7，pgJDBC 42.7.15。镜像摘要 `postgres:18` 为 `sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579`，MySQL 8.0.41 和 Ryuk 摘要见 `env`。独立容器 owner 部署 001、002，另建受限数据库角色。测试清单 `cluster-1`、`mysql:normal:v1`、`tpch.item`，原列 `i_item_sk`、`i_manager_id` 均为 BIGINT。冻结窗口为测试时钟 2026-12-13 00:00–01:00 UTC，`version-1`、`load-1`、`source-1`、`mysql-reader@%`、角色 `NONE`。W 维护、R 同范围读取、X 跨租户。测试认证、授权控制器、实例 UUID、表变化、源端结果和人工行数均为夹具，K 经实际 M03 编码。T0/T2 另跑 P1-01 的 MySQL 容器、授权和 TASK 重试测试。存储测试不发业务 SQL，无 Trino queryId 或规划采用结论。

| 目录或操作 | 退出码 | 结果 |
| --- | --- | --- |
| `T0` | 0 | 干净起点，八模块 32 类 591 项，586 通过、5 跳过，含原存储 17 项 |
| `red`、`red.patch` | 1 | 仅追加三项测试，3 失败、0 错误。清理后旧批实际 `PUBLISHED`，模拟同名同结构重建读到 20，只有 001 时预留没有抛错。测试使用原受控对象版本 |
| `migration`、`M20`、`M22`、`races` | 均 0 | 依次 1、36、39、28 项通过。迁移回滚，登记与恢复，三项反例转绿，双向并发和故障注入。各轮有重复，不相加 |
| `T1` | 0 | 范围键 16、存储 28、迁移恢复 3，合计 47 项全过 |
| `T2` | 0 | 干净实测提交，八模块 33 类 605 项，600 通过、5 跳过，0 失败、0 错误。对比 T0 的类、方法、次数和状态无损失，新增 14 项均通过 |
| `verify` | 0 | 同提交定向 `airstyle:check verify`，两类 31 项全过，Checkstyle 通过。主 JAR 内两份 SQL 和五个关键 class 与本地文件一致，见 `jar.txt`。默认配置未跑 JaCoCo、SpotBugs 和 PMD |
| `restart.sh`、`restart.log`、`restart.exit` | 0 | 单独的无网络 PostgreSQL 18 容器，以 SQL 夹具写两行，实际重启 PostgreSQL。启动时间变化，`INVALIDATING`、`QUARANTINED` 的 ID、操作、代次相同，活动行 0，序列从 1 继续至 2 |
| `docs`、`audit.py` | 均 0 | 文档模块核实 84 个保留标识符及 Thrift IDL。9 份 Markdown、1,967 处本地链接、31 段 Bash 语法、22 个模块的 225 组双向映射及 49 条依赖通过校验 |

**五项跳过**　与[原源码原因](#prep-t0)一致。`TestAnalyzer.testInWithNumericTypes` 数值拓宽禁用。`TestMySqlTableStatisticsMySql8Histograms` 的 `testAverageColumnLength` 未报告列长、`testPartitionedTable` 未实现、`testMaterializedView` 原用例主动中止且未注明原因、`testNotAnalyzed` 因 MySQL 自动统计中止。P1-01 的 I07 三项 JWK 错误属于另跑的安全类，不计入上述结果，按第 4.11 节保留给联合回归。

**实测方法**　详见[存储测试](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)和[恢复测试](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java)。T20 记录用对象 UUID、代次、原始批次、操作 UUID 和 PostgreSQL PID 追溯。分支独立实测覆盖以下存储断言。

| 范围 | 方法和观测 |
| --- | --- |
| T03、R01 | 原 17 项包含零、18,000、最大长整数、时间精度、同代冲突、乱序、回滚及损坏 UUID。`testMigrationAndRollback` 验旧记录隔离、缺 002 禁发号和隔离回退。`testLimitedWriter` 验受限发布，`testDamagedAssociation` 验错误代次关联不更新、不命中，其他合法零可读 |
| T17、T20-4 | `testSameNameRecreated` 注销再登记同一结构，原对象 ID 保留但代次更大。旧键预留不耗号，旧批不覆盖新零值 |
| T18、T19 | `testAffectedAliasesAndStableOrder` 逆序给出目标和别名，库内按 UUID 排序。覆盖旧名和目标、原名重新核验、部分完成回滚、schema 和 catalog 范围与未波及对象。列变更按整表失效处理，未执行真实 ALTER |
| T20-1、2、5、6 | `testLateInsertAfterCleanup` 两个租户、已发布和迟到批次。分两轮每轮清一行，第三轮为 0。失效后无回插，先前快照不变，新读事务无旧命中。`testControlMissing` 缺控制行不登记、不发号、不写入，复核未知 |
| T20-3 | `testPublishRacesInvalidation` 以提交屏障、第三连接的 `pg_locks` 和 `pg_blocking_pids` 证明真实阻塞。T2 发布先锁 198 → 200，提交成功后失效。失效先锁 211 → 213，发布为 `INVALIDATED`。两轮新读者均无旧命中，且在模拟源端执行前无其他客户端连接 |
| T20-7、T21 | `testFailedDdl` 在真实提交或回滚后注入丢回执，均返回 `Blocked`，模拟源端调用数为零。最终登记回滚时仍隔离。`testControlLockDeadline` 同时阻塞预留与失效，序列不变、控制状态无半成品 |
| T26 | `testLostAcknowledgement` 按独立请求覆盖各结果，旧连接关闭后在新连接设置默认只读。T2 写入余量从 4,999 毫秒降至 4,983–4,998 毫秒。`testConfirmationUnavailable` 复核故障后只读复查。`testUnknownDuringChange` 提交后换代只返回失效，原值物理存在但不可用，不补发 |
| T20-8、T27、T29 | `testSwitchSource` 换实例拒绝旧测量。`testReenableAfterDdl` 管理员从 load-1 切到 load-2，注销并重新登记前拒用。双开关与关闭期间库端零访问仍须联调 |
| T28 | `testRecoveryAfterRestart` 丢弃进程内引用、重建管理器并重新查询，先隔离后核实，旧通知和错操作不能恢复。数据库重启另见 `restart.log`。未重启实际 Trino 集群 |

**时限与释放**　定向 verify 的 `testLockTimeouts` 读 906 毫秒、写 4,513 毫秒，控制锁下预留 4,509 毫秒、失效 4,508 毫秒。成功、失效、故障和控制锁超时后由独立连接观察 `pg_stat_activity`，除观察者外客户端为 0。`testConnectionAcquisitionUsesReadBudget` 另验证短时限耗尽后连接关闭。上述均为本机单次保护验证，不是查询性能指标或故障切换保证。

**复核入口**　目录 `target/p1-02/20261230T013804Z/` 为本机产物，不进入 Git。每轮 `cmd`、`meta`、`exit`、`log` 和本轮新生成的 Surefire XML 分别保存参数、提交和工作区、退出码、实际日志和方法结果。`summary.txt`、`methods.json` 逐轮核对，`upstream.txt` 包含上游归档与 K 样例校验，`SHA256SUMS` 校验本轮材料。以下从仓库根运行。历史反例补丁仅供审查，不应用到交付分支。

```bash
run=target/p1-02/20261230T013804Z
(cd "$run" && shasum -a 256 -c SHA256SUMS)
for stage in T0 red T1 T2 verify; do cat "$run/$stage/cmd"; echo; done
cat "$run/summary.txt"
python3 "$run/audit.py"
./mvnw -o -pl core/trino-main -Dtest=TestPostgresManagedStatisticsStore,TestManagedStatisticsRecovery airstyle:check verify -B -ntp
```

**准入边界**　[本次交接](../handover/phase1/P1-02-iteration.md)未包含 M21 实际调用、M11 取消与 15 分钟限额、1.4 规划快照或 NDV。联合回归和 P1-03 两轮 T2 均须另行执行。

<a id="p1-02-r02"></a>

### 4.13　P1-02-R02 控制行解码与登记回执 · 20261230T021334Z-R02

**申请独立复验，阻断项尚未关闭。** P1-00 在[首次送审](#store-iteration)后用内存 JDBC 结果集发现控制行纯空白会使四个存储入口抛出 `IllegalArgumentException`。本次按方案 A 先在 PostgreSQL 复现，再修改 [N19 和存储测试](../P1-02.md#r02)。P1-02-R01 保持关闭。

**基线与环境**　原分支 `feature/phase1-statistics-store`，原实测 `ee76884c14403eac98805b4100144486ba615a7f` 到首次送审 `9be0705ab1e6659137c13a7247f0b06e3fae8a99` 仅六份文档。本轮 T0 以该送审提交为准。只从指定 origin 获取引用，P1-01 仍为 `45b2255bfcb8`。本地 `develop` 及共同基线 `d99a5a87a7960b05354ada93b20268c430e7178a` 未动。修复及干净实测提交 `a533cc8e3562a9c52d1265fbd71fac4bd399bc88`，之后仅更新交接文档。环境和镜像摘要见 `env`，与第 4.12 节一致。独立容器实际运行 PostgreSQL 18.7、pgJDBC 42.7.15，owner 原样执行 001、002。测试用同一受控绑定经 M03 构造 `tpch.item` 和 `tpch.other` 两个独立对象的 K。权限、时钟、对象名和行数为夹具。数据库读写、事务、锁和独立连接观测均真实，损坏更新和提交边界异常为测试注入。未执行源端 DDL。

| 轮次 | 退出码 | 结果 |
| --- | --- | --- |
| `T0` | 0 | 八模块 33 类 605 项，600 通过，5 既有跳过。命令、用例与上次 T2 一致 |
| `red` | 1 | 测试编译失败，`SQLException` 同时匹配 AssertJ 的异常与可迭代重载。改为断言消息，未运行用例，不能作为复现 |
| `red-db` | 1 | 生产代码仍是原版。11 项中 4 通过、1 失败、6 错误、0 跳过。`red-db.patch` 只改测试 |
| `T1` | 0 | 修复后 59 项全过。存储 40、迁移与恢复 3、范围键 16。补充损坏在办记录的恢复边界 |
| `T2` | 0 | 八模块 33 类 617 项，612 通过、5 既有跳过，0 失败、0 错误。原 605 项按类、方法、参数序号、次数和状态逐项一致，新增 12 项通过 |
| `verify` | 0 | 存储定向 `airstyle:check verify`，两类 43 项全过，Checkstyle 0 违规。`jar.log` 核对 JAR 中两份 SQL 和五个关键 class。默认配置跳过 JaCoCo、SpotBugs 和 PMD |
| `docs`、`audit.py` | 均 0 | 文档模块核对 84 个保留标识符及 Thrift IDL。9 份 Markdown 共 2,000 处本地链接、32 段 Bash，22 个模块、88 个标识符、225 组双向映射、49 条依赖通过检查 |

**修复前后**　`object_state` 的非空检查允许只含空白的字符串。原版读取活动行时直接构造 `SourceObject`，与 `isBlank()` 校验冲突。修复只在对象构造边界处理非法值，JDBC 取值异常继续按原通路处理，版本校验和 D12 时限未放宽。

| 方法与参数 | 首次真实数据库结果 | 修复后在 T1、T2 和 verify 的结果 |
| --- | --- | --- |
| `testUnverifiableControl` 第 1–5 组 | 损坏前两键均命中。非空来源版本不匹配和空白 `data_epoch` 两组已有正确结果。`source_version` 单空格、`cluster_id` 制表符、`remote_table` 单空格均在混合批读抛 `Incomplete object` | 五组均只保留第二对象原有零行快照。原 18,000 行复核和预留好的 42 行发布均为 `UNKNOWN`。新预留抛含 `UNKNOWN` 的 `SQLException`。独立连接查原值未变、序列未前进。T2 第 2 组原批代次 38，已预留 39，拒绝后仍为 39 |
| `testReserveWithMalformedControl`、`testInsertWithMalformedControl` | 预留异常类型错误，首次写入抛未检查异常 | 预留拒绝且不耗号。发布返回 `UNKNOWN`，独立查询无新行 |
| `testLostReceiptWithMalformedControl` | 先提交、定向损坏、再丢回执。自动 `confirmBatch` 逸出异常 | 自动及显式复核均为 `UNKNOWN`，实际批次和代次未变。旧连接先关闭，新连接只读。T2 记录预算 4,999 → 4,994 毫秒，仅打开两条存储连接 |
| `testMalformedControlBlocksChange`、`testMalformedPendingControl` | 失效前解码异常逸出。在办场景于修复后补测 | 失效被 `Blocked` 拒绝。选中损坏行时枚举及完成抛 SQL 异常，仅还原测试损坏字段后原操作仍在办 |
| `testLostFinalRegistrationReceipt` 两组 | 两组已可区分，保留为回归对照 | 同一异常下，独立观测已提交为 `ACTIVE / 2 / NULL`，已回滚为 `INVALIDATING / 2 / 原操作 ID`。两组旧键均不可读，复核为 `INVALIDATED`。仅在办组经隔离、核实后恢复，迟到通知被拒。见[处理顺序](../handover/phase1/P1-02-iteration.md#receipt) |

**复查范围**　原 T03、R01 全保留。同代合法冲突、旧代 `SUPERSEDED`、缺行、零与受限角色均复跑。T17–T21 覆盖重建、别名、范围、清理后迟到、失效与发布的双向屏障及登记异常。T2 中发布先取得锁时 PostgreSQL PID 256 阻塞 257，发布成功后失效。失效先取得锁时 269 阻塞 271，发布返回 `INVALIDATED`。T26–T29 复跑原测量只读复核、换源、管理器重建、迟到通知与重新启用。定向 verify 中锁等待读 910 毫秒、写 4,519 毫秒，控制锁下预留 4,511 毫秒、失效 4,510 毫秒。独立 `pg_stat_activity` 观察者确认每个新增场景结束后其他客户端为 0。本轮未重启实际集群，原数据库重启证据仍在第 4.12 节。

**对照与遗留**　`compare.py` 直接读取两轮 XML，`comparison.tsv` 单列新增项。5 个跳过的方法与原因沿用[第 4.12 节](#store-iteration)的逐项说明，无新增跳过。I07 的三项 JWK 基线错误留给联合回归。M21 真实 DDL、M11 调度与限时记录、规划和 NDV 不在本轮。未执行远端 CI，无新增例外，未合入或启动 1.3。

**复查入口**　`target/p1-02/20261230T021334Z-R02/` 为本地归档。各 Maven 轮次保留 `cmd`、`meta`、`exit`、`log` 和当轮生成的 XML。`delivery.txt` 给出最终送审 SHA 和差异。命令从仓库根执行，补丁用于核对，勿在交付分支重放。

```bash
run=target/p1-02/20261230T021334Z-R02
(cd "$run" && shasum -a 256 -c SHA256SUMS)
cat "$run/delivery.txt" "$run/compare.log" "$run/audit.log"
for stage in T0 red red-db T1 T2 verify docs; do cat "$run/$stage/cmd"; echo; done
grep -E 'R02 |T20-3 |T26 initial|PostgreSQL observer' "$run/T2/log"
```

<a id="final"></a>

## 5　P1-06 独立验收清单

从阶段起点和最终集成提交的实际差异出发，独立复跑规定的回归和端到端验证。逐项关联运行号、原始证据与结论。下表为标准，当前实测状态见[证据索引](#results)。

| 编号 | 通过条件 |
| --- | --- |
| A01 | 5 个步骤、22 个模块及原模块增量完成。两项改造独立验收、按序合入、联合回归、P1-03 重建起点、两轮 T2 和各步交付可追溯 |
| A02 | 总体需求、设计和 D1–D26 的现行决策及替代关系与实际实现一致 |
| A03 | W 在真实 MySQL 表上采集并成功发布，行数与同一数据的 `COUNT(*)` 一致 |
| A04 | 行数和 NDV 同版，读者无部分版本，重新仅采行数不残留旧 NDV |
| A05 | 采集前有真实原生 NDV 缺项证据 |
| A06 | 发布后首条独立 TASK 业务查询的 `queryId` 可追到扫描消费、来源、版本与估计 |
| A07 | 原生已知值和合法零保留，下推关系与预计算边界正确 |
| A08 | R 可使用合格版本，X、过期映射及代理、凭据覆盖及无法证明等价的身份拒用 |
| A09 | 各身份结果与其原生对照按行多重集一致，含空值与重复行 |
| A10 | 异常、超时、取消、重试、乱序及回执不明符合 [D11 确认语义](#d11-tests)，无查询资源残留。复核[查询级预算、回退和规划耗时证据](#planning-reads) |
| A11 | 任一层关闭后该范围原生行为保持，独立统计库访问次数为零 |
| A12 | 定向、集成、相关回归及端到端测试具备独立验证证据，跳过项有说明 |
| A13 | Git 差异、实际类与方法、M 编号、附录映射、提交和证据可双向核对 |
| A14 | SPI、第三方依赖、配置与升级影响已独立审查 |
| A15 | 管理文档、审批、遗留问题及最终验收结论完整 |
| A16 | 临时过程参数、真实 SQL、两列输出、无参数拒绝和原生兼容均有证据。不得把后续全列能力计入阶段 1 |
| A17 | DDL 支持矩阵、同名重建、迟到发布、旧值清理、隔离恢复及 T20 八种时序通过 |
| A18 | 实际 JDBC 连接、凭据覆盖、代理拒绝、重试、角色和来源变化有可复核证据 |
| A19 | 双层开关四种组合、再启用、其他 JDBC、普通查询和表过程兼容性通过 |
| A20 | [SEP 已证实能力和未证实事项](decisions.md#sep-evidence)与项目实验规则分别可追溯。未经实测不得声称产品内部实现相同 |

问题记录需含复现步骤、源码位置、影响和证据，由 P1-00 协调修复。修复后复测 受影响模块及其后继，保留原失败记录。最终结论由负责人确认，发布另行审批。
