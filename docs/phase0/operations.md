# 阶段 0 · 实际操作记录

**当前状态：P0-v1 待负责人确认。** 此页先登记编写和核对步骤的工作。实验台账在确认后从 S01 起追加。[步骤与验收](steps.md) · [执行命令](commands.md)

## 本轮准备实录

日期为 2026-12-09（Asia/Shanghai），执行者为 Codex。并行只读检索按派发顺序列在下方；工具未为每条检索提供墙钟起止时间，保留退出码及实际观察。时间核对工具在编写期间返回 `2026-12-09 13:46:53 UTC`，即北京时间 21:46:53。

| 编号 | 已执行的操作 | 实际结果与依据 |
| --- | --- | --- |
| R01 | 在 `/Users/yangyf/Documents/Codex` 查找设计与仓库约定，核对 Git 状态、分支与工作树。 | 设计位于 `trino/docs/hbo-design/`。`trino` 当前分支 `master`，HEAD 为 `dbe38e991110a12c90b899fe07137aa99ca4b0aa`。初始未跟踪内容是设计目录。首次盘点看到现有 `baseline` 指向 `17328825f46ce6f757c5b09f69498cd2b9db35f6`。 |
| R02 | 阅读设计、需求、`AGENTS.md`、README、贡献与开发说明，检查 Maven 构建、CI 和测试树。 | 设计第 8 节 0.1 先于 0.2，第 9 节定义 B 与 A。需求第 11 项已确认长期维护 fork；仓库要求 Java 25.0.1+。设计和需求的 SHA-256 已实际计算并写入手册 S01。 |
| R03 | 核对原生开关、两项动作的门槛、调度器重规划入口、原生规则测试、MySQL 测试镜像和 TPC-DS 查询。 | `TestQueryManagerConfig` 默认总开关 true、两个动作 false。`TestingMySqlServer.DEFAULT_IMAGE_8` 为 `mysql:8.0.41`。Q52、Q55 文件存在。本轮只读 SQL 文本。 |
| R04 | 核对查询客户端协议、终态接口、`QueryInfo`、`StagesInfo`、`StageInfo`、`PlanFragment`、`QueryStats` 和 JDBC 计量。 | 该提交用 `GET /v1/query/{queryId}` 取终态，阶段在 `stages.stages[]`。`peakTaskTotalMemory`、`planningCpuTime`、`totalCpuTime` 及内部输入字节字段来自源码。基础 `JdbcPageSource.getCompletedBytes()` 固定返回 0。阶段和计量的运行时可用性留在 S04 验证。 |
| R05 | 检查本机可执行文件、JDK 清单、架构及已有构建目录。 | `uname -m` 返回 `arm64`，`/usr/libexec/java_home -V` 列出 Temurin 25.0.4。找到 git、java、docker、python3、jq。`sysctl -n hw.memsize hw.ncpu` 在本轮沙箱返回 `Operation not permitted`。两个目标模块的 `target` 目录未找到。Docker daemon、可用资源和镜像可用性待 S02 实测。 |
| R06 | 接收负责人补充要求，重新核对规划的分支起点。 | 负责人原话“当前baseline分支是另外一个功能的基线，不要使用该分支，重新建立一个基线分支”。拟用 `git worktree add -b hbo/phase0-native … dbe38e991110a12c90b899fe07137aa99ca4b0aa`。本条是对计划的修订。 |
| R07 | 用 `apply_patch` 在 `trino/doc/phase0/` 写入 `steps.md` 和 `commands.md`；依源码校正节点就绪检查、描述符下限、日志收存、逐样本计划证据及归档顺序。 | 写入对象是 Markdown。`collect.py`、`summary.py` 和启动、测量命令当前是手册内的代码块。`git worktree add`、`git commit`、构建、服务启动和查询回放均待批准。 |
| R08 | 用 `apply_patch` 写入本页，整理已运行命令和退出码，并提供后续的台账和偏差登记格式。 | 当前三份规划记录均位于指定的单数路径 `doc/phase0/`。 |
| R09 | 用 `python3` 编译手册的 Python 示例，以 `bash -n` 检查 Bash 代码块，核对步骤号、文件链接、设计摘要、属性名及四组开关。第一次自检退出 1。 | 自检的正则把只读命令 `git merge-base` 匹配成 `git merge`。将检查改为匹配完整 Git 子命令；同时在手册补记 Python 前置版本、台账状态更新和校验输出的位置。第二次自检退出 0，结果见下方。 |
| R10 | 运行 Git 状态、分支和差异检查，清点记录目录，并用 `apply_patch` 追加实际验证结果。 | HEAD 为设计 SHA，分支为 `master`。`git branch --list hbo/phase0-native` 输出为空。相较最初状态，只增加本目录三份 Markdown。已跟踪文件差异和索引差异检查均退出 0。 |
| R11 | 从本页逐字提取最终校验命令并执行，同时检查台账标题唯一、001–146 的命令记录完整，复查 `git status --short --branch --untracked-files=all`。 | 两项检查均退出 0。设计核对、步骤与实录编写、静态交付核验三项准备工作均为**完成**。S01–S09 等待负责人确认。 |

