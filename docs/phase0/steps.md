# 阶段 0 · 建立可重复的原生对照

**版本 P0-v1，待负责人确认。** 交付物是一条从指定 Trino 提交分出的本地分支，以及能从该分支复查和复跑的 B、A 对照。执行顺序为 S01 至 S09。每一步的命令见[执行手册](commands.md)，实际发生的操作见[操作记录](operations.md)。

## 起点与待确认选择

| 项目 | 依据或待确认值 |
| --- | --- |
| 源码 | 设计第 8 节的 0.1、0.2 和第 9 节。设计指定长期维护的 fork。已核实 `master` 在 `dbe38e991110a12c90b899fe07137aa99ca4b0aa`，`pom.xml` 版本为 `485-SNAPSHOT`。 |
| 分支 | **新建 `AQP/phase0-native`**，直接从上述完整 SHA 创建。负责人已说明现有 `baseline` 专属其他功能。最终保存到本地 Git。 |
| 设计留档 | 当前 `docs/hbo-design/design-v1.md` 和 `requirements.md` 是未跟踪文件。S01 按已核对的 SHA-256 将原文复制到新分支的 `docs/phase0/inputs/`，使另一检出也能核对当时的要求。 |
| 建议实验条件 | 本机 macOS arm64，原生 Trino 1 个 coordinator、2 个独立 worker JVM，独立 MySQL `8.0.41` 容器，共享实验专用 exchange 目录。`tpcds.sf1` 的三张表按所列投影实际装入 MySQL。正式 B/A 用同一份装载后原生统计。 |
| 建议采样 | 一次只发一条 SQL。固定热缓存协议，每个模板和组预热 2 次。B 单独测 20 轮，随后对正式 B/A 再做 20 轮交替顺序的配对。单动作诊断另记。 |
| 建议时间切分 | 使用预先登记的 TPC-DS **回放事件时间**。校准在切点前，留出的两条 SQL 在切点后。真实生产到达时间未找到。本阶段只校验留出文件的身份和摘要，首次执行留到设计规定的阶段。 |

实验环境有以下三种可行部署。打分为设计判断，3 表示最适合本次复现，1 表示限制较多。性能一栏说明能解释的测量边界，分值均非实测。

| 部署候选 | 真实 MySQL / TASK / AQP | 单独测 coordinator CPU | 本机复现 | 成本、维护与性能风险 |
| --- | ---: | ---: | ---: | --- |
| 本机三个 JVM + 容器 MySQL（推荐） | 3 | 3 | 3 | 复用仓库发行包和插件，在同一台机器控制输入。开销是三个堆和一次源码构建。各进程共享宿主 CPU、磁盘，结论适用于该拓扑。 |
| 单 Trino JVM 同时承担 coordinator 和 worker + 容器 MySQL | 3 | 1 | 3 | 资源和维护成本最低，适合规则与结果核对。进程 CPU 含 worker 执行开销，分布式性能解释力有限。 |
| 专用多机集群 + 独立 MySQL | 3 | 3 | 1 | 能观测物理网络和分机资源，部署、版本对齐及共享 exchange 的成本最高。跨机计数器也需核对口径。 |

如果目标改为真实跨主机网络性能，且有可独占的同版本集群，推荐会转为第三种。如果只能提供一个 JVM，第二种可完成规则复现，需先就 CPU 指标及性能验收范围取得确认。下列操作按第一种编写。

## 步骤与验收

