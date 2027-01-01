# 验收手册｜如何证明通过

[阶段 1 目录](README.md)　·　只放可重复的验证规程和通过条件。执行结果按运行号进入[历史证据](evidence.md)。

<a id="joint-gates"></a>
## 交付门槛

| 验收位置 | 追加用例 | 通过条件 |
| --- | --- | --- |
| [1.1](implementation.md#joint-scope) | [LC01、LC02](#scope-cases)，T01、T02、T15、T16、T27、T30 | 双实例、多入口、A→B→A、DBA 无统计映射、W/R/X 撤权与代理、真实执行连接和双 Worker TASK。K V2 固定向量不变 |
| [1.2](implementation.md#joint-store) | LC03、LC04，F01、F02、F06–F08、F17 存储部分，T03、T17–T21、T24、T26–T29 适用部分 | 真实 PG 及最小角色，事务屏障、整组判定、两种锁序、失联及重启恢复。不得冒充引擎联调 |
| P1-00 联合 | [新交付和分支条件](implementation.md#iteration-check) | 新增范围与身份→登记→K→预留→发布→独立读取→换代→清理后迟到拒绝，原功能与新增测试逐方法比较 |
| [1.3 第一验收点](implementation.md#first) | 汇总 LC01–LC10，真实联调 LC05–LC10，完整 [F01–F17](#feedback-cases)、T20 八种顺序、T21 和首轮 T2 | 真实 Trino、双 Worker、双 MySQL、独立 PG，静态与动态目录分开。正式采集拒绝。仅竞态中的登记或测量允许夹具，真实连接和 DDL 不能替代 |
| [1.3 第二验收点](implementation.md#second) | LC11、LC12，F18、T04–T06、T14–T16、T20、T22–T30 适用部分和首轮回归 | 真实 ROW_COUNT、首次和已有对象刷新、双执行位置、三方核值、原事务失败及取消，D24 只读复核和资源释放。未确认不成功 |
| 1.4 | [T01](#t01)、[T07 查询内快照与超时](#t07)、[T08 扫描估计与预计算](#t08)、[T09 统计选源与补缺](#t09)、[T10 跨查询验证与回退](#t10)的适用场景 | T20-6、T27、T30 的身份重验和故障回退，原生缓存、预计算、行数采用、展示、查询清理及异常回退。受控 NDV 输入可用于规则断言，真实 NDV 用例留到 1.5 |
| 1.5 | [T03](#t03)、[T04](#t04)、[T06](#t06)、[T09](#t09)、[T10](#t10)的列组及端到端场景 | 重跑前序适用测试及 T20-6、T27、T30，核实列变更整表失效，验证行数与 NDV 同版、缺项补齐及发布后的第一条真实业务查询 |

每个验收点单独取证。从已授权起点保存 T0，用原接口或原生 SQL 复现缺口。同样输入做 T1 定向验证、T2 联合回归及定向 verify。对照同一模块、类、方法、参数和执行次数，单列跳过、新增、失败与错误。受控故障与真实集成分别登记。

T3 由 P1-06 在各步交付后独立执行。T0–T3 表示层次，T01–T30 表示场景，T0-04 表示基线第四次运行。缺少必需证据时保留待验或受阻状态。

<a id="test-levels"></a>
## 基线与复跑命令

以下命令供后续研发执行。先记录实际基线提交、JDK、Maven、镜像摘要、命令和退出码。按[构建说明](../../.github/DEVELOPMENT.md#building)准备与该提交匹配的模块依赖。下列命令假定依赖已就绪。修改 SPI 后须先重建相应依赖，避免误用旧的本地 SNAPSHOT。

```bash
./mvnw -pl core/trino-main -Dtest=TestAnalyzer,TestTableScanStatsRule,TestQueryStateMachine,TestTracingMetadata,TestTracingConnectorMetadata test -B -ntp
./mvnw -pl lib/trino-plugin-toolkit -Dtest=TestClassLoaderSafeWrappers test -B -ntp
./mvnw -pl plugin/trino-base-jdbc -Dtest=TestJdbcPlugin,TestJdbcTableHandle,TestCachingJdbcClient test -B -ntp
./mvnw -pl plugin/trino-mysql -Dtest=TestMySqlPlugin,TestMySqlTableStatisticsMySql8Histograms test -B -ntp
./mvnw -pl plugin/trino-lakehouse -Dtest=TestLakehouseMetadata test -B -ntp
./mvnw -pl testing/trino-tests -Dtest=TestGetTableStatisticsOperations test -B -ntp
```

改后重跑同一组并对比原有失败。按 [T01–T30](#tests) 选择本阶段已落地的测试。下列命令覆盖多个交付步骤。两项原分支改造及重建后的 1.3 各自按[前置回归](evidence.md#p1-02-merge)的范围建立基线，包含起点已有的上游增量用例，新增类仅在实际落地后加入对应测试组。检查每个模块的 `target/surefire-reports/`，登记执行数、失败及跳过原因。已有 [MySQL 8 的 testNotAnalyzed](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestMySqlTableStatisticsMySql8Histograms.java#L88) 调用 `abort(...)`，不能把该类构建成功当成原生缺项场景已通过。

```bash
./mvnw -pl core/trino-main -Dtest=TestManagedStatisticsConfig,TestManagedStatisticsScope,TestManagedStatisticsRecovery,TestPostgresManagedStatisticsStore,TestManagedStatisticsPublication,TestManagedStatisticsQuery,TestManagedStatisticsMerger,TestTableScanStatsRule test -B -ntp
./mvnw -pl plugin/trino-mysql -Dtest=TestMySqlManagedStatisticsMetadata,TestMySqlManagedStatisticsIdentity,TestMySqlManagedStatisticsDdl,TestMySqlCollectStatistics,TestMySqlManagedStatisticsQuery test -B -ntp
```

- **核对接口升级面**　C01、C02、C23 复跑 [TestTracingConnectorMetadata](../../core/trino-main/src/test/java/io/trino/tracing/TestTracingConnectorMetadata.java#L24)、[TestClassLoaderSafeWrappers](../../lib/trino-plugin-toolkit/src/test/java/io/trino/plugin/base/classloader/TestClassLoaderSafeWrappers.java#L47)、[TestLakehouseMetadata](../../plugin/trino-lakehouse/src/test/java/io/trino/plugin/lakehouse/TestLakehouseMetadata.java#L77)。C07 复跑 [TestTracingMetadata](../../core/trino-main/src/test/java/io/trino/tracing/TestTracingMetadata.java#L24)。保持原生 JDBC 缓存的 [testGetTableStatistics](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/TestCachingJdbcClient.java#L601) 通过。

| 轮次 | 模块和测试选择 |
| --- | --- |
| 原七模块 19 类 | `core/trino-spi`、`core/trino-main`、`lib/trino-plugin-toolkit`、`plugin/trino-base-jdbc`、`plugin/trino-mysql`、`plugin/trino-lakehouse`、`testing/trino-tests`。`TestAnalyzer`、`TestTableScanStatsRule`、`TestQueryStateMachine`、`TestTracingMetadata`、`TestTracingConnectorMetadata`、`TestClassLoaderSafeWrappers`、`TestJdbcPlugin`、`TestJdbcTableHandle`、`TestCachingJdbcClient`、`TestMySqlPlugin`、`TestMySqlTableStatisticsMySql8Histograms`、`TestLakehouseMetadata`、`TestGetTableStatisticsOperations`、`TestColumnMetadata`、`TestConnectorViewDefinition`、`TestManagedStatisticsScope`、`TestManagedStatisticsConfig`、`TestMySqlManagedStatisticsMetadata`、`TestPostgresManagedStatisticsStore` |
| 八模块 33 类 | 原七模块加 `testing/trino-testing`，保留上行并增加 `TestSession`、`TestQuerySessionSupplier`、`TestHttpRequestSessionContextFactory`、`TestSessionPropertyDefaults`、`TestTestingTrinoClient`、`TestJdbcPageSource`、`TestJdbcPageSourceProvider`、`TestReusableConnectionFactory`、`TestExtraCredentialProvider`、`TestCredentialProvider`、`TestMySqlClient`、`TestMySqlManagedStatisticsIdentityVerifier`、`TestMySqlManagedStatisticsTaskRetry`、`TestManagedStatisticsRecovery` |
| 额外原生类 | `core/trino-main` 的 `TestDropTableTask`、`TestRenameTableTask`、`TestDropColumnTask`、`TestRenameColumnTask`、`TestAddColumnTask`、`TestSetColumnTypeTask`、`TestDropSchemaTask`、`TestDropCatalogTask`、`TestDropCatalog`、`TestBrokenCatalogQueries`、`TestWorkerDynamicCatalogManager`、`TestCatalogManagerConfig`、`TestMetadataManagerQueryCleanup`。另跑 `core/trino-parser` 的 `TestSqlParser` 和 `testing/trino-tests` 的 `TestDynamicCatalogs` |
| 既有定向 verify | `core/trino-main` 的 `TestPostgresManagedStatisticsStore`、`TestManagedStatisticsRecovery`，含迁移回退、坏控制行和丢回执。原七、八模块和 verify 互有重合，禁止累加为独立通过项 |
| 独立 I07 | `core/trino-main` 的 `TestResourceSecurity`。历史 `testJwtWithRefreshTokensForOAuth2Enabled`、`testJwtAndOAuth2AuthenticatorsSeparation`、`testJwtWithJwkAuthenticator` 为 JWK 错误。复核同名、同栈和环境差异。若影响本轮真实授权证明或出现新错误，停止放行并报告 |
| 历史跳过对照 | `TestAnalyzer.testInWithNumericTypes` 和 `TestMySqlTableStatisticsMySql8Histograms` 的 `testMaterializedView`、`testAverageColumnLength`、`testPartitionedTable`、`testNotAnalyzed`。重新核对类、方法和原因，任何未测能力单独补证，尤其未维护统计的普通表 |

### 1.3 首轮增量的失败复现

| 单元 | 改造前要复现或固定的观察 | T1 放行依据 |
| --- | --- | --- |
| [P1-03-J01](implementation.md#p1-03-j01)–[P1-03-J02](implementation.md#p1-03-j02) | JDBC 仅有普通过程集合，MySQL 未贡献表过程 | T12、T13。实际插件开关、同名非 MySQL 过程、原生 CALL 与空集合对照通过。注册能力可见，仍无可执行句柄 |
| [P1-03-J03](implementation.md#p1-03-j03)–[P1-03-J06](implementation.md#p1-03-j06) | 默认工厂未接 M19，现有生产客户端构造传空 verifier。测试专用构造成功不能证明实际插件可用 | T01–T03、T11–T13、T15、T16、T24、T27、T30。工厂、事务缓存、清理、四组合、凭据边界、受保护句柄及 Worker 拒绝完整 |
| [P1-03-K01](implementation.md#p1-03-k01)–[P1-03-K03](implementation.md#p1-03-k03)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) | 用控制接口复现空选择、丢回执和损坏组，保留原接口的正确拒绝。用隔离样本记录引擎缺少预失效时的状态差异 | T03、T17–T21。直通、拒绝、一次执行三种结果可区分，所有回执边界、锁释放和迟到回调有证据 |
| [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) | 通过原生 SQL 改测试副本，比较引擎已变更和预登记旧对象仍可解析的缺口 | T13、T17–T21、T24。逐条核对表、列、schema 成功、原错、拒权、空操作和并发。非支持项不伪造正例 |
| [P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02) | 固定静态版本相同但来源不同的样本，重现动态按名删除窗口，验证重启本身不提供源端成功证据 | T19–T21、T24、T27–T30。相同配置重建、再启、重启、资源基线和错实例对照都通过 |

<a id="tests"></a>
## T01–T30 测试目录

下面是按设计编号定位的场景和方法。拟议方法名以交付时的真实映射为准。路径缩写查[源码附录](code-map.md)。

| 编号 | 测试位置与动作 | 拟增测试方法 | 输入与断言 | 模块 |
| --- | --- | --- | --- | --- |
| <a id="t01"></a>**T01** | 新增 `YT/TestMySqlManagedStatisticsMetadata.java` | `testBaseRelationIdentity`、`testRejectSyntheticRelation`、`testProjectionBinding`、`testOriginalSchema`、`testUnsupportedColumn`、`testControlledIdentities` | 同名异对象、过滤、限制、Join、视图、分区、裁列、原列完整性和真实身份联调。再跑 [TestJdbcTableHandle.testEquivalence](../../plugin/trino-base-jdbc/src/test/java/io/trino/plugin/jdbc/TestJdbcTableHandle.java#L40) | [M01](design-v1.md#m01) [M13](design-v1.md#m13) [M19](design-v1.md#m19) |
| <a id="t02"></a>**T02** | 新增 `GT/managedstats/TestManagedStatisticsScope.java`、`TestManagedStatisticsConfig.java`，与 T01 联调 | `testEquivalentReaders`、`testScopeIsolation`、`testStaleMapping`、`testMappingCannotGrantAccess`、`testInvalidManifest`、`testKeyDimensions`、`testClusterCatalogAndProxy`、`testRebuildAndProjection`、`testRemoteComponents`、`testSelfAssertion`、`testInvalidatedGeneration`、`testDefaults`、`testExplicitPropertyMappings` | 受控时钟测到期边界。参数化改变集群、租户、过滤、掩码、代理和代次。核对授权及键，禁止跨范围缓存命中 | [M02](design-v1.md#m02) [M03](design-v1.md#m03) [M19](design-v1.md#m19) |
| <a id="t03"></a>**T03** | [TestPostgresManagedStatisticsStore.java](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | `testRoundTrip`、`testAtomicRollback`、`testDuplicateAndConflict`、`testOlderBatchFinishesLast`、`testLostAcknowledgement`、`testBatchIdFormat`、`testMixedBatchWithInvalidUuid`、`testConfirmBatchWithInvalidUuid` 等见[批次校验映射](code-map.md#store-fix-01)，新增 `testUnverifiableControl` 等见 [P1-02-R02](code-map.md#store-fix-02)。`testReplaceColumnGroup` 留给 1.5 | 用真实 PostgreSQL 两连接和屏障验证提交边界，复核丢失回执、旧批晚到、范围隔离与超时 | [M04](design-v1.md#m04) [M05](design-v1.md#m05) [M06](design-v1.md#m06) [M07](design-v1.md#m07) [M16](design-v1.md#m16) [M20](design-v1.md#m20) [M22](design-v1.md#m22) |
| <a id="t04"></a>**T04** | 扩展 `YT/TestMySqlManagedStatisticsMetadata.java`（与 T01 同文件） | `testCollectStatisticsProperties`、`testRowCountDescriptor`。`testSingleColumnDescriptor` 留给 1.5 | 对照裸 ANALYZE，验证未知模式、类型和指标声明。1.3 拒绝指定列，1.5 补验空清单、重复或未知列。回归 [TestAnalyzer.testAnalyze](../../core/trino-main/src/test/java/io/trino/sql/analyzer/TestAnalyzer.java#L3575) | [M08](design-v1.md#m08) [M10](design-v1.md#m10) [M16](design-v1.md#m16) |
| <a id="t05"></a>**T05** | 新增 `YT/TestMySqlCollectStatistics.java` | `testPublishRowCount`、`testDeniedRead`、`testDeniedInsert`、`testRestrictedMaintainer`、`testRejectExplicitTransaction`、`testDisabledStoreAccess` | 真实 MySQL 与独立统计库。撤权、代理或身份未知及显式事务均拒绝，旧版保留。空表为零，行数与 COUNT 一致，关闭时统计库零访问 | [M09](design-v1.md#m09) [M10](design-v1.md#m10) [M11](design-v1.md#m11) |
| <a id="t06"></a>**T06** | 新增 `GT/managedstats/TestManagedStatisticsPublication.java`，扩展 [TestQueryStateMachine.java](../../core/trino-main/src/test/java/io/trino/execution/TestQueryStateMachine.java#L333) | `testIncompletePayload`、`testSingleHandoff`、`testPublishAfterCommit`、`testCancelBeforePublish`、`testCancelDuringPublish`、`testDisconnectDuringPublish`、`testPublicationOutcome` | 用受控 future 验证清理前移交、原事务失败不发布、确认前不成功、重复回调不双写。按 [D11 验收矩阵](#d11-tests) 验证取消、断线及各类回执 | [M11](design-v1.md#m11) [M16](design-v1.md#m16) |
| <a id="t07"></a>**T07** | 新增 `GT/managedstats/TestManagedStatisticsQuery.java` | `testPinnedVersionAcrossProviders`、`testDeadlineAndLateResult`、`testBoundedConnectionWait`、`testCleanup` | 核对首次截止时刻、传给 M07 的余量和批读次数，注入队列饱和及迟到结果，覆盖同表多次估计、并发刷新、超时、读取异常和取消。新查询取新版本，结束后无残留上下文 | [M12](design-v1.md#m12) |
| <a id="t08"></a>**T08** | 扩展 [TestTableScanStatsRule.java](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java#L33) | `testPrecalculatedWins`、`testRecordConsumedColumn`、`testEqualityEstimateUsesManagedNdv` | 短路时 provider 不应被调用，未投影列不算采用。保留已有 [testZeroStatsForTableScan](../../core/trino-main/src/test/java/io/trino/cost/TestTableScanStatsRule.java#L100) | [M13](design-v1.md#m13) [M15](design-v1.md#m15) |
| <a id="t09"></a>**T09** | 新增 `GT/managedstats/TestManagedStatisticsMerger.java` | `testUnknownAndKnownZero`、`testPreserveNativeColumns`、`testInconsistentGroup` | 覆盖[M14 选源表](design-v1.md#m14)全部分支。比较原对象与结果字段，确认无原地修改，合法零不被替换 | [M14](design-v1.md#m14) [M17](design-v1.md#m17) |
| <a id="t10"></a>**T10** | 新增 `YT/TestMySqlManagedStatisticsQuery.java` | `testNextTaskSelectUsesPublishedNdv`、`testNoCrossIdentityReuse`、`testReadFailureFallsBack`、`testPlanningReadBudget` | 独立连接和真实 TASK 查询。1.4 按[手册 3.5](#planning-reads)记录等待、回退与实际访问次数。对照各自的基线结果，串联发布版、实际消费、SHOW STATS、EXPLAIN。按[正向回放](#replay)另做冻结环境复跑 | [M12](design-v1.md#m12) [M15](design-v1.md#m15) [M18](design-v1.md#m18) |
| <a id="t11"></a>**T11** | `YT/TestMySqlCollectStatistics.java` | `testEnablementMatrix` | [双层开关](#at11) · 插件与集成 | [M08](design-v1.md#m08) [M11](design-v1.md#m11) [M12](design-v1.md#m12) [M21](design-v1.md#m21) |
| <a id="t12"></a>**T12** | `YT/TestMySqlCollectStatistics.java` | `testProcedureRegistration` | [表过程注册](#at12) · 真实 MySQL 插件 | [M08](design-v1.md#m08) |
| <a id="t13"></a>**T13** | `YT/TestMySqlCollectStatistics.java` | `testNativeCompatibility` | [原生兼容](#at13) · JDBC、MySQL、核心回归 | [M08](design-v1.md#m08) [M09](design-v1.md#m09) [M10](design-v1.md#m10) [M11](design-v1.md#m11) [M19](design-v1.md#m19) |
| <a id="t14"></a>**T14** | `YT/TestMySqlCollectStatistics.java` | `testExperimentalArguments` | [参数与默认语义](#at14) · 分析器与 MySQL | [M08](design-v1.md#m08) [M10](design-v1.md#m10) [M16](design-v1.md#m16) |
| <a id="t15"></a>**T15** | `YT/TestMySqlManagedStatisticsMetadata.java` | `testControlledIdentities`，正式过程撤权待 M09 | [固定账号和权限](#at15) · 真实 MySQL 与访问控制 | [M02](design-v1.md#m02) [M03](design-v1.md#m03) [M09](design-v1.md#m09) [M12](design-v1.md#m12) [M19](design-v1.md#m19) |
| <a id="t16"></a>**T16** | `GT/server/TestQuerySessionSupplier.java`、`YT/TestMySqlManagedStatisticsIdentityVerifier.java` | `testDirectAuthentication`、`testCredentialOverride`、`testReusedConnectionRoleDrift` | [代理与凭据](#at16) · 真实连接与受控注入 | [M02](design-v1.md#m02) [M09](design-v1.md#m09) [M19](design-v1.md#m19) |
| <a id="t17"></a>**T17** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testSameNameRecreated`，`testDropAndRecreate` | [同名重建](#at17) · MySQL 与 PostgreSQL | [M20](design-v1.md#m20) [M21](design-v1.md#m21) [M22](design-v1.md#m22) |
| <a id="t18"></a>**T18** | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testAffectedAliasesAndStableOrder`，`testTableAndColumnDdl` | [表与列 DDL](#at18) · 双数据库 | [M20](design-v1.md#m20) [M21](design-v1.md#m21) |
| <a id="t19"></a>**T19** | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testAffectedAliasesAndStableOrder`，`testSchemaAndCatalogDdl` | [schema 与 catalog](#at19) · 静态及动态 catalog | [M20](design-v1.md#m20) [M21](design-v1.md#m21) |
| <a id="t20"></a>**T20** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java) | `testLateInsertAfterCleanup`，`testPublishRacesInvalidation` | [采集与 DDL 并发](#at20) · 真实双连接及受控屏障 | [M05](design-v1.md#m05) [M06](design-v1.md#m06) [M07](design-v1.md#m07) [M11](design-v1.md#m11) [M12](design-v1.md#m12) [M20](design-v1.md#m20) [M21](design-v1.md#m21) [M22](design-v1.md#m22) |
| <a id="t21"></a>**T21** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testFailedDdl`、`testControlLockDeadline`、`testLostFinalRegistrationReceipt`、`testMalformedControlBlocksChange` | [DDL 失败](#at21) · 真实双库及故障注入 | [M20](design-v1.md#m20) [M21](design-v1.md#m21) [M22](design-v1.md#m22) |
| <a id="t22"></a>**T22** | `GT/managedstats/TestManagedStatisticsPublication.java` | `testPlanningHasNoSideEffects` | [计划无副作用](#at22) · 分析器、逻辑和分布式计划 | [M08](design-v1.md#m08) [M09](design-v1.md#m09) [M10](design-v1.md#m10) [M11](design-v1.md#m11) |
| <a id="t23"></a>**T23** | `YT/TestMySqlCollectStatistics.java` | `testAggregationLocation` | [聚合执行位置](#at23) · 真实 MySQL | [M10](design-v1.md#m10) [M16](design-v1.md#m16) [M19](design-v1.md#m19) |
| <a id="t24"></a>**T24** | `YT/TestMySqlManagedStatisticsIdentityVerifier.java`、后续 `TestMySqlCollectStatistics.java` | `testDisconnectBeforeExecution`、`testUnsafeReconnectAndCancellation`，全链 `testResourceRelease` 待联调 | [资源回收](#at24) · 实际连接及故障注入 | [M11](design-v1.md#m11) [M19](design-v1.md#m19) |
| <a id="t25"></a>**T25** | `GT/managedstats/TestManagedStatisticsPublication.java` | `testCancelBetweenCommits` | [提交后取消](#at25) · 受控 future 与 PostgreSQL | [M11](design-v1.md#m11) |
| <a id="t26"></a>**T26** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `GT/managedstats/TestManagedStatisticsPublication.java` | `testUnknownDuringChange`、`testLostReceiptWithMalformedControl`，联调另验 `testBoundedReconciliation` | [结果未知](#at26) · 真实 PostgreSQL、可控时钟 | [M06](design-v1.md#m06) [M07](design-v1.md#m07) [M11](design-v1.md#m11) [M22](design-v1.md#m22) |
| <a id="t27"></a>**T27** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsIdentityVerifier.java`、`TestMySqlManagedStatisticsTaskRetry.java` | `testSwitchSource`，`testSameNameDifferentServer`、`testBindingAcrossRetries`，登记换代待联调 | [切换数据源](#at27) · 两个独立 MySQL 实例 | [M01](design-v1.md#m01) [M03](design-v1.md#m03) [M19](design-v1.md#m19) [M20](design-v1.md#m20) [M21](design-v1.md#m21) |
| <a id="t28"></a>**T28** | [TestManagedStatisticsRecovery](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsRecovery.java) | `testRecoveryAfterRestart`，另见[存储测试](code-map.md#store-fix-02)的 `testMalformedPendingControl` | [重启恢复](#at28) · PostgreSQL 与协调端重启 | [M11](design-v1.md#m11) [M20](design-v1.md#m20) [M21](design-v1.md#m21) [M22](design-v1.md#m22) |
| <a id="t29"></a>**T29** | [TestPostgresManagedStatisticsStore](../../core/trino-main/src/test/java/io/trino/managedstats/TestPostgresManagedStatisticsStore.java)，联调另见 `YT/TestMySqlManagedStatisticsDdl.java` | `testReenableAfterDdl`，`testReenableAfterDdl` | [关闭与再启用](#at29) · 双数据库 | [M08](design-v1.md#m08) [M12](design-v1.md#m12) [M20](design-v1.md#m20) [M21](design-v1.md#m21) |
| <a id="t30"></a>**T30** | `YT/TestMySqlManagedStatisticsTaskRetry.java`、`TestMySqlManagedStatisticsIdentityVerifier.java` | `testBindingAcrossRetries`、`testProtectedPushdownAndRetry`，正式采集待联调 | [执行约束传递](#at30) · 分布式 MySQL 与重试注入 | [M10](design-v1.md#m10) [M16](design-v1.md#m16) [M19](design-v1.md#m19) |

### T11–T30 验证环境与断言

| 组别 | 验证环境 | 输入、观察及判定 |
| --- | --- | --- |
| <a id="at11"></a>[T11 双层开关](#t11) | 插件与集成 | 四种组合分别执行采集、读取及 DDL。仅双开继续准入，其他组合核对原生统计及该范围托管库零连接、零语句 |
| <a id="at12"></a>[T12 表过程注册](#t12) | 真实 MySQL 插件 | 仅在启用的 MySQL catalog 注册。检查不注册与总开关关闭的不同错误，验证双开后执行描述 |
| <a id="at13"></a>[T13 原生兼容](#t13) | JDBC、MySQL、核心回归 | 原生 ANALYZE、源端维护、其他 JDBC、普通查询和同名非托管过程的结果、权限、回调及等待不变 |
| <a id="at14"></a>[T14 参数与默认语义](#t14) | 分析器与 MySQL | 区分缺参、空值、空数组、重复或未知列、错误类型、WHERE。1.3 只接受 ROW_COUNT，1.5 另验 NDV 与单列，非法请求零发号 |
| <a id="at15"></a>[T15 固定账号和权限](#t15) | 真实 MySQL 与访问控制 | W、R 权限等价时同键，R 不能维护。X 异权、跨租户、过滤或掩码拒用。分别撤销过程、整表读、INSERT、维护资格 |
| <a id="at16"></a>[T16 代理与凭据](#t16) | 真实连接与受控注入 | 覆盖认证到原始、原始到当前身份的代理，用户或密码额外凭据、同名覆盖、角色变化、未知身份、透明重连。实际验证失败不得执行采集 SQL 或发布 |
| <a id="at17"></a>[T17 同名重建](#t17) | MySQL 与 PostgreSQL | DROP 后同名同结构重建，所有权限范围的旧记录与迟到任务均无效，新采集可用 |
| <a id="at18"></a>[T18 表与列 DDL](#t18) | 双数据库 | 表重命名覆盖旧名及目标名，删除列、重命名列或支持的结构变更整表换代。核对无关对象 |
| <a id="at19"></a>[T19 schema 与 catalog](#t19) | 静态及动态 catalog | 级联删除、动态 DROP CATALOG 核实全部受影响对象。MySQL 不支持的 schema 改名、静态删除和缺少语法的两类 ALTER CATALOG 保留原生错误 |
| <a id="at20"></a>[T20 采集与 DDL 并发](#t20) | 真实双连接及受控屏障 | 逐项执行下方八种顺序。首验覆盖存储及 DDL，第二验收点接真实采集，涉及查询快照的部分在 1.4 补验 |
| <a id="at21"></a>[T21 DDL 失败](#t21) | 真实双库及故障注入 | 未授权无失效。统计库故障或失效未确认时源端零执行。区分明确未变、已变但回执丢失、状态登记失败，未知保持隔离 |
| <a id="at22"></a>[T22 计划无副作用](#t22) | 分析器、逻辑和分布式计划 | 仅分析、验证、普通 EXPLAIN 不发号、不采集、不发布。拒绝托管 EXPLAIN ANALYZE，验证序列化、打印、匿名化及原生计划 |
| <a id="at23"></a>[T23 聚合执行位置](#t23) | 真实 MySQL | 对照下推与非下推，留存 SQL、计划、源端扫描、返回行数和传输量。冻结表及空表与独立 COUNT 一致 |
| <a id="at24"></a>[T24 资源回收](#t24) | 实际连接及故障注入 | 成功、失败、取消、断线、身份拒绝、连接复用和重试后确认 MySQL、PostgreSQL 连接及执行器名额归还，查询上下文清除 |
| <a id="at25"></a>[T25 提交后取消](#t25) | 受控 future 与 PostgreSQL | 原事务成功但发布排队时取消，写入调用数为零。发布中取消保留取消终态，独立连接验证实际结果 |
| <a id="at26"></a>[T26 结果未知](#t26) | 真实 PostgreSQL、可控时钟 | 模拟提交回执丢失、复核失败、换代、过期及限额饱和。仅原测量只读复核，最多 15 分钟，不延长写预算或补发 |
| <a id="at27"></a>[T27 切换数据源](#t27) | 两个独立 MySQL 实例 | 同名静态 catalog、表名与结构相同，来源改变或不可证时拒绝旧绑定，重新登记换代后才能采集 |
| <a id="at28"></a>[T28 重启恢复](#t28) | PostgreSQL 与协调端重启 | 保留失效和隔离状态，旧操作完成通知不能覆盖新代次。不自动恢复内存测量、不重放未决批次 |
| <a id="at29"></a>[T29 关闭与再启用](#t29) | 双数据库 | 关闭期间执行 DDL，统计库零访问。重新启用前核实实例和对象并换代，禁止旧值自动恢复 |
| <a id="at30"></a>[T30 执行约束传递](#t30) | 分布式 MySQL 与重试注入 | 投影、聚合下推、序列化、重新建连及任务重试后保持身份约束，无法保持则拒绝或禁用该次下推，不能追加逻辑批次 |

<a id="environment"></a>
## 环境和原生对照

| 环境 | 准备与取证 |
| --- | --- |
| 运行基线 | 核对分支、提交、树、merge-base、已跟踪与未跟踪差异。区分总控并行文档及本步代码。保存 JDK 25 实际补丁、Maven wrapper、Docker、CPU/内存、节点数、制品版本与依赖来源。记录运行号、UTC 起止、镜像摘要、数据量、指纹、启动参数和时钟 |
| 实际 Trino | 一协调端、两个 Worker、共享 exchange，沿用验收手册 B 组 TASK 条件及三项自适应关闭设置。加载真实 MySQL 插件、两组相反开关的 catalog、一个非 MySQL JDBC 对照。静态及动态环境分开建立。通过真实客户端提交入口和各条 DDL，保存 queryId、失败码、阶段及实际回调 |
| 实际 MySQL | 两个独立实例，以 8.0.41 为已有对照。隔离复制普通表，另准备空表、视图、分区表、不同大小写、同名同结构、同实例别名与无关表。记录实例标识、列和授权快照、结构变化与实际变更次数，保留原生 `statistics.enabled`。只用实验副本，禁止触碰阶段 0 归档、业务库和留出集 |
| 实际 PostgreSQL | 独立 18 系列，上游对照 18.7。复用现有 001、002。部署者与控制、读、写、观察身份分离。`stats_reader`、`stats_writer` 均不得借用管理权限完成失效。为 M21 验证仅协调端持有的受限控制权限，反测缺权和拒绝。复核 schema、P1-02-R02 异常、锁、在办组、代次、当前统计和序列变化 |
| 身份与观察者 | 分开验证 W、R、X 和仅有原生 DDL 权限者。使用实际访问控制及固定账号，逐项变更权限、过滤和掩码。原生过程拒绝选能明确拒绝该操作的测试访问控制，并保留拒绝调用栈。测试身份注入、时钟、断点及受控 JDBC 回执须显式标注 |
| 零访问证明 | 按运行号隔离协调端角色或实例，清空测试借用基线，观察端用其他身份。分段核对库端连接事件、语句日志或计数增量和客户端工厂计数，覆盖启动、查询、拒绝、DDL、重启与关闭。插入一次双开受管操作作正对照。只看瞬时 `pg_stat_activity` 或只看表未变化均不充分 |

**联调证据分层。** 第一层走生产装配、客户端、真实 Trino Task 及真实双库。第二层在真实库上由受控测试触发 M19 绑定、受保护扫描、M20 登记和 M22 人工行数，供竞态与隔离断言。第三层用测试插件、替身、屏障或连接包裹器精确注入故障。每个结论注明覆盖的层次。真实变更与受控发布可在同一案例交错，但各自记录真实执行边界。注入提交回执丢失要先查明底层实际提交或回滚，再让调用方收到异常并独立复核。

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
## 从采集到业务查询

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

**C　发布后的第一条业务查询。** R 使用另一连接立即执行。选取归档 Q52 已有的单列等值条件，在投影中保留过滤列便于追踪。结果按行多重集与 R 采集前的同一条原生查询比较，含重复行和空值。必须取得本次业务 `queryId` 的实际消费记录。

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

### 分离变量的反例

| 每轮只改变一项 | 判定标准 | 定位 |
| --- | --- | --- |
| W 撤读、撤 `INSERT`、改到受限范围 | 语句各自失败，已发布的适用版本仍可读 | [M09](design-v1.md#m09)、[T05](#t05) |
| 聚合不完整、原事务失败、统计库写失败、提交回执丢失 | 确认未提交则保留旧版。回执不明则按原批次复核，不能观察到部分列组 | [M11](design-v1.md#m11)、[T03](#t03)、[T06](#t06) |
| 两批倒序完成、旧回调重放 | 当前代次不倒退，同批不重复生效 | [M06](design-v1.md#m06)、[T03](#t03) |
| R 读取后换 X，再换回 R | X 不显示、不采用 W 的版本或受限值，R 仍可命中 | [M03](design-v1.md#m03)、[T02](#t02)、[T10](#t10) |
| 切换数据代次、列类型或映射版本 | 旧记录不可复用，重新发布后才恢复 | [M01](design-v1.md#m01)、[T01](#t01)、[T02](#t02) |
| 无记录、响应超过配置预算、非法载荷 | 业务查询按原生完成，无同步补扫，原因可区分 | [M12](design-v1.md#m12)、[T07](#t07) |
| 对象与数据代次不变，查询期间 V2 刷成 V3 | 老查询仍用 V2，新查询取 V3，异权身份均不可共享 | [M12](design-v1.md#m12)、[T07](#t07) |
| 已知零、NDV 越界、受限句柄 | 保留零、冲突整组回退、预计算优先 | [M17](design-v1.md#m17)、[T08](#t08)、[T09](#t09) |
| 再次只采行数 | 新版不带旧 NDV，原生未知字段仍未知 | [M16](design-v1.md#m16)、[T10](#t10) |

**每轮记录**　提交和运行版本、环境摘要、DDL 及前后指纹、双层开关、可信来源版本、数据代次、对象代次、映射版本与脱敏身份、实验标签、会话开关、各语句 `queryId`、采集批次、第一个业务扫描节点、实际采用版本、原始及托管值、实际值、字段来源、策略版本、拒用原因、初始计划、结果摘要、读库次数与耗时。明确区分原生值、托管实测、近似 NDV 和引擎推估。

**恢复与复验**　出现错误结果或越权命中时先停托管读取，保留现场并用相同输入重放 B。发布失败不清空库。对象或权限已变化时撤销对应代次，不得仅因上版完整就继续使用。按失败模块及其直接、间接后继复验，再跑 A–D。五步都必须有正反例，不能用通过单测或计划变快替代终验。

<a id="d11-tests"></a>
## D11 事务、取消与资源释放

按 [D11 方案 A](decisions.md#d11) 和 [M11](design-v1.md#m11) 执行。先用 W 发布 V1。刷新时用受控 future 或同步屏障暂停指定环节，另一连接按完整 K 查询 PostgreSQL。每轮分别记录 Trino 终态、客户端是否收到结果、批次确认结果和库内实际版本。仅断开客户端不能证明服务端已收到取消。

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

**D12、D24 资源边界**　读 1 秒、写 5 秒为已批准的 1.2 单次操作保护，锁等待和回执丢失后的自动复核共用相应剩余时间。分别观测调用方停止等待和资源实际释放。独立未决记录最多保留 15 分钟，测试条数与内存上限、到期、提前确认、重启和迟到回调。只读复核不持有查询上下文、结果页或连接。1.4 另测端到端规划预算。

<a id="scope-cases"></a>
## C3-S 关键反例

使用 LC01–LC12 引用案例。C3-S 的技术选择见 [D27–D32](decisions.md#joint-decisions)。

| 案例 | 责任与关联测试 | 制造条件 | 必须观察到的结果 |
| --- | --- | --- | --- |
| <a id="lc01"></a>LC01 | P1-01 · T01、T02、T15、T16 | DBA 无统计映射但有合法 DDL 权限，另一个用户只能读部分列，第三人有映射但缺 INSERT | DBA 的变更走正确保护。其他用户不能越权采集。不同身份不共享错误统计 |
| <a id="lc02"></a>LC02 | P1-01、P1-03 · T01、T27、T30 | 同物理表双入口，另有同名不同实例。切源后恢复原配置 | 应失效的全部权限键同时失效，无关实例保留。旧句柄、旧目录实例不得复活 |
| <a id="lc03"></a>LC03 | P1-02 · T03、T20、T28 | 快照与登记提交竞争，注入损坏别名、缺失控制行、PG 不可达 | 快照完整或整体拒绝，不得将部分结果标为就绪 |
| <a id="lc04"></a>LC04 | P1-02、P1-03 · T03、T21、T28 | 首次登记提交前回滚、提交成功丢回执、尚未终结、随后进程退出 | 未确认时无扫描、无新发号，热运行保留保护。重启只按核实结果开放 |
| <a id="lc05"></a>LC05 | P1-03 首轮 · T11–T13、T29 | 总开关及 Catalog 开关 00、01、10、11，另测关闭的可写同源别名 | 前三组零 PG 访问，含启动和关闭。双开后仅治理完整的范围就绪。旁路未受限时不启用该对象 |
| <a id="lc06"></a>LC06 | P1-03 首轮 · T17、T18、T20 | 暂停在普通 DDL 已获准尚未发送、观察解析中、转正式保护后，分别加入冲突请求 | 三种结果依次为阻止旧依据登记、撤销原观察、禁止普通放行。无关表不撤销观察 |
| <a id="lc07"></a>LC07 | P1-03 首轮 · T18–T21 | 重命名空目标并发登记、父级 DROP 与子表登记、模拟 M20 少命中或多命中 | 任何一端或前缀不得遗漏，偏差时源端零发送。证据不足时隔离相关范围 |
| <a id="lc08"></a>LC08 | P1-03 首轮 · T20、T24 | 两个不同 ID 在途，先结束其一并重复回调。阻塞 MySQL，同时访问无关表 | 另一操作继续有效。无 PG 控制锁或连接跨源端调用。无关 DDL 不被长锁串行化 |
| <a id="lc09"></a>LC09 | P1-03 首轮 · T20、T21、T28 | 热运行断 PG，另测冷启动断 PG、普通 DDL 发送后杀 Coordinator、重命名丢目标证据 | 热运行证明无关时普通 DDL 成功且 PG 访问为零。受管未确认零发送。冷启动禁止盲放，旧执行未排空不得首次登记 |
| <a id="lc10"></a>LC10 | P1-03 首轮 · T20、T21、T27–T29 | 源端成功后原生回调失败、最终登记回滚与提交丢回执、关闭后换源再启 | 分离源端、原生、统计和客户端四种结果。原操作不重发，旧统计不再采用。按 B+ F01–F17 核验客户端及运维 |
| <a id="lc11"></a>LC11 | P1-03 第二轮 · T04–T06、T14–T16、T22–T24 | 真实表过程、参数拒绝、逐项撤权、原事务失败、双执行位置、真实连接异常 | 合法行数三方一致。拒绝与原事务失败无成功发布。资源回到基线 |
| <a id="lc12"></a>LC12 | P1-03 第二轮 · T06、T20、T25、T26、T30 | 取消、重复回调、提交回执不明、旧代扫描晚于 DDL 返回、Worker 重试 | 原批次不换号，失败不冒充成功，旧代不回填，取消语义不被迟到确认覆盖 |

<a id="feedback-cases"></a>
## B+ 故障矩阵

默认双开、已受管、正常警告容量。成功及警告行假定原生最终成功且终态可达。F11–F14 专测该条件不成立或反馈不可见。每项均记录业务执行次数、PG 全组状态、旧批次可用性、P/F、客户端和运维各自的观测。

| 编号 | 故障位置或业务输入 | 必须观察到的行为 | 主要责任 |
| --- | --- | --- | --- |
| <a id="f01"></a>F01 | 前置失效明确失败 | 请求被拒，MySQL 零发送，无成功类警告 | [P1-02-H01](implementation.md#p1-02-h01)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02) |
| <a id="f02"></a>F02 | 前置提交成功后丢回执 | 拒绝，可能保留在办组。补查后仍零发送 | [P1-02-H01](implementation.md#p1-02-h01)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02) |
| <a id="f03"></a>F03 | MySQL 明确失败 | 原生错误，核实原绑定后使用新代，旧值不复活 | [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) |
| <a id="f04"></a>F04 | 已发出，MySQL 回执未知 | 保留原生异常或取消，整组隔离，不猜测未执行 | [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02)、[P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02) |
| <a id="f05"></a>F05 | 业务与登记均正常 | 正常成功，无待核实警告，核对新代或注销，不额外复核 | [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02)、[P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02) |
| <a id="f06"></a>F06 | 登记已提交，回执丢失，整组复核充分 | 正常成功，原写一次、独立读一次，无重复登记。加测同组一行损坏不能成功确认 | [P1-02-F01](implementation.md#p1-02-f01)–[P1-02-F02](implementation.md#p1-02-f02)、[P1-02-G01](implementation.md#p1-02-g01)–[P1-02-G02](implementation.md#p1-02-g02)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02) |
| <a id="f07"></a>F07 | 最终登记明确回滚 | 原生成功附警告，旧代拒绝，保留保护，匹配隔离后可恢复 | [P1-02-G01](implementation.md#p1-02-g01)–[P1-02-G02](implementation.md#p1-02-g02)、[P1-02-H01](implementation.md#p1-02-h01)、[P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) |
| <a id="f08"></a>F08 | 最终登记未知且 PG 离线 | 原生成功附警告，预算内返回。本地待办和告警有效，不宣称 PG 已隔离 | [P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) |
| <a id="f09"></a>F09 | MySQL 已成功，原生安全回调失败 | 原生错误及真实副作用均可追溯，绝不转成功 | [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) |
| <a id="f10"></a>F10 | 提示已产生，随后清理或自动提交失败 | 原生失败优先，统计待办按事实保留。另测取消胜出 | [P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) |
| <a id="f11"></a>F11 | 客户端忽略警告 | 原生成功，服务端仍发现异常、产生告警并拒绝冲突 | [P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) |
| <a id="f12"></a>F12 | `max-warnings=0` 或已有警告占满 | 客户端可能无专用警告。保护、取证和运维处置不受影响 | [P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) |
| <a id="f13"></a>F13 | 首包超时、终态丢包、代理 502/503/504 | 区分首次 POST 与分页，统计每次请求、QueryId 及实际业务执行。检测到重投则标记链路风险，不能声称恰好一次 | [P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02)、[P1-03-E01](implementation.md#p1-03-e01) |
| <a id="f14"></a>F14 | 收尾提交前、提交后告警前分别杀 Coordinator | 按实际连接结果登记，S1 排空后重建保护。空目标丢失须扩大范围。记录不能还原的历史 | [P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02)、[P1-03-E01](implementation.md#p1-03-e01) |
| <a id="f15"></a>F15 | 后续同表、别名、改名另一端或冲突父 DDL | 新请求明确拒绝，零业务发送，原操作不可被覆盖 | [P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02)、[P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02) |
| <a id="f16"></a>F16 | 热运行时可证明无关的普通 DDL | 原生成功，PG 连接申请和 SQL 均为零。另证无关首次登记可能受限 | [P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) |
| <a id="f17"></a>F17 | 恢复后旧完成、隔离、取消回调迟到 | 拒绝过期操作，不改写新代，不释放后继保护，无重复提示 | [P1-02-H01](implementation.md#p1-02-h01)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02) |
| <a id="f18"></a>F18 | `collect_statistics` 发布未确认 | 继续执行 D11 和 D24，不能以 B+ 报成功 | [P1-03-L04](implementation.md#p1-03-l04)（M11） |

**必须补充的交错**　F06–F08 加入原写仍在提交、读后原写才落定、连接关闭失败、无复核余量、别名部分命中和注销后待办为空。F09–F10 分别在发送前、发送中、业务确认后及收尾时取消。F14 叠加 PG 同时不可达、监测缺样与同名换源。F15 与首次采集观察并发，验证无保护空窗。无授权或不支持的入口需保持原生拒绝和零控制写。

<a id="ddl-races"></a>
## T20 并发顺序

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

<a id="scan-example"></a>
## T08 扫描消费对照

**可手算的断言**　在受控测试中设原生行数 1,000、无原生 NDV、无值域和空值比例，保留单个整数等值过滤。只改变提供的托管 NDV。若为 10，[扫描规则](../../core/trino-main/src/main/java/io/trino/cost/TableScanStatsRule.java#L122)推估空值比例 0.1，[单点选择率](../../core/trino-main/src/main/java/io/trino/cost/StatisticRange.java#L118)为 1/10，[过滤行数](../../core/trino-main/src/main/java/io/trino/cost/ComparisonStatsCalculator.java#L143)应为 90。改为 20 后应为 45。两个样例的基础扫描行数都保持 1,000。T08 用这个对照证明消费，真实表使用当次观测值，不能套用 90 或 45。

<a id="planning-reads"></a>
## 1.4 规划读取与预算

按 [D12](#planning-reads) 和 [M12](design-v1.md#m12) 验证。先用 [T07](#t07) 的受控时钟与调用计数验证边界，再用 [T10](#t10) 的行数场景对接 1.3 真实发布、独立 PostgreSQL 和 MySQL。业务语句保持 B 组 `TASK + SELECT`，各身份与各自的原生对照核对结果。

| 场景与操作 | 通过条件 | 必留证据 |
| --- | --- | --- |
| 关闭读取，再以同一身份打开。重复引用同一张表，触发多个 provider，并在查询中刷新版本 | 关闭时零访问。开启后每个合格键至多一次逻辑读取，枚举无新增访问。旧查询版本不变，新查询可见新发布 | 去重前后键数、批次、统计库访问记录、采用版本 |
| 先消耗部分排队或建连时间，再延迟执行、取回或解码。另一轮在取连接前耗尽全部时间 | 各环节共用原截止时刻。余量耗尽后不再发请求或等待，不重置超时。已固定值不被迟到响应覆盖 | 首次截止时刻、各环节剩余时间、实际停止等待与释放时刻，列出超出预算的样本及原因 |
| 限制可用连接，分别制造队列满、读锁等待、断连和查询取消 | 连接、队列和并发数有界。读取失败时沿用原生估计，无同步补扫。用户取消仍为取消。故障解除后无残留请求、借出连接或查询上下文 | 连接与并发峰值、拒绝或取消原因、客户端和库端回收记录、恢复后新查询 |
| 用原生已知行数的短查询和自连接反复配对，分别测冷连接与稳定复用 | 计划及统计来源可比，保留未命中和命中未采用样本。先验证结果一致，再说明新增规划开销及波动 | 配置、数据规模、并发、预热、重复次数、样本量、规划与端到端 P95、coordinator CPU、读库阻塞时间 |

逐轮按 [M15](design-v1.md#m15) 的 `queryId` 串联读库、选源、扫描与结果。分开记录规划线程停止等待和底层资源实际释放，重叠的等待区间只计一次。对照组与实验组均保留原始值，报告绝对差和相对增幅，基线为零时只报绝对差。

1.4 以预算约束生效、正确回退、资源回收和测量证据齐全为退出条件。不能用 1.2 的锁等待时间替代业务规划实测。具体预算和容量待校准，双模块共享与熔断恢复按[后续阶段](../hbo-design/design-v1.md#planning-reads)复验。

<a id="risks"></a>
## 联合评审风险与责任

| 编号及等级 | 主责 | 必须制造的场景与判据 |
| --- | --- | --- |
| JR01 P0 | 1.1–1.3 | 缺写入别名、坏 JSON、过滤遗漏、快照截断、旧备份。不能用空命中证明无关，拒绝部分就绪，不越界读取关闭域 |
| JR02 P0 | 1.1、1.3 | 前置后换源、重连、大小写及远端映射改变。实际 DBA 连接终点不符零发送，旧代不恢复 |
| JR03 P0 | 1.2–1.4 | 提交 ACTIVE 后丢回执且无法核实。本地仍未决时，解析、发号、发布、读取无新资格。恢复核查不能授权新请求 |
| JR04 P0 | 1.1–1.3 | 普通 DDL 先获资格、O 被撤销、临时保护先安装、旧句柄遇新代。屏障固定顺序，既有对象刷新也不能混绑 |
| JR05 P0 | 1.2、1.3 | 收尾前、提交后告警前杀真实 Coordinator，叠加 PG 离线、空目标和旧写者。未证排空持续冻结，人工恢复后旧回调无效 |
| JR06 P0 | 1.1、1.3 | 关闭的同源可写别名、透传、CREATE、CTAS 临时改名、替换及 TRUNCATE。逐路径证明受控、受限或冻结 |
| JR07 P1 | 1.2 | 预期成员多、少、混合、坏行，注销丢回执，原事务未终结。独立单视图整组核查，旧读视图不得判回滚 |
| JR08 P1 | 1.3 | 无权、IF 无操作、ADD COLUMN COMMENT 已知不支持零控制写。许可后才发现目标变化零发送，原生后置异常不转成功 |
| JR09 P1 | 1.3 | 动态文件删除失败但内存摘除，同配置重建、旧事务引用及重启。分记持久状态，不误删、不误报、不复活 |
| JR10 P1 | 1.3 | 非级联空检查与并发创建、移入交错，级联对子范围全覆盖，无关兄弟表不误封 |
| JR11 P1 | 1.3、终验 | REST、CLI、JDBC 警告忽略、满额、终态失败、首包重投和分页重取。分计 POST、QueryId、调度、前置、发送与生效，服务端独立发现 |
| JR12 P1 | 1.2、1.3 | 慢连接、锁等待、取消、断线、关闭异常、大组与无余量。前置和收尾分别按单次写 5 秒，后者复核至多一次、取 1 秒与各剩余时限最小值并预留清理。无跨源控制库占用 |
| JR13 P1 | 1.4、1.5 | 保留已完成规划证据。新查询、重解析和换源重试不得复用旧统计，未决回退原生，已知零保留 |
| JR14 P2 | P1-00 | 交叉检查 D 编号、任务依赖、源码与测试映射、历史状态、链接和验收点一致性。文档通过不代表研发通过 |

<a id="invariants"></a>
## 独立复核的不变量

INV01–INV08 用于独立复核。<a id="inv08"></a>INV08 的安全冻结和历史可追溯性分开判定。

| 编号 | 不变量 | 反例判据 |
| --- | --- | --- |
| <a id="inv01"></a>INV01 | 涉及受管对象的源端发送必有本次已确认且仍有效的预失效许可 | 出现先发送后确认、丢回执后补发、过期实例发送 |
| <a id="inv02"></a>INV02 | 任何新准入的统计读取与发布都受当前身份及代次约束 | 失效确认之后新读取接受旧批，或旧采集成功覆盖新代 |
| <a id="inv03"></a>INV03 | 原名、目标名、上级范围及已知物理别名具备完整冲突保护 | 空名称占用在办时首次登记成功，或只处理整组中的一部分 |
| <a id="inv04"></a>INV04 | 同一次受控执行资格最多允许一次源端变更发送 | 同一资格发出两次变更，恢复者重放业务 SQL，或把两次独立 POST 当成同一资格 |
| <a id="inv05"></a>INV05 | 关闭范围零控制库访问，原生拒绝不触发统计写入 | 关闭状态出现后台扫描、连接尝试或统计库请求 |
| <a id="inv06"></a>INV06 | 源端未知不得报告已成功，新一代不得被旧回调修改 | 未知被吞为警告、晚到回调清除更高代次占用 |
| <a id="inv07"></a>INV07 | 不在源端等待期间占用控制库事务或连接，不持目录更新锁 | 在可控源端阻塞时仍可见相关事务、锁或池借用 |
| <a id="inv08-a"></a>INV08-A | 缺少完成证据时持续保护，无法划定范围时扩大冻结 | 仅凭超时、重启或旧操作号消失解除隔离 |
| <a id="inv08-b"></a>INV08-B | 独立发现待办及监测失联，保留可查证的当前状态并标明历史缺口 | 只依赖客户端警告，或用当前状态推断某次历史提交成功 |

每项保存注入点与时序、业务请求号至 QueryId 和操作号的关联、MySQL 端执行与生效次数、PG 独立会话前后快照、事务及连接归还、预算、保护范围、客户端实际输出、服务端告警、恢复前后和迟到回调结果。明确区分真实网络故障、提交拦截、伪造回调与进程重启。证据必须脱敏。

特别检查 F11、F12、F14。即使没有任何客户端提示，值班人员也应发现未决或监测失联，能判断冻结范围和下一步。若进程退出导致历史无法归因，验收依据是重启后的安全封闭与当前状态可核实，不得伪造原始结果。

<a id="final"></a>
## 阶段终验

| 编号 | 通过条件 |
| --- | --- |
| A01 | 5 个步骤、22 个模块及原模块增量完成。两项改造独立验收、按序合入、联合回归、P1-03 重建起点、两轮 T2 和各步交付可追溯 |
| A02 | 总体需求、设计和 D1–D43 的现行决策及替代关系与实际实现一致 |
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
| A20 | [SEP 已证实能力和未证实事项](research.md#sep-evidence)与项目实验规则分别可追溯。未经实测不得声称产品内部实现相同 |

结合[灰度条件](operations.md#rollout)单独报告生产准备程度。缺证、失败或不适用逐项说明原因和责任范围。