核对中出现过以下路径或命令差异。`testing/trino-product-tests-launcher/src/main/java`、`StageGraphInfo.java`、`core/docker/bin/run-trino` 和猜测的 `src/assembly/*` 路径在该树未找到。实际采用 `testing/trino-product-tests`、`StagesInfo.java`、`core/docker/Dockerfile` 和 `src/main/provisio` 核实布局。两次配置/统计文件的通配符也未展开，后来直接读取 `JdbcStatisticsConfig` 和 `MySqlClient`。管道末端的 `head` 等可能返回 0；下方 rc 为整条 shell 命令的退出码。无匹配的检索只作为查找过程。

已记录两次交付前的校验器修正。第一次把只读的 `git merge-base` 匹配成 `git merge`，改为按完整子命令匹配后通过。随后从本页复制校验命令时检测到文本替换损坏了正则行，返回 `SyntaxError: unterminated string literal`。已按原始命令逐字恢复台账和校验器。

<details>
<summary>逐条只读命令及实际退出码</summary>

001–003 在 `/Users/yangyf/Documents/Codex` 运行。其余在 `/Users/yangyf/Documents/Codex/trino`。关键输出已列入上表。

```text
001  rc=0  pwd
002  rc=0  ls -A
003  rc=0  rg --files --hidden -g '!.git' -g '**/docs/hbo-design/design-v1.md' -g 'AGENTS.md'
004  rc=0  cat AGENTS.md
005  rc=0  cat docs/hbo-design/design-v1.md
006  rc=0  ls -A
007  rc=0  ls -A docs/hbo-design
008  rc=0  git status --short --branch --untracked-files=normal
009  rc=0  git worktree list --porcelain
010  rc=0  rg -n '^##|^###|0\.1|0\.2|第一个可复用|B 基线|A 仅原生|每轮四组|验收计入' docs/hbo-design/design-v1.md
011  rc=0  cat docs/hbo-design/requirements.md
012  rc=0  cat README.md
013  rc=0  rg --files --hidden -g '!.git' -g '*CONTRIBUT*' -g 'DEVELOPMENT.md' -g 'ci.yml' -g '*tpcds*' -g '*fault*' testing/trino-product-tests-launcher/src/main/java .github | rg -i 'contribut|development|ci\.yml|envmultinode.*(mysql|fault)|tpcds'
014  rc=0  ls -A testing
015  rc=0  git log -1 --format='%H %s' baseline
016  rc=0  git branch --list
017  rc=0  sed -n '90,115p' docs/hbo-design/design-v1.md
018  rc=0  cat .github/CONTRIBUTING.md
019  rc=0  sed -n '1,116p' .github/DEVELOPMENT.md
020  rc=0  rg -n 'mvnw|check-commit|test.*suite|tests:' .github/workflows/ci.yml
021  rc=0  rg -n 'maven.compiler.release|<version>485-SNAPSHOT|trino-server|trino-cli|trino-mysql' pom.xml
022  rc=0  head -n 35 mvnw
023  rc=0  rg --files | rg '(Env(Multinode|Singlenode).*(Mysql|MySql|Fault)|TestAdaptive.*(Join|Partition|Planner)|Test.*FaultTolerant.*(MySql|Mysql)|TestMySql.*Fault|TestingMySqlServer|adaptive.*\.md|fault-tolerant-execution\.md|trino-server.*/.*Dockerfile|trino-server.*/.*build.*sh|[Tt]pcdsQueryRunner|/q[0-9]+(\.sql|\.template)$)' | head -125
024  rc=0  rg -n 'adaptive.*(plann|reorder|partition)' core/trino-main/src/main/java/io/trino/SystemSessionProperties.java core/trino-main/src/main/java/io/trino/execution/QueryManagerConfig.java
025  rc=0  ls -A core/trino-server
026  rc=0  cat .java-version
027  rc=0  rg -l 'FAULT_TOLERANT_EXECUTION_ADAPTIVE_JOIN_REORDERING_MIN_SIZE_THRESHOLD|fault_tolerant_execution_adaptive_join_reordering_min_size_threshold' testing core/trino-main/src/test | head -60
028  rc=0  rg --files testing/trino-faulttolerant-tests | rg -i 'adaptive|tpcds|mysql|pom'
029  rc=0  rg --files | rg '(docker/(build|Dockerfile)|/docker-build|Env(Multinode|Singlenode).*(Mysql|MySql|Fault)|docker-compose\.yml|compose\.yaml)' | head -75
030  rc=0  rg -n 'mysql:|MySQLContainer|DEFAULT_TAG|IMAGE|public TestingMySqlServer' plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestingMySqlServer.java
031  rc=0  rg -n 'peakTask|CpuTime|PhysicalInput|InternalNetwork|PlanningTime|ElapsedTime|QueuedTime|ExecutionTime' core/trino-main/src/main/java/io/trino/execution/QueryStats.java
032  rc=0  rg -n 'class QueryResource|@Path|prun|QueryInfo getQueryInfo|Response getQueryInfo' core/trino-main/src/main/java/io/trino/server/QueryResource.java
033  rc=0  rg -n 'queryInfoUrl|fullFinalQueryInfo|prun|stageInfo|outputStage' core/trino-main/src/main/java/io/trino/execution/QueryInfo.java
034  rc=0  rg -n 'file:|local file|exchange-manager.name|exchange.base-directories|retry-policy|MySQL' docs/src/main/sphinx/admin/fault-tolerant-execution.md
035  rc=0  rg -n '(sf1|tiny|split|deterministic)' docs/src/main/sphinx/connector/tpcds.md
036  rc=0  rg -n 'testcontainers|docker|25\.0|jdk|## Building' .github/DEVELOPMENT.md README.md | head -30
037  rc=0  command -v git java docker python3 jq
038  rc=0  rg -n 'get.*Stage|StageInfo|stageGraph|JsonProperty\("(stage|plan)|queryStats|finalQueryInfo' core/trino-main/src/main/java/io/trino/execution/QueryInfo.java core/trino-main/src/main/java/io/trino/execution/StageInfo.java
039  rc=0  cat core/trino-main/src/main/java/io/trino/execution/StageInfo.java | head -170
040  rc=2  rg -n 'FRAGMENT|fragment|JsonProperty|isFinal' core/trino-main/src/main/java/io/trino/execution/StageGraphInfo.java
041  rc=0  rg -n 'default|Adaptive|adaptive' core/trino-main/src/test/java/io/trino/execution/TestQueryManagerConfig.java | head -60
042  rc=0  sed -n '90,235p' core/trino-main/src/main/java/io/trino/sql/planner/optimizations/AdaptivePartitioning.java
043  rc=0  sed -n '80,237p' core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/AdaptiveReorderPartitionedJoin.java
044  rc=0  rg -n 'adaptive|Adaptive' core/trino-main/src/test/java/io/trino/sql/planner/TestAdaptivePlanner.java | head -70
045  rc=0  cat testing/trino-product-tests/src/test/resources/sql-tests/testcases/tpcds/q52.sql
046  rc=0  sed -n '1,180p' core/docker/build.sh
047  rc=0  rg -n 'name|select|peak|cpu' core/trino-main/src/main/java/io/trino/server/QueryResource.java | head -35
048  rc=0  sed -n '231,267p' .github/DEVELOPMENT.md
049  rc=0  rg -n 'artifactId>trino-|assembly|packaging' core/trino-server-core/pom.xml core/trino-server-core/src/assembly/* core/trino-server/pom.xml | rg 'trino-(mysql|tpcds|exchange-filesystem|server|plugin-toolkit)|assembly' | head -70
050  rc=0  rg --files core/docker/default core/docker/bin core/trino-server-core core/trino-server/src | head -80
051  rc=0  cat core/trino-main/src/main/java/io/trino/execution/StagesInfo.java | head -110
052  rc=0  rg -n 'retry polic|fault.tolerant|fault.tolerant execution|WITH \(' docs/src/main/sphinx/connector/mysql.md docs/src/main/sphinx/connector/tpcds.md | head -35
053  rc=1  cat core/docker/default/etc/config.properties core/docker/default/etc/node.properties core/docker/bin/run-trino
054  rc=0  rg -n -- '--etc-dir|--data-dir|launcher (run|start)|node\.data-dir|jvm.config' docs/src/main/sphinx/installation/deployment.md | head -35
055  rc=0  rg -n 'initialPlan|currentPlan|JsonProperty' core/trino-main/src/main/java/io/trino/sql/planner/plan/AdaptivePlanNode.java
056  rc=0  rg -n 'min.*partition.count|max.*partition.count|join_reordering_strategy|join_distribution_type' core/trino-main/src/main/java/io/trino/SystemSessionProperties.java | head -32
057  rc=0  rg -n 'getCompletedBytes|return 0' plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java
058  rc=0  sed -n '650,670p' docs/src/main/sphinx/admin/fault-tolerant-execution.md
059  rc=0  uname -m
060  rc=0  rg -n 'getPlanRepresentation|JsonRepresentation|partitionCount|partitioningScheme|jsonRepresentation' core/trino-main/src/main/java/io/trino/sql/planner/PlanFragment.java | head -40
061  rc=0  cat core/trino-server-core/src/main/provisio/trino-core.xml core/trino-server/src/main/provisio/trino.xml | head -170
062  rc=0  cat core/docker/default/etc/jvm.config
063  rc=0  sed -n '116,242p' docs/src/main/sphinx/installation/deployment.md
064  rc=0  rg -n 'plugin.dir|plugin.bundles|plugin\.dir' core/trino-main/src/main/java/io/trino/server docs/src/main/sphinx | head -30
065  rc=0  rg -n 'getPlan|toString|jsonRepresentation|JsonProperty|JsonIgnore' core/trino-main/src/main/java/io/trino/sql/planner/PlanFragment.java | head -60
066  rc=0  rg -n 'debugAdaptivePlanner|isDebugAdaptivePlanner|Initial plan|Adaptive plan|adaptivePlan|changed.*fragment' core/trino-main/src/main/java/io/trino/sql/planner/AdaptivePlanner.java core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java | head -50
067  rc=0  rg -n 'get.*PartitionCount\(|MinDataSize|MaxDataSize|Min\(' core/trino-main/src/main/java/io/trino/execution/QueryManagerConfig.java | tail -75
068  rc=0  sed -n '954,1022p;1043,1084p' core/trino-main/src/main/java/io/trino/SystemSessionProperties.java
069  rc=0  cat testing/trino-product-tests/src/test/resources/sql-tests/testcases/tpcds/q19.sql | head -55
070  rc=0  /usr/libexec/java_home -V
071  rc=1  sysctl -n hw.memsize hw.ncpu
072  rc=0  shasum -a 256 docs/hbo-design/design-v1.md docs/hbo-design/requirements.md
073  rc=0  git rev-parse --show-toplevel HEAD
074  rc=0  sed -n '92,117p' core/trino-main/src/main/java/io/trino/server/QueryResource.java
075  rc=0  rg -n 'QueryInfo prune|pruneQueryInfo\(|pruneDigests|pruneFinishedQueryInfo|pruneExpiredQueryInfo' core/trino-main/src/main/java/io/trino/execution/QueryStateMachine.java core/trino-main/src/main/java/io/trino/execution/QueryTracker.java core/trino-main/src/main/java/io/trino/execution/SqlQueryExecution.java
076  rc=0  rg -n 'FROM|COPY|ENTRYPOINT|CMD|trino|USER' core/docker/Dockerfile | tail -55
077  rc=0  rg -n 'cache-ttl|join-pushdown|statistics.enabled' docs/src/main/sphinx/connector/mysql.md docs/src/main/sphinx/connector/{mysql*,*jdbc*} plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcMetadataConfig.java | head -30
078  rc=0  rg -n 'task\.memory|task-memory|headroom|reserved-system-pool' core/trino-main/src/main/java/io/trino/memory/{MemoryManagerConfig,NodeMemoryConfig}.java
079  rc=0  sed -n '1184,1235p' core/trino-main/src/main/java/io/trino/execution/scheduler/faulttolerant/EventDrivenFaultTolerantQueryScheduler.java
080  rc=0  rg -n 'default.*[Ss]cale|[Tt]iny|double getScaleFactor' plugin/trino-tpcds/src/main/java/io/trino/plugin/tpcds/TpcdsMetadata.java
081  rc=0  rg -n 'isAllowInsecure|allow-insecure|server.authentication.type' docs/src/main/sphinx/admin/properties-http-server* core/trino-main/src/main/java/io/trino/server/security/SecurityConfig.java
082  rc=0  rg -n 'ENV:|env\.' docs/src/main/sphinx/security/secrets.md | head -20
083  rc=0  rg -n 'ADAPTIVE|processCpuTime|peakTaskTotalMemory|totalCpuTime' core/trino-main/src/main/java/io/trino/event/QueryMonitor.java | head -30
084  rc=0  cat testing/trino-product-tests/src/test/resources/sql-tests/testcases/tpcds/q55.sql
085  rc=0  rg -n 'JOIN_PUSHDOWN_ENABLED|join_pushdown_enabled' plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc | head -20
086  rc=0  rg -n 'node.version|nodeVersion|@@|CAST\(' docs/src/main/sphinx/connector/system.md | head -22
087  rc=0  rg -n 'nextUri|X-Trino-Session|X-Trino-Catalog|POST /v1/statement|X-Trino-User' docs/src/main/sphinx/develop/client-protocol.md | head -28
088  rc=0  rg -n 'getFullQueryInfo|toStageInfo|PlanFragment.*Without|without.*Plan|without.*Catalog' core/trino-main/src/main/java/io/trino/execution/{StageStateMachine,SqlStage,QueryStateMachine}.java | head -55
089  rc=0  rg -n 'case-insensitive|hash.*partition|pushdown' plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java | head -15
090  rc=0  rg -n 'tpcds|mysql' core/trino-server/src/main/provisio/trino.xml | head -16
091  rc=0  ls -A core/trino-main/src/test/java/io/trino/sql/planner/optimizations | head -18
092  rc=0  rg -n 'fault-tolerant-execution-task-memory|fault-tolerant-execution-coordinator-task-memory|exchange.' docs/src/main/sphinx/admin/fault-tolerant-execution.md | head -26
093  rc=0  sed -n '194,261p' core/trino-main/src/main/java/io/trino/sql/planner/PlanFragment.java
094  rc=0  rg -n 'server\.address|internal-address|http-server\.http\.port|retry-policy.allowed' docs/src/main/sphinx/admin/properties-http-server.md docs/src/main/sphinx/admin/fault-tolerant-execution.md | head -24
095  rc=0  rg -n 'getInternalNetworkInputDataSize\(|internalNetworkInputDataSize\(' core/trino-main/src/main/java/io/trino/execution/{QueryStats,StageStateMachine}.java | head -20
096  rc=0  sed -n '66,91p' docs/src/main/sphinx/admin/fault-tolerant-execution.md
097  rc=0  rg -n 'sorted|rows\(|row\(' docs/src/main/sphinx/functions/aggregate.md | rg -i 'checksum|order' | head -10
098  rc=0  rg -n 'dataSizeProperty\(|RUNTIME_ADAPTIVE_PARTITIONING_(ENABLED|MAX_TASK_SIZE|PARTITION_COUNT)' core/trino-main/src/main/java/io/trino/SystemSessionProperties.java | rg '99[0-9]:|100[0-9]:|101[01]:'
099  rc=0  rg -n 'TIME_ZONE|TRINO_TIME_ZONE|X-Trino-Time-Zone|X-Trino-TimeZone' client/trino-client/src/main/java/io/trino/client/ProtocolHeaders.java docs/src/main/sphinx/develop/client-protocol.md
100  rc=0  git status --porcelain=v1 --untracked-files=all -- docs/hbo-design doc/phase0
101  rc=0  sed -n '68,98p' docs/src/main/sphinx/installation/plugins.md
102  rc=0  rg -n 'trino-plugin|artifactId>trino-(mysql|tpcds)' plugin/trino-{mysql,tpcds}/pom.xml
103  rc=0  rg -n 'launcher.*(--data-dir|--etc-dir|--pid-file)|node\.internal-address|node\.bind-ip' core/docker testing/trino-product-tests docs/src/main/sphinx | head -40
104  rc=0  rg -n 'async-profiler|darwin|Mac OS|Java.*(25|version)|\b25\.0' core/trino-main/src/main/java/io/trino/server/TrinoSystemRequirements.java README.md
105  rc=0  rg -n 'SplitCount|splits-per-node|scale-factor|TINY_SCALE' plugin/trino-tpcds/src/main/java/io/trino/plugin/tpcds/{TpcdsMetadata,TpcdsConfig}.java
106  rc=0  rg -n -i 'checksums?|order-insensitive' docs/src/main/sphinx/functions/aggregate.md | head -12
107  rc=0  rg -n 'get.*Time\(|toBytes|class.*Distribution' core/trino-main/src/main/java/io/trino/execution/QueryStats.java | head -18
108  rc=1  ls -A core/trino-server-core/target plugin/trino-mysql/target
109  rc=0  rg -n 'systemProperties|[Cc]atalogProperties' core/trino-main/src/main/java/io/trino/SessionRepresentation.java | head -18
110  rc=0  sed -n '20,65p' plugin/trino-tpcds/src/main/java/io/trino/plugin/tpcds/TpcdsConfig.java
111  rc=0  rg -n 'getDefaultCatalog|activeCatalogs|without.*(Properties|Catalogs|Secrets)|prune.*(Stage|Plan)' core/trino-main/src/main/java/io/trino/execution/{QueryStateMachine,StageStateMachine}.java | tail -26
112  rc=0  rg -n 'retry policy|RetryPolicy|supports.*retry' plugin/trino-tpcds/src/main/java/io/trino/plugin/tpcds/TpcdsMetadata.java docs/src/main/sphinx/connector/mysql.md | head -10
113  rc=0  rg -n 'JsonProperty|record ServerInfo|isStarting|NodeVersion' client/trino-client/src/main/java/io/trino/client/ServerInfo.java
114  rc=0  rg -n 'create.*Column|node_id|coordinator|active|state' core/trino-main/src/main/java/io/trino/connector/system/NodeSystemTable.java
115  rc=0  rg -n 'drop.*failed|without.*Properties|without.*Json|prune|new StageInfo' core/trino-main/src/main/java/io/trino/execution/{StageStateMachine,SqlStage}.java | tail -38
116  rc=0  rg -n 'class .*NodeResource|@Path\("/v1/node|@Path\("/ui/api/worker' core/trino-main/src/main/java/io/trino/server
117  rc=0  rg -n 'var/log|server.log|data directory' docs/src/main/sphinx/installation/deployment.md | tail -20
118  rc=1  rg -n '\s+$' docs/hbo-design
119  rc=0  rg -n 'run the server|launcher|G1|Too few|file descriptors' core/trino-main/src/main/java/io/trino/server/TrinoSystemRequirements.java | head -30
120  rc=0  rg -n 'getSession|JsonProperty|class QueryInfo|class SessionRepresentation' core/trino-main/src/main/java/io/trino/execution/QueryInfo.java | head -30
121  rc=0  rg -n 'getConnectorId|getName\(|identifier|statistics-enabled' plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/{MySqlConfig,MySqlClient}.java | rg -i 'statistic|histogram' | head -20
122  rc=0  cat core/trino-main/src/main/java/io/trino/server/NodeResource.java
123  rc=0  sed -n '330,366p' docs/src/main/sphinx/installation/deployment.md
124  rc=0  sed -n '665,690p' core/trino-main/src/main/java/io/trino/execution/StageStateMachine.java
125  rc=0  sed -n '48,58p' core/trino-main/src/main/java/io/trino/connector/system/NodeSystemTable.java
126  rc=0  rg -n 'MIN_FILE_DESCRIPTORS|REQUIRED_JAVA_VERSION' core/trino-main/src/main/java/io/trino/server/TrinoSystemRequirements.java
127  rc=0  rg -n 'clientCapabilities|CLIENT_CAPABILITIES|PATH capab|parameterized|toClientTypeSignature' core/trino-main/src/main/java/io/trino/server/protocol/Query.java | head -24
128  rc=0  sed -n '145,171p;204,218p' core/trino-main/src/main/java/io/trino/sql/planner/AdaptivePlanner.java
129  rc=0  rg -n 'getTableStatistics|isStatisticsEnabled|isStatisticsEnabled\(' plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java | head -15
130  rc=0  rg --files /Users/yangyf/.m2/repository/io/airlift/launcher | rg '(bin.tar.gz|properties.tar.gz)$' | head -12
131  rc=0  rg -n 'dep.launcher.version|dep.airlift.version' pom.xml | head -10
132  rc=0  sed -n '1250,1302p' plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/MySqlClient.java
133  rc=0  rg -n 'coordinator.*taskMemory|faultTolerantExecutionTaskMemory' core/trino-main/src/main/java/io/trino/memory/MemoryManagerConfig.java | head -20
134  rc=0  rg -n 'information_schema|session.default_catalog|retry_policy' core/trino-main/src/main/java/io/trino/SessionRepresentation.java | head -12
135  rc=0  rg -n 'statisticsEnabled|statistics.enabled' plugin/trino-mysql/src/main/java/io/trino/plugin/mysql plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc | rg -i 'config|MySqlClient.java' | head -26
136  rc=0  rg -n 'dep.launcher.version' core/trino-server-core/pom.xml /Users/yangyf/.m2/repository/io/airlift/airbase/*/*.pom | tail -12
137  rc=0  rg -n '^    (public|private).*|retry' core/trino-main/src/main/java/io/trino/execution/QueryStats.java | rg -i 'retr|failedTasks|failedCpuTime' | head -16
138  rc=0  rg -n 'stats_enabled|statistics.enabled|statistics-enabled' docs/src/main/sphinx/connector/mysql.md docs/src/main/sphinx/connector/*statistics*.fragment | head -20
139  rc=0  sed -n '1,18p' pom.xml
140  rc=0  cat plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcStatisticsConfig.java | tail -24
141  rc=0  tar -tzf /Users/yangyf/.m2/repository/io/airlift/launcher/323/launcher-323-bin.tar.gz | head -20
142  rc=0  rg -n '(log.path|log.output|log.max-size)' docs/src/main/sphinx/admin/logging.md docs/src/main/sphinx/admin/properties-logging.md
143  rc=0  rg -l 'getColumnIndexStatistics|getColumnHistograms' plugin/trino-mysql/src/main/java | sort
144  rc=0  rg -n 'getTableRows|getColumnIndexStatistics|getColumnHistograms|mysql\.innodb|information_schema\.' plugin/trino-mysql/src/main/java/io/trino/plugin/mysql/*Statistics* | head -40
145  rc=0  rg -n 'node.internal-address|server.log|fork' core/trino-main/src/main/java/io/trino/server/TrinoSystemRequirements.java | head -10
146  rc=0  wc -l doc/phase0/steps.md doc/phase0/commands.md
```