| 步骤 | 执行操作 | 必须通过的检查与保存位置 |
| --- | --- | --- |
| **S01　冻结方案，创建独立分支** | 收到负责人对 P0-v1 的确认，记录原话和时间。核对设计摘要、起点、新分支名和目标目录。从固定 SHA 建新工作树，复制已批准的三份文档和设计输入，在新分支提交协议。 | 新分支名、第一笔提交的父 SHA、设计 SHA-256 均相符。首次记录放入 `operations.md`。后续操作均在新工作树。 |
| **S02　固定环境和本轮身份** | 记录 JDK、Maven、OS、CPU、内存、Docker 客户端/服务端、磁盘和端口。为本轮分配唯一目录，固定时区、进程数、堆、并行度、MySQL 镜像平台及 digest。 | 端口空闲，Docker 可用，JDK 满足仓库要求。所有后续命令可用同一 `RUN`、路径和版本回查。保存 `runs/<RUN>/env/`。 |
| **S03　构建并建立上游测试基线** | 在新树用专属 Maven 本地库构建 `trino-server-core`、MySQL 和 TPC-DS 插件，运行已有的四个定向配置/规则/计划测试。 | 构建退出码 0，四个测试类各有实际执行且无失败的 Surefire 报告，归档包及插件有摘要。出现失败记录为该 SHA 的实测结果，暂停。保存 `build/`。 |
| **S04　启动隔离集群并验证采集链路** | 启动独立 MySQL、coordinator、两个 worker。全节点装载同一发行包、catalog 和共享 exchange。用本轮采集器跑节点检查、`SHOW SESSION` 和一个 `TASK` 查询。 | 观察到一个 coordinator、两个 worker，版本一致。同一个业务查询能取回结果、终态 `QueryInfo`、阶段计划及必需指标。保存 `env/` 和 `checks/`。 |
| **S05　冻结数据、统计、SQL 和顺序** | 在独立 schema 导入 `date_dim`、`item`、`store_sales` 的固定列。各表核对行数和无序行校验和，做一次 MySQL 原生 `ANALYZE TABLE`。保存 DDL、`SHOW STATS`、校准和时间留出清单、SQL 摘要。 | 生成器和实际 MySQL 表的指纹相等。数据与统计冻结完成。回放切点两侧的样本互斥，正式负载只读校准集。保存 `inputs/`、`sql/` 和本轮 `data/`。 |
| **S06　执行 0.1 原生 B** | 显式关闭 AQP 总开关和两个动作。对 MySQL 小查询 S、TPC-DS Join 查询 Q 各存初始分布式计划、结果及资源指标，先预热后连续测量。 | 每模板 20 个正式观测，单列所有失败。结果对齐同数据的参考查询。原始样本可重算端到端耗时、规划时间和 CPU 的自然波动。**本步验收通过才开始 0.2。** 保存 `b/`。 |
| **S07　执行 0.2 的单动作诊断** | 同一受控 SQL、阈值及初始规划，按 B、J（仅 Join）、P（仅分区数）、A（两项）顺序运行。D 为有触发机会的 Join，S 为无此机会的小查询。 | 两种单动作配置都有实际查询记录，结果一致。至少一个实际触发和一个在动作开启时实际无触发的样例，每例可追到 `queryId`、初始与终态计划。保存 `diag/` 和动作证据表。 |
| **S08　完成 0.2 的原生 A 与配对复测** | 回到正式 B 的数据、阈值及初始规划条件，仅显式打开 AQP 总开关和两项动作。先预热，再以 B/A、A/B 交替顺序配对回放 S、Q。 | 每模板 20 对 B/A，按轮次匹配。两组结果和初始计划结构可比，逐次登记每项动作。正式阈值下的零触发也是观测结果。前后数据、统计指纹一致。保存 `paired/`。 |
| **S09　复核、归档及保存分支** | 重算结果、波动和配对统计，从一个正例和一个反例的原始文件复核动作。核查留出集执行次数，提交证据，从该提交独立导出并复算，在冻结环境中复跑 B/A 和诊断样例。随后停止本轮进程并保存复跑收据。 | `report.md` 可沿相对路径回到每次实测。`SHA256SUMS` 校验通过，所有新增或变更路径均在 `docs/phase0/`，固定起点是新分支祖先，新树工作区干净。记录 Git 提交及验证命令。 |

表内 `env/`、`build/`、`checks/`、`data/`、`b/`、`diag/`、`paired/`、`report.md` 均相对于新分支的 `docs/phase0/runs/<RUN>/`。`inputs/`、`sql/` 和将从手册提取的 `tools/` 在 `docs/phase0/`。JVM 安装、Maven 缓存、MySQL 数据文件和 exchange 临时页使用专属运行目录。复跑所需的配置、SQL、命令和实测证据均随分支保存。

## 对照口径

下表三列依次对应 `fault_tolerant_execution_adaptive_query_planning_enabled`、`fault_tolerant_execution_adaptive_join_reordering_enabled`、`fault_tolerant_execution_runtime_adaptive_partitioning_enabled`。所有测量均为 `retry_policy=TASK` 的 `SELECT`。在该提交中，三个开关的默认值分别为 `true / false / false`。[session 属性](../../core/trino-main/src/main/java/io/trino/SystemSessionProperties.java) · [默认值测试](../../core/trino-main/src/test/java/io/trino/execution/TestQueryManagerConfig.java)

