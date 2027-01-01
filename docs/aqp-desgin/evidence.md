# 证据台账｜哪些版本实际测过

[阶段 1 目录](README.md)　·　本页摘录既有实测和批准记录。整理时未重跑 Java、数据库或集群实验，本次仅校验可用文件的完整性。

## 历史材料的可用范围

项目外归档批次 `20270101T010417Z` 已核对现存证据的文件摘要及恢复副本。下列四个早期目录未在本次检查的工作区及同级资料中找到。相关结论保留原文档记载，不计为原始日志复核通过。

- `target/p1-01-review/20261213T092856Z/`
- `target/p1-01/20261213T094959Z/`
- `target/p1-02/20261219T103644Z/`
- `target/p1-02/20261219T170817Z-R01/`

同级 `P1-01-evidence.CQucyW/` 的原生 T0 记录为 `20261213T081241Z`，不可替代其他运行号。以下各轮按实测时的环境、命令和版本解读。

## 历史提交索引

| 轮次 | 版本关系 | 证据定位 |
| --- | --- | --- |
| 初始文档 | `ba9150705165 → de89d841e17c → b7e30ef33426` | 本地合入，文档 CI 例外仅本次有效 |
| 研发前原生基线 | `b7e30ef33426` | `20261213T092856Z`，474 通过，5 跳过 |
| 首次 1.1 | `9ed3a8c66a7c → e02c9f2d11a8 → 97573d417558 → d0d3d47affdd` | [首次验收](#p1-01-tests) |
| 首次 1.2 | `0b8d849b7df4 → 3d5385a8249b → 58a455619da3 → 368a4a0c39ac` | [存储与 P1-02-R01](#p1-02-results) |
| 1.1 身份迭代 | `7263aabe2246 → 4fa80d9a0791 → 210b1d0f8cab → 45b2255bfcb8`，合入 `d99a5a87a796` | [身份](#p1-01-iteration) · [34 文件](code-map.md#scope-files) |
| 1.2 控制迭代 | `d99a5a87a796 → ee76884c1440 → 9be0705ab1e6` 退回。`a533cc8e3562 → eb7b62551d4d` 复验确认，合入 `6236ac968ca4` | [首次送审](#store-iteration) · [P1-02-R02](#store-delivery) · [七文件](code-map.md#store-files) |

箭头表示相关版本顺序，详查父提交须使用本地历史。上轮两项集成按各自本地 CI 例外执行。最后四组归档按身份、存储、P1-02-R02、联合顺序分别为 321、160、159、125 份，含 XML 190、80、72、66 份。运行轮次之间有重复，测试通过数不累加。

<a id="baseline"></a>
## 阶段 0 原生归档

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

[候选表](decisions.md#d1)中的 `mysql.phase0.item` 归档行指纹为 `97972E36CC45A151`，原生行数为 `18000.0`，四列统计均为空。Q52 的 `item` 扫描已有 `constraint on [i_manager_id]` 且估计行数为 `?`，因此必须保留下推前后两条取证路径。重建环境后先复核实际值。不得使用留出集 H1、H2 调试。

<a id="prep-t0"></a>
### 原生对照的运行统计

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

五项既有跳过的方法与原因见[逐项对照](#skip-history)。

<a id="p1-01-tests"></a>
## 首次 1.1

2026-12-13，`feature/phase1-statistics-scope`。Temurin 25.0.4、Trino 485-SNAPSHOT、Maven 3.9.16、Docker 29.10.1，MySQL 8.0.41 arm64 镜像摘要与[准入复核](#prep-t0)一致。日志位于本地 `target/p1-01/20261213T094959Z/`，未提交构建产物。源码与方法按[代码清单](code-map.md#original)核对。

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

<a id="p1-02-results"></a>
## 首次 1.2 与 P1-02-R01

下表轮次对应本机 `target/p1-02/20261219T103644Z/` 下的同名 `.log` 和 `.exit`。早期轮次按当时代码执行，累计用例不重复相加。方法、场景和预期见 [T03 映射](acceptance.md#t03)。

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
### P1-02-R01 复验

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

**结果**　修复提交 `b937dce61be0bde8a12eae3d0669cf3d44d0da88`。对照首轮 523 项 Surefire 用例，逐类、逐方法比较次数和状态，原 518 项通过及 5 项跳过保持一致，仅新增上述 3 项通过。原测试只替换一个冲突输入，未删除或弱化断言。见 `comparison.json`、[源码与测试映射](code-map.md#store-fix-01)。定向 `verify` 生成的 JAR 中 `Batch` 与本轮编译产物一致，见 `package.txt`。本地证据清单见 `SHA256SUMS`。SpotBugs 与 PMD 按现有构建配置未执行。本次按整改通知不执行远端 CI。

**剩余边界**　格式校验无法证明 UUID 的生成来源或识别被替换成另一个合法 UUID 的数据。合法同代异批仍按冲突处理。未迁移或清理现存数据库记录。首次验收暂不通过，后续交付结论见[合入记录](#p1-02-merge)。

<a id="p1-02-merge"></a>
### 首轮集成回归

**前置回归**　P1-00 在 `58a455619da3` 重跑[七模块 T2 命令](#p1-02-results)。该提交与 `368a4a0c39ac` 仅差 7 份文档。MySQL 8.0.41、PostgreSQL 18.7、pgJDBC 42.7.15。退出码 0，7 个模块、19 类 526 项，521 通过、5 既有跳过、0 失败、0 错误。T01、T02、T03 分别为 6、16、17 项，均通过。持锁读写单次为 914 和 4,515 毫秒，满足 D12 存储预算。

**证据与边界**　本机 `target/p1-00-review.Y040O3/` 的 `trees.txt`、`T2.log`、`T2.exit`、`summary.json` 记录版本、日志摘要及逐方法结果。与[合入轮次](#p1-02-merge)按类、方法、次数及状态对比一致。未执行远端 CI。这一轮只验证 M01–M07，不计作 1.3 的改前 T0、真实托管采集或关闭时零访问证据。

<a id="p1-01-iteration"></a>
## 1.1 身份、实际连接与重试

**环境**　Trino 485-SNAPSHOT、Temurin 25.0.4、Maven 3.9.16、macOS 26.7.3 arm64、Docker 29.10.1。MySQL 8.0.41 镜像 `mysql@sha256:bf577825b52ab281d6281fb281eabbfdc73507eda8f2c2745790251533ef0306`，PostgreSQL 18.7 镜像 `postgres@sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579`，PostgreSQL JDBC 42.7.15。仅使用隔离容器及测试表。

**证据位置**　仓库本地 `target/p1-01/20261229T151655Z/`。`start.txt` 记录准入快照。下表每个名称对应 `.cmd`、`.meta`、`.log`、`.exit` 和本轮复制的 XML。`summary.json` 按类及用例记录计数、跳过、失败和摘要。`SHA256SUMS` 用于核对。目录为构建产物，清理 target 前需保留。旧验收见[首次 1.1](#p1-01-tests)。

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

<a id="i07"></a>
**额外认证错误**　`testJwtWithJwkAuthenticator`、`testJwtAndOAuth2AuthenticatorsSeparation`、`testJwtWithRefreshTokensForOAuth2Enabled` 在读取本机测试 JWK 时失败。原始和当前日志中均出现服务端 `Deflater has been closed` 及客户端 EOF。已核对两轮错误方法完全一致，尚未定位底层原因。这三项不能计为通过，也未调整测试或认证配置绕开。P1-00 可先用下方安全类命令复核环境。

| 组别 | 方法与数据 | 本轮观察及边界 |
| --- | --- | --- |
| T01、T02、T03 | `TestMySqlManagedStatisticsMetadata` 6 项、`TestManagedStatisticsScope` 16 项、配置 2 项、真实 PostgreSQL 存储 17 项 | 原表绑定和直接投影、V1 隔离、W/R/X 的字节与缓存一致性、17 个原存储测试均通过。T03 使用受控对象版本，没有 002 控制表。 |
| T15 | `testControlledIdentities`、`testMappingCannotGrantAccess` | 两行冻结表 `scope_item`，W、R、X 原生计数 2、2、1。W/R 同键，R 维护被拒，X 过滤、掩码、缺列均拒用。实际文件访问控制配合测试认证证明，另用 Trino 测试访问控制分别撤 W 的 INSERT、单列读，改清单撤维护资格，均拒绝。 |
| T16 | `testDirectAuthentication`、`testSelfAssertion`、`testCredentialOverride`、`testUnknownProviderCannotClaimFixedCredentials`、`testReusedConnectionRoleDrift`、`testProxyAndUnknownIdentity` | 两段代理和返回同名、无证明、同名凭据配置、密码覆盖及未知提供器拒用。复用连接上真实执行 SET ROLE 检出角色变化。MySQL 代理字段异常是受控注入。 |
| T24、T27 | `testUnsafeReconnectAndCancellation`、`testDisconnectBeforeExecution`、`testSameNameDifferentServer`、`testProtectedStatisticsRequireVerifiedConnection` | 实际 MySQL 连接，关闭页源模拟取消，执行前断线、透明重连、错实例和复用拒绝均核对关闭或拒绝。错误实例不会准备扫描 SQL。未声称完整请求取消或跨库发布已验。 |
| T30 | `testProtectedPushdownAndRetry`、`testBindingAcrossRetries` | 先在页源层做投影、聚合、JSON 及新客户端重放。再用测试 catalog、文件系统 exchange、1 个 Coordinator 和 2 个 Worker，禁止 Coordinator 扫描。`T2-verify` 查询 `20261229_194503_00000_szpp3` 在已核验连接上注入一次故障，真实 TASK 换连接重试后 COUNT 为 2。查询 `20261229_194515_00001_szpp3` 在投影重试时切换至另一 MySQL 的同名同结构单行表，连接被拒绝并关闭。未注册正式过程，未发号。 |

<a id="key-vectors"></a>
### K V2 固定向量

以 [TestManagedStatisticsScope](../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsScope.java) 的 `testScopeIsolation`、`testInvalidatedGeneration` 为准。W 维护、R 读取，时间为 `2026-12-13T00:00:00Z`，有效期一小时。逻辑表 `tpch.item`，原列按顺序为 `i_item_sk bigint`、`i_manager_id bigint`。列指纹对列名、类型 ID 依次按下述文本规则编码后取 SHA-256。

首字节 `02`。每个字段先写 1 字节标签。`00` 表示缺省且无后续长度。其余字段写 4 字节大端字节数，再跟内容。`01` 为 UTF-8，`02` 为原始二进制，`03` 为 UUID 的 16 字节（高位在前），`04` 为 8 字节大端正整数。空字符串与缺省分开。字段依次如下。

| 顺序 | 内容 | 基准输入 |
| --- | --- | --- |
| 1–6 | 集群、租户、可见范围、映射、行策略、列掩码 | `cluster-1`、`tenant-1`、`full`、`version-1`、`rows-1`、`masks-1` |
| 7–10 | 模式、授权账户、活动角色、catalog 实例 | `FIXED`、`mysql-reader@%`、`NONE`、`mysql:normal:v1` |
| 11–16 | 远端三分量、数据代次、范围、列指纹 | `tpch`、缺省、`item`、`load-1`、`FULL_TABLE`、32 字节摘要 |
| 17–20 | 来源版本、实例 UUID、对象 UUID、对象代次 | `source-1`、`00000000-0000-0000-0000-000000000001`、`00000000-0000-0000-0000-000000000002`、`1` |

| 输入变化 | 预期 | 完整 282 字节的 SHA-256 |
| --- | --- | --- |
| W、R 共用基准 | 同键 | `536e6a92764998e55b88b8ca6d39c53b5f5dd90035c847404abc2c1c2797d960` |
| 仅对象代次为 2 | 异键 | `416a7626e6e9971f0bb7f71a6f71f3883c2c574edaa2e15daace9085d676fec2` |
| 仅 X 租户为 `tenant-2` | 异键 | `fa1449e78e4982422ce1af9e6b5af216882ce5f9a1f68c4438b5034527d0b4d0` |
| 来源改为 `source-2`，按新来源提供匹配的受控对象 | 异键 | `53335f72c1455c40883502d02f944c79facd67e12bc008f4e971fd17819c57a4` |

摘要仅供校验，存储和缓存使用 `ScopeKey.encoded()` 完整字节。V1 不可自动升级。用户名、维护资格、句柄、SQL、采集批次均不编码。独立 Python 编码器与十六进制样本在运行目录 `vectors.py`、`vectors.txt`。上述 UUID 是测试输入。换源后仍拿旧 `ObjectVersion` 会得到 `OBJECT_MISMATCH`。

<a id="store-iteration"></a>
## 1.2 控制迭代首次送审

归档 `target/p1-02/20261230T013804Z/`。原反例及本轮范围如下。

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

<a id="skip-history"></a>
**五项跳过**　`TestAnalyzer.testInWithNumericTypes` 数值拓宽禁用。`TestMySqlTableStatisticsMySql8Histograms` 的 `testAverageColumnLength` 未报告列长、`testPartitionedTable` 未实现、`testMaterializedView` 原用例主动中止且未注明原因、`testNotAnalyzed` 因 MySQL 自动统计中止。P1-01 的 I07 三项 JWK 错误属于另跑的安全类，不计入上述结果，留给独立联合复测。

<a id="store-delivery"></a>
## P1-02-R02 整改、复验和交付

归档 `target/p1-02/20261230T021334Z-R02/`。负责人已确认关闭 P1-02-R02，保留首次编译问题与原生产代码的数据库反例。

**基线与环境**　原分支 `feature/phase1-statistics-store`，原实测 `ee76884c14403eac98805b4100144486ba615a7f` 到首次送审 `9be0705ab1e6659137c13a7247f0b06e3fae8a99` 仅六份文档。本轮 T0 以该送审提交为准。只从指定 origin 获取引用，P1-01 仍为 `45b2255bfcb8`。本地 `develop` 及共同基线 `d99a5a87a7960b05354ada93b20268c430e7178a` 未动。修复及干净实测提交 `a533cc8e3562a9c52d1265fbd71fac4bd399bc88`，之后仅更新交接文档。环境和镜像摘要见 `env`，与[控制迭代首次送审](#store-iteration)一致。独立容器实际运行 PostgreSQL 18.7、pgJDBC 42.7.15，owner 原样执行 001、002。测试用同一受控绑定经 M03 构造 `tpch.item` 和 `tpch.other` 两个独立对象的 K。权限、时钟、对象名和行数为夹具。数据库读写、事务、锁和独立连接观测均真实，损坏更新和提交边界异常为测试注入。未执行源端 DDL。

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
| `testLostFinalRegistrationReceipt` 两组 | 两组已可区分，保留为回归对照 | 同一异常下，独立观测已提交为 `ACTIVE / 2 / NULL`，已回滚为 `INVALIDATING / 2 / 原操作 ID`。两组旧键均不可读，复核为 `INVALIDATED`。仅在办组经隔离、核实后恢复，迟到通知被拒。见[处理顺序](operations.md#receipt) |

**复查范围**　原 T03、P1-02-R01 全保留。同代合法冲突、旧代 `SUPERSEDED`、缺行、零与受限角色均复跑。T17–T21 覆盖重建、别名、范围、清理后迟到、失效与发布的双向屏障及登记异常。T2 中发布先取得锁时 PostgreSQL PID 256 阻塞 257，发布成功后失效。失效先取得锁时 269 阻塞 271，发布返回 `INVALIDATED`。T26–T29 复跑原测量只读复核、换源、管理器重建、迟到通知与重新启用。定向 verify 中锁等待读 910 毫秒、写 4,519 毫秒，控制锁下预留 4,511 毫秒、失效 4,510 毫秒。独立 `pg_stat_activity` 观察者确认每个新增场景结束后其他客户端为 0。本轮未重启实际集群，原数据库重启证据仍在[控制迭代首次送审](#store-iteration)。

<a id="joint-review"></a>
## 上轮联合回归与旧准入

以下通过结论限当时已交付接口。后续新增工作按[本轮门槛](acceptance.md#joint-gates)重新取证。

**准入通过。** 本地 `develop` 实测提交 `6236ac968ca4a98ed96fac7e47c5042a7a97d6d7`，Trino 485-SNAPSHOT。证据根目录为 `target/p1-00/20261230T0230Z-joint/`，125 份文件含 66 份 XML，按 `SHA256SUMS` 核对。各轮有重叠，不相加。下表退出码来自各目录的 `exit`。

| 目录 | 退出码 | 实测与判定 |
| --- | --- | --- |
| `original7` | 0 | 七模块 19 类 552 项，547 通过、5 既有跳过。历史 526 项逐方法保留，新增 26 项通过。首次运行中断、另一次因 Docker 未启动而初始化失败，保留两次日志，恢复后同命令重跑 |
| `T2` | 0 | 八模块 33 类 617 项，612 通过、5 既有跳过，零失败和错误。覆盖原七模块和 1.1 的 591 项，方法、次数、状态与 P1-02-R02 全部一致 |
| `verify` | 0 | 存储 40、迁移恢复 3 项全过。Checkstyle 零违规，JAR 两份 SQL、五个关键类与 P1-02-R02 一致。持锁读 908 ms、写 4,520 ms。默认配置跳过 JaCoCo、SpotBugs、PMD |
| `I07` | 1 | 单跑 `TestResourceSecurity`，23 通过、3 项 JWK 错误。与 1.1 的 `auth-control`、`T2-security` 同方法同状态。单列保留，根因未定，不计入 T2 或新增通过项 |
| `joint` | 0 | 双 Worker、MySQL 8.0.41、PostgreSQL 18.7。W 可维护，R 可读但不能维护，X 因行过滤被拒。见下方联调边界 |

**双库证据**　`Joint.java` 使用受控认证、实际源端连接及权限检查。可信绑定定位登记对象，控制表签发代次，W/R 的 K V2 在本组输入下均为 314 字节且相等。驱动将真实 `SELECT count(*)` 的 2 行结果作为测量发布，R 回读 2，独立连接核对。直接调用对象变更接口并清理旧行，代次 1 → 2，旧预留被拒，迟到批次返回 `INVALIDATED`，统计物理行数为 0。预检补齐 JDK 向量模块后在合入点重跑，以 `joint/log` 为准。未验证真实表过程、引擎 DDL 拦截、D11 或 CBO 采用。

**重建证据**　`merge.txt`、`entry-before.txt`、`entry-after.txt` 记录两次合入和[分支重建](#joint-review)。旧尖端 `a86968e469ad` 无独有提交，七份文档保留。重建时新尖端、共同基线和 `develop` 一致，双向独有提交均为 0，文件差异为空。`summary.txt` 和 `audit.log` 分别记录逐方法对照与当时文档审计。