</details>

<details>
<summary>文档交付核验的实际命令</summary>

工作目录为 `/Users/yangyf/Documents/Codex/trino`。修正后的原始检查命令如下。检查直接解析 Markdown，Bash 只运行 `-n`，Python 样例只编译。

```bash
python3 - <<'PY'
import ast, hashlib, re, subprocess
from pathlib import Path
p = Path("doc/phase0")
steps, cmd, ops = [(p / f).read_text() for f in ("steps.md", "commands.md", "operations.md")]
ids = [f"S{i:02}" for i in range(1, 10)]
assert re.findall(r'^\| \*\*(S\d\d)　', steps, re.M) == ids
assert re.findall(r'^## (S\d\d)　', cmd, re.M) == ids
names = set()
for doc in (steps, cmd, ops):
    for dest in re.findall(r'\[[^\]\n]+\]\(([^)\n]+)\)', doc):
        assert (p / dest.split("#")[0]).is_file(), dest
        names.add(dest)
blocks = re.findall(r'^\x60{3}bash\n(.*?)^\x60{3}$', cmd, re.M|re.S)
for body in blocks:
    subprocess.run(["bash", "-n"], input=body, text=True, check=True)
pyblocks = re.findall(r"^[^\n]*python3[^\n]*<<'PY'\n(.*?)^PY$", cmd, re.M|re.S)
for body in pyblocks:
    compile(body, "<heredoc>", "exec")
scripts = dict(re.findall(r'^~~~python\n# (\w+\.py)\n(.*?)^~~~$', cmd, re.M|re.S))
assert set(scripts) == {"collect.py","summary.py"}
for name, source in scripts.items():
    compile(source, name, "exec")
    assert re.findall(r"^~~~python\n# " + re.escape(name) + r"\n(.*?)^~~~$", cmd, re.M|re.S) == [source]
flags = next(node.value for node in ast.parse(scripts["collect.py"]).body if isinstance(node,ast.Assign) and any(getattr(target,"id",None)=="flags" for target in node.targets))
assert ast.literal_eval(flags) == {"B":(False,False,False),"J":(True,True,False),"P":(True,False,True),"A":(True,True,True)}
properties = Path("core/trino-main/src/main/java/io/trino/SystemSessionProperties.java").read_text()
keys = set(re.findall(r'"((?:fault_tolerant_execution_|join_distribution_type|join_reordering_strategy|debug_adaptive_planner|retry_policy)[a-z_]*)":',scripts["collect.py"]))
for key in keys:
    assert f'"{key}"' in properties, key
fixture = Path("testing/trino-product-tests/src/test/resources/sql-tests/testcases/tpcds")
for name in ("q52.sql","q55.sql"):
    assert (fixture/name).is_file()
assert (fixture/"q52.sql").read_text().count('"i_manager_id" = 1') == 1
for name in ("design-v1.md","requirements.md"):
    assert hashlib.sha256((Path("docs/hbo-design")/name).read_bytes()).hexdigest() in cmd
assert 'git worktree add -b "$BR" "$WT" "$BASE"' in cmd and 'BR=hbo/phase0-native' in cmd
assert not any(re.search(r'\bgit (?:switch|checkout|merge|rebase|reset|push)(?=\s|$)', body) for body in blocks)
for file in p.glob("*.md"):
    assert all(line == line.rstrip() for line in file.read_text().splitlines()), file
print(f"PASS {len(ids)} steps, {len(blocks)} Bash blocks, {len(pyblocks)} Python heredocs, {len(scripts)} embedded tools, {len(keys)} native session properties, {len(names)} unique local links, 2 design hashes, B/J/P/A matrix")
PY
```