| 条件 | AQP 总开关 | Join 翻转 | 提高分区数 | 用途 |
| --- | --- | --- | --- | --- |
| B | false | false | false | 原生初始规划和波动基准 |
| J | true | true | false | 只诊断 Join 翻转 |
| P | true | false | true | 只诊断分区数调整 |
| A | true | true | true | 原生 AQP 对照 |

- **正式样本**用该版本原生 Join 顺序、分布和动作阈值。**诊断样本**预先固定 `PARTITIONED`、Join 的书写顺序及较小的原生门槛，在该诊断配置内做四组对照。手册列出每个实际 session 值。正式测量与诊断各自汇总。
- **Join 证据**看同一 Join 的键、输入表、原探测侧/构建侧和实际执行方向。原构建侧需同时严格超过绝对门槛及比例门槛。**分区数证据**看对应 hash exchange 的旧值和新值、关联 fragment 与已执行 stage；可用同一 `queryId` 的原生日志补强。保留 reused fragment 的来源。**反例**要求终态计划完整、相同结果、两项动作均无相应变化，并写明适用条件。只看到开关、单测、`EXPLAIN`、耗时变化或缺失终态计划，均不足以判定动作。[Join 规则](../../core/trino-main/src/main/java/io/trino/sql/planner/iterative/rule/AdaptiveReorderPartitionedJoin.java) · [分区规则](../../core/trino-main/src/main/java/io/trino/sql/planner/optimizations/AdaptivePartitioning.java) · [运行时计划节点](../../core/trino-main/src/main/java/io/trino/sql/planner/plan/AdaptivePlanNode.java)
- **时间与资源**保存客户端提交到结果取尽的单调时钟差，另存服务端 `elapsedTime`、`queuedTime`、`planningTime`、`executionTime`。保留原值和单位，阶段时钟按 Trino 定义，可有重叠。`totalCpuTime` 转核秒，`peakTaskTotalMemory` 转字节；单列 `planningCpuTime` 和 coordinator 进程 CPU 增量，后者包含该进程的后台活动。记录失败、重试和失败尝试的开销。[QueryStats](../../core/trino-main/src/main/java/io/trino/execution/QueryStats.java)
- **网络**分开记内部交换和外部 MySQL。`internalNetworkInputDataSize` 保留 Trino 的内部输入字节口径；若无法验证为物理传输量，物理网络列填 `NA`。MySQL 基础 `JdbcPageSource.getCompletedBytes()` 固定返回 `0`，用该计数器无法核定源端传输字节，填 `NA` 并注明原因。可归属、口径一致的有效计数才进入网络比较。[JDBC 页源](../../plugin/trino-base-jdbc/src/main/java/io/trino/plugin/jdbc/JdbcPageSource.java)
- **汇总**按模板给样本数、失败数、min、P50、P95、max、端到端 MAD 和逐对 `A−B`；分位数用最近秩 `ceil(p×n)`。另给等模板权重的配对相对变化和整批时间、CPU。正负例与自然波动是阶段 0 的交付，收益、权重及退化阈值待实测后另行确定。跨 catalog 的性能验证随设计后续接入开展。

## 执行及变更授权

批准后，实际每一步追加至新分支的 `operations.md`。记录执行人、含时区的起止时间、步骤版本、工作目录、原命令及参数、退出码、关键输出和证据相对路径。批量回放逐条记录标签、SQL、session、`queryId` 和结果，包括失败样本。预期结果只写在步骤中。

**实际操作、输入、命令、环境或结果一旦偏离批准步骤，立即停在当前编号。** 保存已发生的事实和错误，登记偏差编号、受影响的样本、拟修改的步骤和复验范围，发给负责人。收到明确同意后先更新本文件和执行手册的版本与变更记录，再从批准的编号继续。旧版本和失败证据保留。任何新阈值、替代环境、额外尝试或样本剔除都走这个流程。

| 版本 | 状态 | 变更 |
| --- | --- | --- |
| P0-v1 | 待确认 | 初稿，纳入负责人关于新建专用基线分支的说明。 |
