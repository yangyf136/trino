# 源码附录｜从编号定位改动

[阶段 1 目录](README.md)　·　记录对象、方法与文件路径。N/C/R 沿用设计编号，实际落地范围以分轮文件清单为准。

行号对应整理基线，重定位以类名和方法签名为准。测试方法统一放在[测试目录](acceptance.md#tests)。后续变更按 [1.1](implementation.md#joint-scope)、[1.2](implementation.md#joint-store)、[1.3](implementation.md#first) 工作包登记，交付时再追加实际文件差异。

| 路径前缀 | 仓库根目录下的路径 |
| --- | --- |
| `G/` | `core/trino-main/src/main/java/io/trino/` |
| `S/` | `core/trino-spi/src/main/java/io/trino/spi/` |
| `J/` | `plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/` |
| `Y/` | `plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/` |
| `GT/` | `core/trino-main/src/test/java/io/trino/` |
| `YT/` | `plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/` |

<a id="new"></a>
## 新增对象 N

| 编号 | 拟新增位置 | 类、函数或对象 | 责任与核对要点 |
| --- | --- | --- | --- |
| <a id="n01"></a>**N01** | `S/connector/ManagedStatisticsTarget.java` | `ManagedStatisticsTarget`，内部列描述 `ColumnBinding` | SPI 值对象，携带逻辑名、远端名分量、整表范围和原列与当前句柄的绑定。只给协调端使用，核心不导入 MySQL 类 |
| <a id="n02"></a>**N02** | `Y/MySqlMetadata.java` | `getManagedStatisticsTarget、getManagedStatisticsBinding、describe、baseColumnNames` | 1.1 已交付。本轮已接 C23 核实绑定，M08 再接 `getTableHandleForExecute`，拒绝不合格关系 |
| <a id="n03"></a>**N03** | `G/managedstats/ManagedStatisticsScope.java` | `load`、`resolve`、`keyFor`，内部 `Scope`、`ScopeKey` | 加载管理员清单，完成身份、策略、对象和版本比对，统一构造 K。用拒用原因区分缺映射、失效和来源不可信。本轮先验证可信绑定，再用调用方提供的 ObjectVersion 生成 K V2。M20 从控制表取得版本，ScopeKey 在包内保留版本、别名和数据代次供 M22 核验 |
| <a id="n04"></a>**N04** | `G/managedstats/ManagedStatisticsConfig.java` | 1.1 已实现 `setEnabled`、`setClusterId`、`setScopeFile`，后续增加 `setReadEnabled`、`setJdbcUrl`、`setReadTimeout`、`setWriteTimeout`、`setDiagnosticsEnabled` | 托管总开关、读取及诊断开关默认关。绑定映射路径、独立库、预算。凭据引用环境密钥。仅部署到 coordinator，参数名为提议 |
| <a id="n05"></a>**N05** | [001-row-count.sql](../../core/trino-main/src/main/resources/managedstats/001-row-count.sql)（1.2 已实现），`003-column-ndv.sql` 留给 1.5 | `managed_stats.collection_generation`、`managed_stats.current_table_stats` | 001 定义序列、键与行数约束，002 见 N18，003 仅追加列组和全有或全空约束。由维护人部署，字段见[存储模型](design-v1.md#publication) |
| <a id="n06"></a>**N06** | [PostgresManagedStatisticsStore.java](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java) | `reserveBatch`、`publish`、`readPublished`、`confirmBatch`，内部 `Batch`、`Measurement`、`Snapshot`、`PublishResult`、`Deadline`、`ConnectionFactory` | 预留绑定来源、对象和有效代次，N19 持锁核实后事务 UPSERT、按键批读、提交不明回查。`Batch` 拒绝代次不匹配及非标准随机 UUID，`decode` 过滤无效行，`confirmBatch` 对无效行返回 `UNKNOWN`。对象已确认失效返回 `INVALIDATED`。读写资源和时限分离。1.5 扩展载荷，不增加第二条独立发布路径 |
| <a id="n07"></a>**N07** | 原 `J/JdbcAnalyzePropertiesProvider.java` | 已取消拟议接口 | D13 替代 D2，不实现旧属性入口。见 [N12](#n12)、[C12](#c12) |
| <a id="n08"></a>**N08** | `Y/MySqlMetadataFactory.java` | `create(JdbcClient)` | 保留原工厂计划，装配 N02 和事务缓存、监听器。原 `MySqlAnalyzeProperties` 不再实施 |
| <a id="n09"></a>**N09** | `G/managedstats/ManagedStatisticsManager.java` | `registerTarget`、`begin`、`stage`、`takePending`、`prepare`、`lookup`、`recordScan`、`cleanup` | 维护查询级截止时刻、一次性移交和按键去重的预取快照。向 N06 传递剩余时间，记录读库等待与回退。用查询内短标识关联原始关系、选源与消费，结束释放。避免暴露原始权限键 |
| <a id="n10"></a>**N10** | `G/managedstats/PendingStatisticsPublication.java` | `fromComputedStatistics`、`publishAsync` | 校验并复制单份聚合值，冻结 K、代次、批次与采集时间。M11 在原事务提交成功后异步发布，受写预算约束。保留原 `Measurement` 供复核 |
| <a id="n11"></a>**N11** | `G/managedstats/ManagedStatisticsMerger.java` | `merge`、`isConsistent`，内部 `Decision`、`MergeResult` | 按表及列逐字段补缺，保留原始组供回退，输出有效统计及来源。纯函数不访问数据库 |
| <a id="n12"></a>**N12** | `Y/MySqlCollectStatisticsProcedure.java` | `TableProcedureMetadata、参数声明及解码` | MySQL 专用过程，区分临时方式和正式语义 |
| <a id="n13"></a>**N13** | `Y/MySqlCollectStatisticsHandle.java` | `ConnectorTableExecuteHandle 实现` | 固定目标、指标与列绑定，不携带秘密 |
| <a id="n14"></a>**N14** | `Y/MySqlManagedStatisticsConfig.java` | `isEnabled、setEnabled` | catalog 本地开关，独立于 N04，默认关 |
| <a id="n15"></a>**N15** | `S/connector/ManagedStatisticsBinding.java` | `ManagedStatisticsBinding` | 最小可选可信描述，身份及来源版本、对象、受保护执行约束。已与 C23 同步 |
| <a id="n16"></a>**N16** | `Y/MySqlManagedStatisticsIdentityVerifier.java` | `create、openVerifiedConnection、verifyConnection、verifyIdentity` | 固定身份模式，实际连接执行前核验与安全失败 |
| <a id="n17"></a>**N17** | [ManagedStatisticsObjectManager.java](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsObjectManager.java) | `register`、`resolve`、`beginChange`、`completeChange`、`quarantine`、`pendingChanges`、`reconcile`、`cleanInvalidated` | 受影响范围、操作标识、对象换代、重启恢复 |
| <a id="n18"></a>**N18** | [002-object-lifecycle.sql](../../core/trino-main/src/main/resources/managedstats/002-object-lifecycle.sql) | `managed_stats.object_state` | 控制表、唯一标识、范围检索、当前表关联及旧键隔离。保留 001 |
| <a id="n19"></a>**N19** | [PostgresManagedStatisticsObjectStore.java](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsObjectStore.java) | `resolve`、`invalidate`、`finish`、`lockAndVerify`、`validity`、`change` | `decodeVersion` 隔离非法对象，控制操作以 `requireVersion` 核实整组。发布校验必须使用 N06 的同一连接、事务和截止时刻 |
| <a id="n20"></a>**N20** | `G/managedstats/ManagedStatisticsLifecycleController.java` | `initialize、beginObservation、confirmActivation、finishActivation、beginDdl、finishDdl、recover、close` | 单一控制器承接原拟处理器及 P/F/O、B+、S1 |
| <a id="n21"></a>**N21** | `G/sql/planner/plan/StatisticsWriterNode.java` | `托管 WriteStatisticsTarget 子类型` | 区别原生统计目标，保留分片、序列化和匿名化能力 |
| <a id="n22"></a>**N22** | `G/managedstats/PendingStatisticsPublication.java` | `未确认记录及限额管理` | 仅持有必要原测量，限时只读复核，不延长在线预算 |
| <a id="n23"></a>**N23** | [VerifiedAuthentication.java](../../core/trino-main/src/main/java/io/trino/server/security/VerifiedAuthentication.java) | `recordAuthentication、fromRequest、matches` | 仅由可信认证器成功后的请求属性提供来源，不能从 HTTP 头、principal 或用户字符串恢复 |
| <a id="n24"></a>**N24** | `G/managedstats` 对象范围描述及核实结果 | 物理分量、完整别名、版本、覆盖判断 | 计划新增，独立于用户 Scope |
| <a id="n25"></a>**N25** | `G/managedstats` 快照、登记及终态证据类型 | 预期原组、目标终态、`FinalizationResult` | 计划新增，不增加控制表 |
| <a id="n26"></a>**N26** | 核心 `DdlStatisticsOutcome` | 无提示或脱敏待核实结果 | 计划新增，Task 转换，保留原生状态机 |

<a id="changes"></a>
## 修改位置 C

| 编号 | 基线文件 | 具体位置与拟议增量 | 责任与核对要点 |
| --- | --- | --- | --- |
| <a id="c01"></a>**C01** | [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L468) | 已新增默认方法 `getManagedStatisticsTarget(ConnectorSession, ConnectorTableHandle)` | 返回 `Optional<ManagedStatisticsTarget>`，默认空。描述关系不读取统计库，不改变现有 `getTableStatistics` 的原生职责 |
| <a id="c02"></a>**C02** | [TracingConnectorMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingConnectorMetadata.java#L357)、[ClassLoaderSafeConnectorMetadata.java](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/classloader/ClassLoaderSafeConnectorMetadata.java#L379)、[LakehouseMetadata.java](../../plugin/trino-lakehouse/src/main/java/io/trino/plugin/lakehouse/LakehouseMetadata.java#L366) | 已转发 `getManagedStatisticsTarget` 和 `getManagedStatisticsBinding` | 分别保留 tracing、正确的插件类加载器和 Lakehouse 句柄路由。Lakehouse 所属 connector 在本期默认返回空。不得为通过反射测试简单排除新方法 |
| <a id="c03"></a>**C03** | [core/trino-main/pom.xml](../../core/trino-main/pom.xml#L381)、[plugin/trino-mysql/pom.xml](../../plugin/trino-mysql/pom.xml#L234) | 主模块 1.2 已增加 `org.postgresql:postgresql` 运行依赖，MySQL 集成测试按 T05/T10 增加 `testcontainers-postgresql` 测试依赖 | 沿用[根 POM 管理的驱动](../../pom.xml#L2153)。复用[主模块测试容器](../../core/trino-main/pom.xml#L518)。不得给 MySQL 生产插件增加统计库连接职责 |
| <a id="c04"></a>**C04** | [JdbcModule.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L63) | `setup` | 增加表过程默认空集合，沿用可选 MetadataFactory，不修改其他 JDBC 的 ANALYZE |
| <a id="c05"></a>**C05** | [MySqlClientModule.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClientModule.java#L48) | `setup、createConnectionFactory` | 按 catalog 启用 N08、N12、N14，核对 N16 的连接作用域和自动重连 |
| <a id="c06"></a>**C06** | [MetadataManager.java](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L333) | `getTableHandleForExecute、getTableStatistics、cleanupQuery` | 取可信描述、协调授权、暂存和查询内选源。保留原生统计采集路径。DDL 见 C20 |
| <a id="c07"></a>**C07** | [Metadata.java](../../core/trino-main/src/main/java/io/trino/metadata/Metadata.java#L190)、[TracingMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingMetadata.java#L348)、[AbstractMockMetadata.java](../../core/trino-main/src/test/java/io/trino/metadata/AbstractMockMetadata.java#L251) | 新增 `prepareManagedStatistics`、`takePendingStatisticsPublication`、`recordManagedStatisticsScan` | 批量登记并预取、清理前一次性提取待发布值、记录扫描消费。同步更新引擎 tracing 委托及测试替身。无托管上下文时分别为空操作、无待发布对象、无记录 |
| <a id="c08"></a>**C08** | [QueryStateMachine.java](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1257) | `transitionToFinishing` 及其提交成功、失败回调，核对 `transitionToFinishedIfReady`、[`transitionToCanceled`](../../core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java#L1321)、`transitionToFailed` | 清理前一次移交，原事务成功后衔接发布 future。按 [D11](design-v1.md#publication) 控制发布开始与完成，保留取消状态和首个失败原因。非托管查询保持现有提交路径 |
| <a id="c09"></a>**C09** | [ServerMainModule.java](../../core/trino-main/src/main/java/io/trino/server/ServerMainModule.java#L201)、[PlanTester.java](../../core/trino-main/src/main/java/io/trino/testing/PlanTester.java#L408)、[TestingMetadataManager.java](../../core/trino-main/src/test/java/io/trino/metadata/TestingMetadataManager.java#L109) | `setup`、`PlanTester` 构造函数、`TestingMetadataManager.Builder.build` | 注册可选协调器依赖和配置，只有启用的 coordinator 建立统计库访问与受管执行器，worker 及默认测试用空实现。更新直接构造 `MetadataManager` 的两个位置 |
| <a id="c10"></a>**C10** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L256) | `plan(Analysis, Stage, boolean)` | 在首次成本估计前按 [Analysis.getTables](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L683) 取得授权完成的基础表，调用 C07，区分维护和查询。重复规划只取已固定的上下文 |
| <a id="c11"></a>**C11** | [TableScanStatsRule.java](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L55)、[StatsCalculatorModule.java](../../core/trino-main/src/main/java/io/trino/cost/StatsCalculatorModule.java#L62) | `TableScanStatsRule` 构造函数、`doCalculate`、`StatsRulesProvider.get` | 用规则工厂已有的 `Metadata` 传入 C07 的诊断入口。标注预计算与实际统计输入，关联查询、节点和关系。保留原短路顺序及数值算法，不新增统计库请求 |
| <a id="c12"></a>**C12** | [JdbcConnector.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcConnector.java#L59) | 构造函数、拟覆写 `getTableProcedures` | 可选集合，保留普通 CALL 注册 |
| <a id="c13"></a>**C13** | [StatementAnalyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L1186) | `visitTableExecute、analyzeTableExecute` | 保留原生授权，追加托管资格与过滤限制 |
| <a id="c14"></a>**C14** | [Analysis.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analysis.java#L367) | `表过程分析结果` | 区分普通过程与已验证的托管采集描述 |
| <a id="c15"></a>**C15** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L1045) | `createTableExecutePlan、createAnalyzePlan` | 提取统计聚合构造与两列过程结果投影 |
| <a id="c16"></a>**C16** | [StatisticsWriterNode.java](../../core/trino-main/src/main/java/io/trino/sql/planner/plan/StatisticsWriterNode.java#L117) | `WriteStatisticsTarget 子类型声明` | 注册 N21，验证替换子节点及序列化 |
| <a id="c17"></a>**C17** | [BeginTableWrite.java](../../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/BeginTableWrite.java#L152) | `visitStatisticsWriterNode` | 托管目标只转换描述，不发号、不调用原生采集 begin |
| <a id="c18"></a>**C18** | [LocalExecutionPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LocalExecutionPlanner.java#L3433) | `visitStatisticsWriterNode` | 绑定托管暂存回调，保留原生 finish |
| <a id="c19"></a>**C19** | [SqlQueryExecution.java](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L439) | `start、终态监听` | 实际调度前复核和预留，失败或取消清理 |
| <a id="c20"></a>**C20** | [MetadataManager.java](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L887) | `dropCatalog、dropSchema、dropTable、renameTable、dropColumn、renameColumn 等` | 受管变更对接 N20，校验支持边界、目标范围及失败顺序 |
| <a id="c21"></a>**C21** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L39) | `构造、序列化与派生句柄` | JdbcTableHandle 保留 requiredSource，DefaultJdbcMetadata 在聚合及投影等派生路径上传递约束，拒绝 Join 下推 |
| <a id="c22"></a>**C22** | [JdbcPageSource.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java#L114) | `实际读取连接取得点` | 在 BaseJdbcClient.getConnection 和 prepareQuery 转到 MySqlClient.openVerifiedConnection。原生统计读取也核验受保护句柄。ExtraCredentialProvider.fixedCredentials 过滤非固定提供器。页源既有取连接点未改 |
| <a id="c23"></a>**C23** | [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java#L468) | `新增可选 getManagedStatisticsBinding` | 默认返回空，同步 C02 三类转发、N02 和测试，D23 限定扩展 |
| <a id="c24"></a>**C24** | [CounterBasedAnonymizer.java](../../core/trino-main/src/main/java/io/trino/sql/planner/planprinter/CounterBasedAnonymizer.java#L199) | `anonymize(WriteStatisticsTarget)` | 兼容新目标，核验 PlanPrinter、图形输出及敏感字段 |
| <a id="c25"></a>**C25** | [核心会话链](#scope-files) | `AuthenticationFilter`、`QueuedStatementResource`、`HttpRequestSessionContextFactory`、`SessionContext`、`QuerySessionSupplier`、`Session`、`SessionRepresentation` | 两段身份一致才保留认证证明。换身份及 Worker 还原不继承 |
| <a id="c26"></a>**C26** | MySQL、base-jdbc，必要时 ConnectorMetadata 与转发 | 实际连接、IdentifierMapping、最终 execute | D40 可选资格及校验 |
| <a id="c27"></a>**C27** | ManagedStatisticsObjectManager 与 PostgresManagedStatisticsObjectStore | 快照、登记、预期原组、`finalizeAndInspect` | 复用锁序、恢复与时限 |
| <a id="c28"></a>**C28** | Metadata、MetadataManager、TracingMetadata、相关 Task 和动态目录管理器 | DDL 入口、原生回调、激活与持久核实 | 保留外部协议及 CatalogStore 原生行为 |

## 复用边界 R

| 编号 | 已有文件 | 复用方法 | 为什么保留 |
| --- | --- | --- | --- |
| <a id="r01"></a>**R01** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L142)、[JdbcNamedRelationHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcNamedRelationHandle.java#L51) | `asPlainTable`、`getRequiredNamedRelation`、`getRemoteTableName`、`JdbcNamedRelationHandle.equals` | 取远端名时保留各分量。命名句柄的相等比较未覆盖所有远端信息，不可直接用作持久化键 |
| <a id="r02"></a>**R02** | [CachingJdbcClient.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/CachingJdbcClient.java#L495)、[CachingTableStatsProvider.java](../../core/trino-main/src/main/java/io/trino/cost/CachingTableStatsProvider.java#L45) | 两处 `getTableStatistics` | JDBC 只缓存原生统计。查询内 provider 维持现有契约，托管快照的权限边界由 M03、M12 负责 |
| <a id="r03"></a>**R03** | [Connector.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/Connector.java#L139)、[ConnectorServices.java](../../core/trino-main/src/main/java/io/trino/connector/ConnectorServices.java#L109)、[TableProceduresRegistry.java](../../core/trino-main/src/main/java/io/trino/metadata/TableProceduresRegistry.java#L33) | `getTableProcedures、resolve` | 表过程注册与查找，JDBC 侧实现另见 C12 |
| <a id="r04"></a>**R04** | [StatementAnalyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L935)、[Analyzer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/Analyzer.java#L105)、[AccessControl.java](../../core/trino-main/src/main/java/io/trino/security/AccessControl.java#L652) | `Visitor.visitAnalyze`、`analyze`、`checkCanSelectFromColumns`、`checkCanInsertIntoTable`、`getRowFilters`、`getColumnMasks` | 以原生 ANALYZE 授权为对照。托管过程在 C13、C06 及 M03 显式核实 D22，不能默认继承授权 |
| <a id="r05"></a>**R05** | [LogicalPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/LogicalPlanner.java#L419)、[StatisticsAggregationPlanner.java](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L70)、[ComputedStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/ComputedStatistics.java#L67) | `createStatisticsAggregation`、[createColumnAggregation](../../core/trino-main/src/main/java/io/trino/sql/planner/StatisticsAggregationPlanner.java#L132)、`getTableStatistics`、`getColumnStatistics` | 复用 `ROW_COUNT → count`、`NUMBER_OF_DISTINCT_VALUES → approx_distinct`，按指标键解码。原生计划构造的提取见 C15，C10 只改预取入口 |
| <a id="r06"></a>**R06** | [PlanFragmenter.java](../../core/trino-main/src/main/java/io/trino/sql/planner/PlanFragmenter.java#L317)、[StatisticsWriterOperator.java](../../core/trino-main/src/main/java/io/trino/operator/StatisticsWriterOperator.java#L133) | `visitStatisticsWriterNode、getOutput` | 保留 Coordinator 分布和统计写算子，原生开始、完成分流见 C17、C18 |
| <a id="r07"></a>**R07** | [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java#L244)、[PushPredicateIntoTableScan.java](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/PushPredicateIntoTableScan.java#L275)、[Rules.java](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/Rules.java#L29) | `isSynthetic`、`pushFilterIntoTableScan`、`deriveTableStatisticsForPushdown` | 受限关系识别和下推前估计仍按原生路径处理，禁止覆写下推后节点 |
| <a id="r08"></a>**R08** | [MySqlClient.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1254)、[DefaultJdbcMetadata.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadata.java#L1517)、[TableStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/TableStatistics.java#L92)、[ColumnStatistics.java](../../core/trino-spi/src/main/java/io/trino/spi/statistics/ColumnStatistics.java#L112) | `getTableStatistics`、`readTableStatistics`、`builder` | connector 继续提供原始统计。无索引和直方图时 [MySQL 可仅返回行数](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L1295)，在其上层补值 |
| <a id="r09"></a>**R09** | [SqlQueryExecution.java](../../core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java#L421)、[QueryExplainer.java](../../core/trino-main/src/main/java/io/trino/sql/analyzer/QueryExplainer.java#L196)、[ShowStatsRewrite.java](../../core/trino-main/src/main/java/io/trino/sql/rewrite/ShowStatsRewrite.java#L151) | `getLogicalPlan`、`rewriteShowStats` | 真实执行发号见 C19。独立业务查询、计划解释和统计展示都使用表统计 provider。三个入口的 provider 实例可以不同，展示列维持原结构。M15 的等值估计复用 [StatisticRange.overlapPercentWith](../../core/trino-main/src/main/java/io/trino/cost/StatisticRange.java#L99) 和 [ComparisonStatsCalculator.estimateFilterRange](../../core/trino-main/src/main/java/io/trino/cost/ComparisonStatsCalculator.java#L134) |
| <a id="r10"></a>**R10** | [MySqlQueryRunner.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/MySqlQueryRunner.java#L40)、[TestingMySqlServer.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestingMySqlServer.java)、[TestGetTableStatisticsOperations.java](../../testing/trino-tests/src/test/java/io/trino/tests/TestGetTableStatisticsOperations.java#L59) | `builder`、`Builder.build`、`TestingMySqlServer`、`testTwoWayJoin`、`testThreeWayJoin` | 复用容器及查询框架，保留原生统计调用计数回归。默认 runner 使用 TPCH，真实 TPC-DS 单表按[实验准备](acceptance.md#environment)另行装载 |

<a id="original"></a>
## 首次交付的文件定位

| 模块映射 | 文件 |
| --- | --- |
| M01 · N01 | [ManagedStatisticsTarget.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ManagedStatisticsTarget.java) |
| M01 · C01 | [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java) |
| M01 · C02 | [TracingConnectorMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingConnectorMetadata.java) |
| M01 · C02 | [ClassLoaderSafeConnectorMetadata.java](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/classloader/ClassLoaderSafeConnectorMetadata.java) |
| M01 · C02 | [LakehouseMetadata.java](../../plugin/trino-lakehouse/src/main/java/io/trino/plugin/lakehouse/LakehouseMetadata.java) |
| M01 · N02、R01 | [MySqlMetadata.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlMetadata.java) |
| M02 · N04 | [ManagedStatisticsConfig.java](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsConfig.java) |
| M02、M03 · N03、R02 | [ManagedStatisticsScope.java](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsScope.java) |
| M01–M03 · T01、T02 联调 | [TestMySqlManagedStatisticsMetadata.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlManagedStatisticsMetadata.java) |
| M02 · T02 | [TestManagedStatisticsConfig.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsConfig.java) |
| M02、M03 · T02 | [TestManagedStatisticsScope.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsScope.java) |
| M04 · C03 | [pom.xml](../../core/trino-main/pom.xml#L381) |
| M04 · N05 | [001-row-count.sql](../../core/trino-main/src/main/resources/managedstats/001-row-count.sql) |
| M04–M07 · N06 | [PostgresManagedStatisticsStore.java](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java) |
| M04–M07 · T03 | [TestPostgresManagedStatisticsStore.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) |

<a id="scope-files"></a>
## 身份迭代的 34 个实际文件

### 可信绑定 SPI 与转发 · 5 个文件

| 文件 | 模块与设计 | 方法或字段及改动 | 提交 |
| --- | --- | --- | --- |
| [ManagedStatisticsBinding.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ManagedStatisticsBinding.java) | M01、M19 · N15 | `ManagedStatisticsBinding` 关联原表、来源与受保护句柄。`Source` 保存版本、实例 UUID、账号与角色。 | `f0f8408e49cc` |
| [ConnectorMetadata.java](../../core/trino-spi/src/main/java/io/trino/spi/connector/ConnectorMetadata.java) | M01、M19 · C23 | 新增可选 `getManagedStatisticsBinding`，未实现的连接器默认返回空。 | `f0f8408e49cc` |
| [TracingConnectorMetadata.java](../../core/trino-main/src/main/java/io/trino/tracing/TracingConnectorMetadata.java) | M01、M19 · C02、C23 | `getManagedStatisticsBinding` 记录调用 span 并委托。 | `f0f8408e49cc` |
| [ClassLoaderSafeConnectorMetadata.java](../../lib/trino-plugin-toolkit/src/main/java/io/trino/plugin/base/classloader/ClassLoaderSafeConnectorMetadata.java) | M01、M19 · C02、C23 | `getManagedStatisticsBinding` 在连接器上下文类加载器内委托。 | `f0f8408e49cc` |
| [LakehouseMetadata.java](../../plugin/trino-lakehouse/src/main/java/io/trino/plugin/lakehouse/LakehouseMetadata.java) | M01、M19 · C02、C23 | `getManagedStatisticsBinding` 通过 `forHandle` 按原句柄路由。 | `f0f8408e49cc` |

### 直接认证、授权与键编码 · 11 个文件

| 文件 | 模块与设计 | 方法或字段及改动 | 提交 |
| --- | --- | --- | --- |
| [VerifiedAuthentication.java](../../core/trino-main/src/main/java/io/trino/server/security/VerifiedAuthentication.java) | M02、M19 · N23 | `recordAuthentication` 记录受信认证结果，`fromRequest` 提取证明，`matches` 核对身份。 | `57324318e285` |
| [AuthenticationFilter.java](../../core/trino-main/src/main/java/io/trino/server/security/AuthenticationFilter.java) | M02、M19 · C25 | `filter` 在认证成功后记录认证来源。 | `57324318e285` |
| [QueuedStatementResource.java](../../core/trino-main/src/main/java/io/trino/dispatcher/QueuedStatementResource.java) | M02、M19 · C25 | `registerQuery` 从请求属性取得证明并传给会话上下文工厂。 | `57324318e285` |
| [HttpRequestSessionContextFactory.java](../../core/trino-main/src/main/java/io/trino/server/HttpRequestSessionContextFactory.java) | M02、M19 · C25 | `createSessionContext` 接收可选证明，保留无证明的构造路径。 | `57324318e285` |
| [SessionContext.java](../../core/trino-main/src/main/java/io/trino/server/SessionContext.java) | M02、M19 · C25 | `getDirectAuthentication` 核对认证、原始、当前三段身份，拒绝中途代理后再返回同名的请求。 | `57324318e285` |
| [QuerySessionSupplier.java](../../core/trino-main/src/main/java/io/trino/server/QuerySessionSupplier.java) | M02、M19 · C25 | `createSession` 把核对后的直接认证证明交给会话构建器。 | `57324318e285` |
| [Session.java](../../core/trino-main/src/main/java/io/trino/Session.java) | M02、M19 · C25 | `isDirectlyAuthenticated` 检查证明。`SessionBuilder.setDirectAuthentication` 传入证明，替换身份时清空。 | `57324318e285` |
| [SessionRepresentation.java](../../core/trino-main/src/main/java/io/trino/SessionRepresentation.java) | M02、M19 · C25 | `toSession` 还原会话时不授予协调端证明。 | `57324318e285` |
| [PlanTester.java](../../core/trino-main/src/main/java/io/trino/testing/PlanTester.java) | M02、M19 · C25 | 构造 `PlanTester` 时为测试会话显式传入空证明。 | `57324318e285` |
| [AbstractTestEngineOnlyQueries.java](../../testing/trino-testing/src/main/java/io/trino/testing/AbstractTestEngineOnlyQueries.java) | M02、M19 · C25 | `testShowSession` 适配会话构造签名，保留空证明。 | `57324318e285` |
| [ManagedStatisticsScope.java](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsScope.java) | M02、M03 · N03 | `load` 校验映射，`resolve` 核对身份、来源、权限和时效，`Scope.binding/object` 暴露绑定与物理对象。`keyFor` 接收外部 `ObjectVersion`，保留数据代次和列指纹，加入来源版本、实例、对象 UUID 和代次。`ScopeKey` 按 V2 完整字节比较。 | `b42aacf8a561` |

### JDBC 约束和 MySQL 实际连接 · 8 个文件

| 文件 | 模块与设计 | 方法或字段及改动 | 提交 |
| --- | --- | --- | --- |
| [ExtraCredentialProvider.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/credential/ExtraCredentialProvider.java) | M19 · N16 | `fixedCredentials` 检查提供器实际类型，拒绝可覆盖用户名或密码的配置。 | `a91dfac5b77f`、`f4d2cf36339f` |
| [MySqlManagedStatisticsIdentityVerifier.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlManagedStatisticsIdentityVerifier.java) | M02、M19 · N16、C22 | `create` 限定固定凭据、单端点及重连策略。`openVerifiedConnection`、`verifyConnection`、`verifyIdentity` 复核实际登录名、授权账号、角色、代理及实例，失败关连接。 | `cc5f01e6b449` |
| [MySqlMetadata.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlMetadata.java) | M01、M19 · N02、C23 | `getManagedStatisticsBinding`、`isBaseTable`、`describe`、`baseColumnNames` 在已核验连接上比对原表、完整列与投影，返回受保护句柄。 | `cc5f01e6b449` |
| [MySqlClient.java](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java) | M01、M19 · C22 | `readVerifiedColumns` 复用已核验连接。`openVerifiedConnection`、`readTableStatistics` 保护扫描和原生统计读取。 | `cc5f01e6b449`、`f4d2cf36339f` |
| [BaseJdbcClient.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/BaseJdbcClient.java) | M19 · C22 | `readTableColumns` 接受已有连接。`getConnection`、`prepareQuery` 保留来源约束，默认 `openVerifiedConnection` 拒用。 | `a91dfac5b77f` |
| [JdbcTableHandle.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcTableHandle.java) | M19 · C21 | `withRequiredSource` 绑定来源和核验列，`intersectedWithConstraint`、JSON、相等性及哈希保留约束。 | `a91dfac5b77f` |
| [DefaultJdbcMetadata.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadata.java) | M19 · C21 | `applyFilter`、`applyProjection`、`applyAggregation` 及排序、限制下推传递来源，`applyJoin` 拒绝受保护连接下推。 | `a91dfac5b77f` |
| [JdbcPageSourceProvider.java](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSourceProvider.java) | M19 · C22 | `createPageSource` 拒绝受保护句柄的 MERGE 路径。`JdbcPageSource` 沿用原取连接点，源码未改。 | `a91dfac5b77f` |

### 测试与夹具 · 10 个文件

| 文件 | 模块与设计 | 方法或字段及改动 | 提交 |
| --- | --- | --- | --- |
| [TestingVerifiedAuthentication.java](../../core/trino-main/src/test/java/io/trino/server/security/TestingVerifiedAuthentication.java) | M02、M19 · N23 | `verifiedAuthentication` 仅为测试构造直接认证证明。 | `57324318e285` |
| [TestQuerySessionSupplier.java](../../core/trino-main/src/test/java/io/trino/server/TestQuerySessionSupplier.java) | M02、M19 · C25 | `testDirectAuthentication` 验证两段代理、回到同名和重置身份。 | `57324318e285` |
| [TestTestingTrinoClient.java](../../testing/trino-testing/src/test/java/io/trino/testing/TestTestingTrinoClient.java) | M02、M19 · C25 | `testAuthenticationWithForwarding` 保留查询结果断言，并从真实密码认证后的查询会话核对直接认证。 | `57324318e285` |
| [TestManagedStatisticsScope.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsScope.java) | M02、M03 · N03 | `testSelfAssertion`、`testInvalidatedGeneration`、`testScopeIsolation` 验证自证拒用、失效代次与 4 组 K V2 向量。 | `b42aacf8a561` |
| [TestPostgresManagedStatisticsStore.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | M03 · N03 | 仅迁移 `key` 夹具的绑定和对象版本输入，保留原存储回归。 | `b42aacf8a561` |
| [TestMySqlManagedStatisticsMetadata.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlManagedStatisticsMetadata.java) | M01–M03 · N02、N03 | `testControlledIdentities`、`resolve` 验证真实事务下 W/R 同范围共享、X 拒用、权限撤回、维护资格与同名重建。 | `f0f8408e49cc`、`b42aacf8a561`、`4fa80d9a0791` |
| [MetadataUtil.java](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/MetadataUtil.java) | M19 · C21 | 公开测试用 `TABLE_CODEC`，供 MySQL 测试往返序列化句柄。 | `cc5f01e6b449` |
| [TestJdbcTableHandle.java](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/TestJdbcTableHandle.java) | M19 · C21 | `testRequiredSource` 检查序列化、派生句柄及来源约束。 | `a91dfac5b77f` |
| [TestMySqlManagedStatisticsIdentityVerifier.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlManagedStatisticsIdentityVerifier.java) | M19 · N16、C22 | `testProtectedPushdownAndRetry`、`testSameNameDifferentServer`、`testReusedConnectionRoleDrift` 等 10 项覆盖凭据覆盖、账号、角色、代理、重连、断连和错误实例。 | `cc5f01e6b449`、`f4d2cf36339f` |
| [TestMySqlManagedStatisticsTaskRetry.java](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlManagedStatisticsTaskRetry.java) | M19 · C21、C22 | `testBindingAcrossRetries` 通过受控测试连接器和双 Worker 调度真实 MySQL 任务。保持原来源时重试得到计数 2，切换实例后拒绝并关闭错误连接。 | `4fa80d9a0791` |

<a id="store-files"></a>
## 存储迭代的提交与七个文件

| 本地提交 | 责任与变更 |
| --- | --- |
| `721be144a67a` | M04、M20 · N18 增量迁移、旧行隔离和回退演练 |
| `f712e725926e` | M20 · N17、N19 登记与控制，N06 提供接口，N03 保留同源版本信息。适配授权夹具 |
| `021b034ee12a` | M04–M07、M22 · N06 与 N19 共用连接、版本核验和单次读取视图。三项失败场景转为回归 |
| `8c62b80279b5` | M20、M22 · 双向锁等待、失效和登记失败、换源、停用后再登记 |
| `ee76884c1440` | M05–M07、M20、M22 · 提交截止检查，控制锁超时、受限角色、只读复核、缺控制表和关联损坏 |

| 定位 | 文件与符号 | 当时变化 |
| --- | --- | --- |
| M04、M20 · N18 | [002-object-lifecycle.sql](../../core/trino-main/src/main/resources/managedstats/002-object-lifecycle.sql) | 新增 `object_state`、物理唯一键、`object_aliases`、`pending_changes`。当前表新增 `object_id`、`object_epoch`、外键、`registered_version`、`statistics_by_object` |
| M20、M22 · N03 | [ManagedStatisticsScope](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsScope.java#L218) 的 `keyFor`、`Scope`、`ScopeKey`、`ObjectAlias` | 随原始字节携带同源的版本、逻辑别名及管理员数据代次。包内 `alias`、`dataEpoch`、`version` 供存储核验。不留会话和扫描句柄，编码、相等性、授权和身份语义不变 |
| M20 · N17 | [ManagedStatisticsObjectManager](../../core/trino-main/src/main/java/io/trino/managedstats/ManagedStatisticsObjectManager.java) | 新增 `Target`、`ChangeResult`、`Change`、`Blocked`、`Pending` 与管理接口。外部 DDL 接入只消费本次已提交的 `Change` |
| M20、M22 · N19 | [PostgresManagedStatisticsObjectStore](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsObjectStore.java) | 新增 `register`、`resolve`、`names`、`bind`、`aliasJson`、`selector`、`version`。由 `beginChange/invalidate` 排序锁定、换代，由 `completeChange/quarantine/reconcile/finish/requireUpdate` 检查整组状态。用 `pendingChanges` 恢复，`cleanInvalidated` 分批清理。内部 `change/Transaction` 限制控制事务，`lockAndVerify/validity/Validity` 共用版本判断 |
| M04–M07、M22 · N06 | [PostgresManagedStatisticsStore](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L95) | 新增 `objects`、`View`、`PublishResult.INVALIDATED`。修改 `reserveBatch`、`publish`、`write/UPSERT`、`readPublished/read`、`current/confirmBatch/classify`。共享 `Deadline` 与读写预算。保留 `Batch` UUID 校验、`Measurement`、`Snapshot`、`decode` |
| M04–M07、M20、M22 · T03、T17、T20、T21、T26–T29 | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | 原 17 个方法全保留。更新部署、授权、关联约束、只读授权及回执测试。新增 11 项及 `Authorized/authorized`、`beginChange/complete`、`lastGeneration`、`race/assertReleased`、`asRole/asReadOnlyConnection` 等辅助方法 |
| M04、M20、M22 · T03、T17–T19、T28 | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java) | 新增迁移、范围和恢复三项，`number/scope/deploy/manager` 提供独立观察、受控授权、隔离部署和重建连接 |

<a id="store-fix-01"></a>
### P1-02-R01 批次 ID 校验

N06 的 [Batch 构造器](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsStore.java#L353)校验十进制代次、分隔符、完整 UUID 及版本和变体。T03 对应 [testMixedBatchWithInvalidUuid](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java#L818)、[testConfirmBatchWithInvalidUuid](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java#L833) 和 [testBatchIdFormat](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java#L859)。见[整改复验](evidence.md#p1-02-r01)。

<a id="store-fix-02"></a>
### P1-02-R02 在原文件内的修正

| 模块与文件 | 代码定位 |
| --- | --- |
| M05–M07、M22 · N19 | [validity](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsObjectStore.java#L168)、[decodeVersion](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsObjectStore.java#L286) |
| M20 · N19 | 原 `version` 拆为解码和 [requireVersion](../../core/trino-main/src/main/java/io/trino/managedstats/PostgresManagedStatisticsObjectStore.java#L279)。`invalidate`、`pendingChanges`、`finish` 调用后者 |
| M05–M07、M22 · T03、T20、T26 | [testUnverifiableControl](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java#L1064)、`damageControl`、`testReserveWithMalformedControl`、`testInsertWithMalformedControl`、`testLostReceiptWithMalformedControl` |
| M20、M22 · T20-7、T21、T28 | [testLostFinalRegistrationReceipt](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java#L1155)、`testMalformedControlBlocksChange`、[testMalformedPendingControl](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java#L1221) |

<a id="ddl-sites"></a>
## 1.3 首轮入口反查

| 单元及编号 | 已核实的类、方法或接线 |
| --- | --- |
| [P1-03-J01](implementation.md#p1-03-j01) · [C04](#c04)、[C12](#c12)、[R03](#r03) | [JdbcModule.setup](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcModule.java#L63)、[JdbcConnector 构造器](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcConnector.java#L59)、`getProcedures`、`getTableFunctions` |
| [P1-03-J02](implementation.md#p1-03-j02) · [N12](#n12)、[N14](#n14)、[C05](#c05) | [MySqlClientModule.setup](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClientModule.java#L48) 当前注册表函数，未注册托管表过程 |
| [P1-03-J03](implementation.md#p1-03-j03) · [N08](#n08)、[N02](#n02)、C05、[R02](#r02) | [DefaultJdbcMetadataFactory.create](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/DefaultJdbcMetadataFactory.java#L46)、[MySqlMetadata 构造器](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlMetadata.java#L50) |
| [P1-03-J04](implementation.md#p1-03-j04) · [N04](#n04)、[C09](#c09)、[C06](#c06)、[C13](#c13)、R03、[R04](#r04) | [ServerMainModule.setup](../../core/trino-main/src/main/java/io/trino/server/ServerMainModule.java#L205) 有角色分支，`MetadataManager` 两端均装配。[StatementAnalyzer.visitTableExecute](../../core/trino-main/src/main/java/io/trino/sql/analyzer/StatementAnalyzer.java#L1186) 与 `analyzeTableExecute` 已有先行检查 |
| [P1-03-J05](implementation.md#p1-03-j05) · N14、[N16](#n16)、C05、[C22](#c22) | [MySqlClient 生产构造器](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java#L298) 默认空，另有带 verifier 构造器。[身份核验器](../../plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlManagedStatisticsIdentityVerifier.java#L54) 提供 `create`、`verifyConnection`、`openVerifiedConnection` 和 `verifyIdentity` |
| [P1-03-J06](implementation.md#p1-03-j06) · [N01](#n01)、N02、[N03](#n03)、[N15](#n15)、[N23](#n23)、C01、C02、C21–C23、C25、R01、R02、R07、R08 | `ManagedStatisticsTarget`、`ManagedStatisticsBinding`、`VerifiedAuthentication`、`MySqlMetadata.getManagedStatisticsBinding`、`ManagedStatisticsScope.load/resolve/keyFor`。`JdbcTableHandle.withRequiredSource → DefaultJdbcMetadata → JdbcPageSource → BaseJdbcClient.getConnection → MySqlClient.openVerifiedConnection` |
| [P1-03-K01](implementation.md#p1-03-k01)–[P1-03-K03](implementation.md#p1-03-k03)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) · N20、N03、N17、N19、C09 | 接收 [1.1](implementation.md#joint-scope) 与 [1.2](implementation.md#joint-store) 交付，核实版本、别名、原组、预算和故障点 |
| [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) · N20、[C20](#c20) | [MetadataManager](../../core/trino-main/src/main/java/io/trino/metadata/MetadataManager.java#L913) 的 `dropTable`、`renameTable`、`dropColumn`、`renameColumn`、`addColumn`、`dropSchema`。各 Task 与 MySQL 方法见[入口矩阵](design-v1.md#ddl) |
| [P1-03-C01](implementation.md#p1-03-c01) · N20、C20 | `DropCatalogTask.execute → MetadataManager.dropCatalog → CatalogManager.dropCatalog`。动态管理器的 `loadInitialCatalogs`、`createCatalog`、`dropCatalog` 与 `catalogsUpdateLock`，静态管理器原生拒绝 |
| [P1-03-C02](implementation.md#p1-03-c02) · N17、N19、N20、[N05](#n05)、[N06](#n06)、[N18](#n18) | M20 的 `pendingChanges/quarantine/reconcile/register/resolve/cleanInvalidated`。M22 的 `reserveBatch/publish/confirmBatch/readPublished`。001、002 与 `object_state` 已有 |
| 五单元测试 · [C03](#c03)、[R10](#r10) | [MySQL 测试 POM](../../plugin/trino-mysql/pom.xml#L234) 已有 MySQL 容器，核心已用 PostgreSQL 驱动和测试容器。`MySqlQueryRunner`、`TestingMySqlServer`、`TestGetTableStatisticsOperations` 可复用 |