```text
PASS 9 steps, 13 Bash blocks, 5 Python heredocs, 2 embedded tools, 13 native session properties, 22 unique local links, 2 design hashes, B/J/P/A matrix
rc=0  git status --porcelain=v1 --branch --untracked-files=all
rc=0  git branch --show-current
rc=0  git branch --list hbo/phase0-native
rc=0  git rev-parse HEAD
rc=0  rg --files --hidden doc/phase0 | sort
rc=0  git diff --exit-code -- .
rc=0  git diff --cached --exit-code
rc=0  git status --short --branch --untracked-files=all
rc=0  rg -n '文档交付核验|执行台账|pyblocks =|blocks = re|CHECKBODY|^INVENTORY$|^TAIL$|^PASS |^</details>' doc/phase0/operations.md
rc=0  cat doc/phase0/operations.md
```

状态检查列出的未跟踪文件为本目录三份文档和最初已存在的两份设计输入。准备阶段的验收为核对设计与仓库、编写步骤及实录、交付前检查。实验须在负责人确认后从 S01 开始。

</details>

## 执行台账（从负责人确认起填写）

每条操作在发生后登记。首次建树的命令在新树建立后补入本表。长输出写入对应 `runs/<RUN>/` 文件，以相对路径引用。命令组按手册编号登记实际逐条命令、替换过的变量、返回码和时间；批量 SQL 用 `sample.json`、`request.sql`、`info.json.gz` 明细与台账关联。若命令失败，先保留已有输出、错误原文、最后一次成功操作，以及已启动的本轮进程。密码值仅以环境变量名记录。

| 记录号 / 步骤 / 版本 | 确认原话或变更编号 | 执行者 / 起止时间（含时区） | 工作目录 / 实际命令 / 参数来源 | 退出码 / 观察结果 / 证据路径 | 验收结果 |
| --- | --- | --- | --- | --- | --- |

## 偏差与版本变更（发生后填写）

| 偏差号 / 步骤 | 原步骤 / 实际发生的事与原始证据 | 影响的样本 | 拟修改内容及复验范围 | 负责人确认原话 / 时间 | 修订版本 / 恢复位置 |
| --- | --- | --- | --- | --- | --- |

实际偏离批准步骤时停在该编号，保留现场。确认原话和修订后的步骤均已登记后，再开始获准的后续操作。
