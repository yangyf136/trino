# 阶段 1　工程实施与交接

[技术设计](design-v1.md) · **工程实施** · [研发进度](progress.md) · [技术决策](decisions.md) · [测试验收](acceptance.md) · [编号规范](#numbering)

本页依据[总体设计的交付顺序](../hbo-design/design-v1.md#phase-1)、[仓库要求](../../AGENTS.md)与[代码管理规范](../code-manage.md)组织。实施策略变化时更新本页。实际分支、提交、完成情况与遗留事项见[研发进度](progress.md)。

**执行范围**　按 [Q1–Q7](decisions.md#approved) 与 [D13–D26](decisions.md#sep-decisions) 执行。1.1–1.5 五步交付，M01–M22 分模块测试，P1-06 独立验收。依 [D25 最新安排](decisions.md#scope-delivery)，先合入 1.1，再由 1.2 原分支从合入点开始迭代。待 1.2 合入并联合复验后重建 1.3 分支。见[交接顺序与两个验收点](#iteration)。可直接复制 [P1-01 迭代提示词](#prompt-p1-01) 和 [P1-02 迭代提示词](#prompt-p1-02)。

| 查什么 | 记录位置 | 维护时机 |
| --- | --- | --- |
| 架构、模块契约、文件与方法 | [技术设计](design-v1.md#mapping) | 实现落点或设计变化时 |
| 流程、分支和聊天交接 | 本页 | 实施策略变化时 |
| 实际分支、提交、依赖与遗留项 | [研发进度](progress.md#deps) | 每个模块完成、受阻或步骤交接时 |
| 重大决策、取舍与确认范围 | [决策历史](decisions.md#history) | 每次重要决策后 |
| 基线、实际结论、运行号与脱敏证据 | [测试验收](acceptance.md#results) | 每轮测试或验收后 |

<a id="numbering"></a>

## 阶段 1 编号规范

按前缀查类别，按完整编号查具体条目。下表列出阶段 1 已使用的编号范围。决策是否获批查[决策历史](decisions.md#history)，模块是否交付查[进度台账](progress.md#deps)，测试是否通过查[实测证据](acceptance.md#results)。

| 编号 | 含义 | 查阅位置与示例 |
| --- | --- | --- |
| `1.1`–`1.5` | 交付步骤，按“阶段.步骤”书写 | [五步实施顺序](#steps)中的 1.3 是 MySQL 托管行数采集。引用文档章节时写“第 1.3 节” |
| `P1-00`–`P1-06` | 阶段 1 的聊天编号（Phase 1） | [聊天分工](#chats)中 P1-00 负责总控，P1-01 至 P1-05 依次负责五步研发，P1-06 负责独立验收 |
| `P1-PREP`、`PREP-01`–`PREP-09` | 研发准备及其检查项（Preparation） | [准备清单](progress.md#prep)中的 PREP-08 核对原生测试基线 |
| `Q1`–`Q7` | 工程实施方案中提请负责人确认的议题（Question） | [工程实施决策](decisions.md#approved)保留原议题号，Q6、Q7 分别对应技术决策 D7、D8 |
| `D1`–`D26` | 技术决策（Decision） | [决策编号速查](decisions.md#decision-index)列出每项取舍及其依据 |
| `M01`–`M22` | 功能模块（Module） | [模块台账](progress.md#deps)按 M 编号关联直接依赖、设计、代码、测试与提交 |
| `N01`–`N23` | 新增代码或数据库对象（New） | [附录 A.1](design-v1.md#n01)中的 N05 对应统计库建表脚本 |
| `C01`–`C25` | 修改已有代码或配置（Change） | [附录 A.2](design-v1.md#c01)中的 C08 对应查询状态机的提交回调 |
| `R01`–`R10` | 复用已有调用点（Reuse） | [附录 A.3](design-v1.md#r01)中的 R06 标出统计写入调用链，供核对与回归 |
| `T0`–`T3` | 测试层次（Test），表示何时验证 | [测试层次](acceptance.md#test-levels)依次为改造前基线、模块定向测试、步骤集成回归、阶段独立验收 |
| `T01`–`T30` | 测试组（Test），表示验证哪些行为 | [附录 A.4](design-v1.md#test-map)按组列出测试类、方法和断言。一个组可跨多个模块或步骤 |
| `I01`–`I10` | 遗留事项（Issue） | [问题台账](progress.md#issues)记录影响、解除条件及复验依据 |
| `A01`–`A20` | 阶段终验条目（Acceptance） | [独立验收清单](acceptance.md#final)中的 A11 要求关闭托管功能后统计库零访问 |

**登记与引用**　各类独立编号。新增条目沿用同类格式顺序追加，已引用的编号在改名、迁移或关闭后保留。D、Q 的序号不补零，M、N、C、R、I、A 和测试组使用两位序号。跨文档引用时保留前导零、连字符和所属步骤。

- **测试层次、测试组与轮次**　`T1` 指模块定向测试，`T01` 指 MySQL 对象识别与列绑定测试组。[T0-04](acceptance.md#prep-t0) 是基线测试的第 4 次执行，与测试组 [T04](design-v1.md#t04) 分开记录。
- **带聊天编号的记录**　[P1-00-01](decisions.md#history) 是总控的文档基线记录。[P1-02-R01](acceptance.md#p1-02-r01) 是步骤 1.2 的批次 ID 校验整改，单独的 [R01](design-v1.md#r01) 指 JDBC 表句柄复用点。
- **实验标识**　[阶段 0 归档](acceptance.md#baseline)中的 S01–S09 是实验步骤，Q52 是 TPC-DS 查询，H1、H2 是留出样本。[正向回放](acceptance.md#replay)中的 A–D 是操作分组，V1、V2 等指示例统计版本。

<a id="steps"></a>

## 1　五步实施顺序

先核对[阶段 0 归档](acceptance.md#baseline)。每步开始前，检查下表列出的前置成果和[模块直接依赖](progress.md#deps)。交付时逐项核对[分步验收标准](acceptance.md#gates)，保存该步的正反例和回归结果。

| 步骤 | 设计范围 | 开始前需要的成果 | 本步交给下游的内容 |
| --- | --- | --- | --- |
| 1.1 | [M01–M03](design-v1.md#m01) 与 [M19](design-v1.md#m19) | 0.1 的对照条件、原交付及本轮设计 | 可信来源绑定、权限判定、K 编码样例和真实连接证据 |
| 1.2 | [M04–M07](design-v1.md#m04)、[M20](design-v1.md#m20)、[M22](design-v1.md#m22) | 原交付及 1.1 本轮在 `develop` 的合入提交 | 对象代次、失效、并发发布、复核与迁移回退，独立报验后申请合入 |
| 1.3 | [M08–M11](design-v1.md#m08)、[M21](design-v1.md#m21) | 两项改造均已合入 `develop`，集成复验通过，已从最新 `develop` 重建分支 | 先联调开关、来源、DDL 和发布保护，再验证真实 MySQL 行数、授权、事务及[取消证据](acceptance.md#d11-tests) |
| 1.4 | [M12–M15](design-v1.md#m12) | 1.3 的真实发布记录、[D12 查询读取保护](decisions.md#d12-planning) | 扫描端行数选源、拒用与原生回退证据，附[等待分解与资源回收记录](acceptance.md#planning-reads) |
| 1.5 | [M16–M18](design-v1.md#m16) | 1.4 的读取通路及原生确实缺失 NDV 的列 | 发布后首条独立查询的估计、版本、来源和结果对照 |

### 已批准的研发分支

| 步骤 | 聊天 | 功能分支 | 模块 |
| --- | --- | --- | --- |
| 1.1 | P1-01 统计对象与权限隔离 | `feature/phase1-statistics-scope`（复用） | M01–M03 迭代、M19 |
| 1.2 | P1-02 PostgreSQL 统计存储 | `feature/phase1-statistics-store`（复用） | M04–M07 迭代、M20、M22 |
| 1.3 | P1-03 MySQL 表过程采集 | `feature/phase1-mysql-analyze`（1.2 合入并复验后重建） | M08–M11、M21 及上游联调 |
| 1.4 | P1-04 规划器统计接入 | `feature/phase1-planner-statistics` | M12–M15 |
| 1.5 | P1-05 单列 NDV 与业务验证 | `feature/phase1-column-ndv` | M16–M18 |

**准入**　各步先核实上一步验收、负责人确认、CI 结果或本次例外授权及 `develop` 合入记录。1.2 迭代从 [1.1 的本地合入点](acceptance.md#scope-integration)开始。恢复 1.3 前必须核实两项均已合入且联合回归通过。

**退出**　研发聊天提交本步模块清单、真实集成证据和回归结果。P1-00 对照[分步标准](acceptance.md#gates)审查，由负责人确认交付。每步单独报批合入。合入后记录 CI 结果或对应的例外授权，在[步骤交接表](progress.md#handoff)登记。交付提交有变更时核对差异，补测受影响范围并更新确认依据。

### 步骤内的分工与联调

- 1.1 可并行验证对象解析和身份映射，以相同输入在 M03 合并。M01 先用句柄夹具测试，MySQL 实际装配在 M08 完成。
- 1.2 使用人工行数即可验库。M05 通过后，M06 的并发测试和 M07 的回读测试互不依赖。
- 1.1 先交接可信绑定和键编码，1.2 再交接控制行和发布保护。两项按序合入并复验后，1.3 第一验收点完成 M08 基础与 M21，第二验收点完成真实授权、采集及 M11 发布。1.4 前只通过独立统计库验值。
- 1.4 先各自验证 M12 预取和 M13 下推边界，在 M14 首次合并。1.5 复用相同发布和读取通路，只增加一个列组。
- M12 先用受控时钟验证同一查询只建立一次截止时刻，再接入 M07 真实批读。比较按需建连与有界复用，记录并发饱和、慢响应和取消后的释放情况。新增重要依赖仍按原审批流程处理。
- M15 按查询关联读取等待、选源和扫描消费。交接时给出原生对照、参数试验记录和未决项，供 4.1 验证剩余预算。1.4 只验证托管行数，HBO 读取和组合压测分别留在阶段 4 和阶段 7。
- 每步与上一版使用同数据、同身份和同参数。失败先按本步测试定位，恢复上一个通过的配置。两项能力交接必须保留真实查询证据。

<a id="git"></a>

## 2　分支规划与提交

**远端范围**　按[负责人确认](decisions.md#approved)，Git 只与 `origin` 的 `https://github.com/yangyf136/trino.git` 交互。联网前在本地核对全部读取及推送地址的协议、主机、端口和仓库路径，隐藏认证信息。地址不符即停止。显式指定 `origin`，禁止访问 `upstream`、其他远端或执行全远端同步。推送仍需单独审批。

**首次准备**　按 [Q2、Q3](decisions.md#approved) 保留 `master` 及阶段 0 独立归档。先核对本地引用和未提交文件，远端同步前再核对 `origin` 的实际引用，按仓库初始化规则提交完整命令、影响和回退方案，经确认后执行。单独的文档基线分支从 `develop` 建立，合入后用新工作树检查管理文档与引用。原工作区已有改动和同名归档文件不得覆盖。

1. 开发前用 `git status` 核对工作区，按仓库规范同步引用并核对分支、HEAD 和前置提交。若缺少 `develop`，按[初始化规则](../code-manage.md#初始化仅首次执行一次)确认起点及命令，不能直接在 `master` 上开发。
2. 从包含前置成果的最新 `develop` 切出 `feature/phase1-<功能简述>`，一个分支只负责一项功能。根据上表确定功能范围，在[步骤交接表](progress.md)登记实际分支和起点。本轮按[分支顺序](#branch-order)复用两个保留分支、重建一个同名分支。进一步拆分须先获负责人确认。
3. 每次提交只处理一个可独立验证的改动。编译及相关测试通过后，按显式路径暂存，依次审查 `git status` 和 `git diff --staged`。报告与 `develop` 的 merge-base、改动范围和未解决问题。
4. 合入前依照[合并顺序](../code-manage.md#合并顺序)同步基线。首次推送前核对最新基线。任何 rebase 或其他历史改写事先审批，已推送分支不自动改写历史。遇到规则冲突时报告命令、影响及回退方案，等负责人决策。推送须先审批。合入 `develop` 需要负责人明确同意，使用 merge commit。按项目规则核验 CI。[1.1 首次合入的 CI 例外](decisions.md#history)仅适用于当次合入。
5. `release` 分支所有写操作统一事先审批。合入 `master`、打发布标签及将 `master` 合回 `develop` 依[发布规则](../code-manage.md#合并顺序)办理。每次需审批的操作先列出命令、影响与回退方法，版本号由负责人指定。

**提交边界**　1.1 的 SPI 值对象、默认方法和必需的包装器保持可一起编译。1.2 分离存储、发布、并发与读取。1.1 迭代交付可信身份，1.2 迭代交付对象状态及并发保护。1.3 分开提交 DDL、入口、授权、聚合和提交后发布。1.4 按预取、适用性、选源、取证组织。1.5 按采集发布、合并、端到端验证组织。一个模块可分多次提交，紧密耦合的改动一起提交时列明全部 M 编号。测试先在本地复现失败，提交时须已通过相关测试。

## 3　模块开发与核验

1. 选定 M 编号，从[模块台账](progress.md#deps)查直接依赖、源码和定向测试。阅读实际调用链，对照[共用契约](design-v1.md#contracts)，核对 [现行决策及替代关系](decisions.md#sep-decisions)，检查[待定事项](decisions.md#open)是否影响本次改动。
2. 按[验证手册](acceptance.md#verification)跑改动前的原有测试。先复现要解决的失败或边界，再实现本模块。保留基线失败、跳过和环境限制的原始记录。
3. 重跑定向测试与相关回归，按相同环境对比基线。失败时保留现场，按[恢复与复验要求](acceptance.md#negative)定位影响范围，记录阻塞项和解除条件。
4. 从[附录 A](design-v1.md#mapping)逐项核对实际类、函数、配置和测试。反查每个改动文件负责的 M 编号。设计变化时同步更新设计与映射，重要选择写入[决策历史](decisions.md#history)。
5. 在[证据索引](acceptance.md#results)记录每次测试验收结果，在[模块台账](progress.md#deps)登记实际提交和状态。未通过的检查保留原结论，修复后追加复验记录。

**核对交付边界**　按[仓库规范](../../AGENTS.md)与[代码管理要求](../code-manage.md)核对实际开发基线，记录分支、提交、依赖版本、测试退出码和证据位置。源码行号以[技术设计](design-v1.md)标注的基线为准，升级后优先按类名和函数名核对。

**完成检查**　直接依赖已满足，改造前基线及新增失败用例有记录，相关编译、定向测试和回归通过。核对关闭功能的原生行为与独立库零访问。按 [AGENTS.md](../../AGENTS.md) 对改动的 Java 文件运行 airstyle，检查 diff 及实际提交。不得以跳过测试、放宽断言或修改预期掩盖失败。已有失败妨碍验证时记录为受阻。

**失败处理**　先隔离基线、环境和新增失败，再沿直接和间接后继复验。结果错误或越权先停托管读取并保留证据。发布回执不明按原批次复核，数据代次或权限失效后禁用旧版。代码回退先定位独立提交及影响范围，按 Git 规范报批。设计偏差登记原方案、实际落点、原因、受影响模块和复验范围，超出[决策授权](decisions.md#open)先交 P1-00。

<a id="chats"></a>

## 4　聊天启动与交接

### P1-00 总控

```text
你是 P1-00，负责阶段 1 的技术决策、范围、进度、跨模块协调、设计变更与交付审查。
先读 docs/phase1/ 五份文档，核对实际源码、Git 提交、前置验收与未决事项。
检查准备清单和当前步骤的准入条件。区分实测、判断与待决项，重大取舍提交负责人确认。
按第 7 节逐步审查交付并分别报批合入。P1-02 合入、联合复验并重建分支后安排 P1-03。五步集成后组织 P1-06 独立验收。
```

### P1-01 至 P1-05 公共启动指令

下列通用模板保留原 1.1、1.2 首次研发任务。当前对既有交付做迭代时直接复制第 7 节的 [P1-01](#prompt-p1-01) 或 [P1-02](#prompt-p1-02) 完整提示词。其他聊天将公共指令与对应专属指令一起使用。

```text
仓库为 /Users/yangyf/Documents/Codex/trino。
先读 AGENTS.md、docs/code-manage.md、docs/hbo-design/ 下的 requirements.md 和 design-v1.md，
以及 docs/phase1/ 下的 implementation.md、progress.md、decisions.md、design-v1.md、acceptance.md。
Git 仅可与 origin 的 https://github.com/yangyf136/trino.git 交互，先核对读写地址，禁止访问其他远端。
按实际源码和提交核对分支、HEAD、工作区、直接依赖、前一步验收确认和合入状态。
先汇报范围、起点、计划及验证方式，准入满足后只实施本步骤。先跑基线，再复现失败并最小化实现。
按本页第 3 节完成每个模块的定向测试、回归、提交及双向映射，保存原始证据。
重大变更交 P1-00 协调，遵守审批范围。结束时提交集成验收与交接记录，等待负责人确认。
```

```text
P1-01 · 1.1 统计对象与权限隔离 · M01–M03（原交付，已完成）
分支 feature/phase1-statistics-scope
按 D7 核对 N01、C01、C02。按 D8 验证 W、R、X 及过期、代理未知和缓存键一致性。执行 T01、T02。
```

```text
P1-02 · 1.2 PostgreSQL 统计存储 · M04–M07（原交付，已完成）
分支 feature/phase1-statistics-store
先读 docs/handover/phase1/P1-01.md，核验 1.1 合入及验收记录，核对 D9、D10 和 D12 读写预算。用真实 PostgreSQL、人工行数和双连接执行 T03，覆盖回滚、幂等、乱序及回读。仅实现行数。
```

```text
P1-03 · 1.3 MySQL 表过程采集与保护 · M08–M11、M21 及上游联调
仅在两项均已合入且联合复验通过后从最新 develop 重新创建的 feature/phase1-mysql-analyze 上开发。不得在旧分支续写。
先核验负责人安排、本页第 7 节两项合入提交及集成复验记录。确认新分支起点等于重建时的 develop，包含两项合入。
记录实际起点和 merge-base，重跑 T0。按 D13–D26 联调已交付的 M19、M20、M22。第一验收点完成 M08 注册与双层开关、M21 真实 DDL。
发现前置缺陷交 P1-00 协调，禁止把缺失的上游改造带入本分支。
经 P1-00 复核和负责人确认后才进入第二验收点。只采 ROW_COUNT，按 D11、D24 验证原事务、发布和资源释放。
分别登记两次 T2、未完成项与实际证据。规划器读取和 NDV 留给后续。
```

```text
P1-04 · 1.4 规划器统计接入 · M12–M15
分支 feature/phase1-planner-statistics
先复核 D17 证据并执行 D26 项目选源。核对 D12 和 1.3 的真实发布。验证行数补缺、合法零、查询内版本、下推及回退，按 T01、T07–T10、T15、T20、T29 取证。按验收手册 3.5 复核预算传递、批读去重、连接上限、超时取消和规划开销。真实托管 NDV 在 1.5 验收。
```

```text
P1-05 · 1.5 单列 NDV 与业务验证 · M16–M18
分支 feature/phase1-column-ndv
先确认 mysql.phase0.item.i_manager_id 存在真实 NDV 缺项。按 D19 显式指定 ROW_COUNT_NDV 与单列。执行 T14、T23、T30、T03、T04、T06、T09、T10 及阶段回归。按 A–D 回放，发布后首条业务查询前禁止预热与诊断。
```

### P1-06 独立审查与验收

```text
你是 P1-06。遵守本页第 2 节的远端和审批限制。读取仓库规范、总体需求、技术设计及 docs/phase1/ 五份文档。
以阶段起点和最终集成提交为准，逐项检查实际 diff、M01–M22、附录 A 和 T01–T30。
按 acceptance.md 的 A01–A20 独立复跑回归与端到端验收，核对权限、事务、回退和资源释放。
记录复现步骤、源码位置、证据与影响，交 P1-00 协调修复。未经授权不修改被审查实现。
给出通过、未通过或受阻的结论和依据，待负责人最终确认。
```

### 标准交接模板

接手时先读[进度与遗留事项](progress.md)，从 M 编号定位设计、依赖和用例，再核实工作树与提交。记录与当前仓库不一致时，指出具体差异并核查来源。聊天中的方案建议需有确认依据才可记为已定。

交接时给出可从仓库或测试记录复核的信息。以下模板可直接填写，不适用的字段注明原因。

```text
步骤与模块    <日期、聊天编号、当前状态、步骤、M 编号、交付目标、前置成果>
工作区        <仓库、分支、基线、merge-base、HEAD、未提交变更>
实现与映射    <实际提交、文件、类或方法、附录编号、设计偏差>
测试与验收    <运行号、命令、退出码、执行/失败/跳过数、基线差异、关闭验证、集成与回归证据>
决策与风险    <已确认依据、待决项、阻塞及恢复条件>
文档与交付    <五份文档更新情况、验收结论、负责人确认、CI、合入提交>
下一步        <可继续的模块、首个验证动作、需审批的操作>
```

<a id="p1-01-handoff"></a>

## 5　阶段1研发交接记录 · P1-01 步骤 1.1

**已合入本地 `develop`。** M01–M03 本地回归 509 例，504 通过、5 个既有跳过、0 失败、0 错误。负责人批准本次跳过 CI 并保留功能分支。P1-02 接手时请先读[独立交接文档](../handover/phase1/P1-01.md)。

### 1. 基本信息

- 聊天编号为 P1-01，P1-00 负责验收登记，P1-02 接续存储研发。
- 研发步骤为 1.1「统计对象与权限隔离」，前置成果为 [0.1 原生对照](acceptance.md#baseline)。
- 模块范围为 M01 统计对象与范围、M02 管理员权限映射、M03 复用资格与缓存键。M01、M02 分别依赖 0.1，M03 在两者验证通过后实施。
- 当前状态为[已集成](progress.md#handoff)，独立验收记录见第 8 节说明。
- 2026-12-13 完成本地测试，2026-12-15 提交初次交接记录，2026-12-19 更新合入结果。

### 2. Git 状态

| 项目 | 交接快照 |
| --- | --- |
| 仓库路径 | `/Users/yangyf/Documents/Codex/trino` |
| 实际分支 | `feature/phase1-statistics-scope` 保留在 `97573d417558`，合入目标为本地 `develop` |
| 起点提交 | `9ed3a8c66a7c`，本地 `develop` 的准入复核合入点 |
| 合入时 HEAD | `develop` 为 `d0d3d47affdd`，两个父提交依次为 `9ed3a8c66a7c` 和 `97573d417558` |
| merge-base | 合入前为 `9ed3a8c66a7c`。合入后 `git merge-base develop feature/phase1-statistics-scope` 为 `97573d417558` |
| 未提交的工作区变更 | 合入后更新本记录前，工作区已有 `docs/code-manage.md` 修改，未纳入 1.1。合入后的台账更新及独立交接文档另计 |
| 远端核验 | 交接时 `git fetch origin` 仅见 `origin/master`。本次合入未推送 |

**本次实际提交清单**　功能分支共 7 次提交，改动 11 个 Java 文件和 5 份文档。用 `git log --reverse --oneline 9ed3a8c66a7c..97573d417558` 核对下表。合入提交单独计入 `develop`。

| 提交 | Git 标题 |
| --- | --- |
| `fc583768f890` | Describe full-table managed statistics targets for MySQL |
| `bf409638d9af` | Resolve managed statistics scope against effective access rules |
| `3a93ba63d419` | Use one permission-scoped key for managed statistics reuse |
| `8e486712701f` | Exercise statistics scopes with real Trino access rules and MySQL |
| `e02c9f2d11a8` | Verify the complete remote schema before binding MySQL columns |
| `73de882a84a6` | Document statistics scope changes and step 1.1 verification |
| `97573d417558` | Record step 1.1 handoff for statistics scope review |

### 3. 实际完成内容

| 模块 | 实现内容 | 代码映射 | 实际提交 | 状态 |
| --- | --- | --- | --- | --- |
| [M01](design-v1.md#m01) | 增加 `ManagedStatisticsTarget`、`ColumnBinding`、默认空方法及三处转发。`MySqlMetadata` 核验远端普通表、原表列序和直接投影，拒绝无法证明整表等价的关系 | N01、N02、C01、C02、R01、[T01](design-v1.md#t01) | `fc583768f890`、`8e486712701f`、`e02c9f2d11a8` | 已完成并合入 |
| [M02](design-v1.md#m02) | `ManagedStatisticsConfig` 默认关闭。`ManagedStatisticsScope.load` 整体校验版本化清单，`resolve` 核对真实授权、代理、对象、有效期和维护资格 | N03、N04、[T02](design-v1.md#t02) | `bf409638d9af`、`8e486712701f` | 已完成并合入 |
| [M03](design-v1.md#m03) | `keyFor` 复核目标、映射实例和时点，返回 `ScopeKey` 或拒用原因。字节匹配与 Java 缓存使用同一编码，原生统计缓存保持原样 | N03、R02、[T02](design-v1.md#t02) | `3a93ba63d419`、`8e486712701f` | 已完成并合入 |

逐文件改动见 [P1-01 代码清单](../P1-01.md)。R01、R02 为复用点。N02、N04 仅交付 1.1 所需部分，未提前实现 PostgreSQL 存储、托管 `ANALYZE`、规划器统计合并或 NDV 采集。

### 4. 测试与验收

运行号为 `20261213T094959Z`。表中证据均位于本地 `target/p1-01/20261213T094959Z/`，跨工作树复核可用[验收记录与复现命令](acceptance.md#p1-01-tests)。本次核对 `SHA256SUMS` 中的 15 份文件及 `T2-summary.json` 中的 18 份 Surefire XML，摘要全部一致。

在仓库根目录使用以下 Bash 变量。表中命令省略公共参数 `-B -ntp` 和日志重定向。T0 对应起点，T2 对应最终代码。中间轮次按当时的实现和用例数记录，执行数含跳过，重叠用例不累加。

```bash
M=core/trino-main,lib/trino-plugin-toolkit,plugin/trino-base-jdbc,plugin/trino-mysql,plugin/trino-lakehouse,testing/trino-tests
T=TestAnalyzer,TestTableScanStatsRule,TestQueryStateMachine,TestTracingMetadata,TestTracingConnectorMetadata,TestClassLoaderSafeWrappers,TestJdbcPlugin,TestJdbcTableHandle,TestCachingJdbcClient,TestMySqlPlugin,TestMySqlTableStatisticsMySql8Histograms,TestLakehouseMetadata,TestGetTableStatisticsOperations
S=TestColumnMetadata,TestConnectorViewDefinition
A=TestMySqlManagedStatisticsMetadata
B=TestManagedStatisticsScope,TestManagedStatisticsConfig
```

| 测试编号 | 命令 | 退出码 | 执行数 | 失败 | 跳过 | 证据 |
| --- | --- | --- | --- | --- | --- | --- |
| T0 改前基线 | `./mvnw -o -pl "$M" -Dtest="$T" test -fae` | 0 | 479 | 0 | 5 | `T0.log` |
| D7 SPI | `./mvnw -o -pl core/trino-spi -Dtest="$S" airstyle:format package` | 0 | 8 | 0 | 0 | `SPI.log` |
| T01 与包装器、JDBC 回归 | `./mvnw -o -pl "${M%,testing/trino-tests}" -Dtest="TestTracingConnectorMetadata,TestClassLoaderSafeWrappers,TestJdbcTableHandle,TestCachingJdbcClient,$A,TestMySqlPlugin,TestLakehouseMetadata" airstyle:format test -fae` | 0 | 33 | 0 | 0 | `M01.log` |
| T02 权限 | `./mvnw -o -pl core/trino-main -Dtest="$B" airstyle:format test` | 0 | 6 | 0 | 0 | `M02.log` |
| T02 权限与键 | `./mvnw -o -pl core/trino-main -Dtest="$B" airstyle:format package` | 0 | 16 | 0 | 0 | `M03.log` |
| IT-01 受控身份联调 | `./mvnw -o -pl plugin/trino-mysql -Dtest="$A" airstyle:format test` | 0 | 4 | 0 | 0 | `IT-01.log` |
| T01 补测复现（两轮） | `./mvnw -o -pl plugin/trino-mysql -Dtest="$A#testOriginalSchema+testUnsupportedColumn" airstyle:format test` | 各 1 | 各 2 | 各 2 | 0 | `T01-schema-red.log`、`T01-schema-red2.log` |
| T01 修复后复验 | `./mvnw -o -pl plugin/trino-mysql -Dtest="$A" airstyle:format test` | 0 | 6 | 0 | 0 | `T01-schema.log` |
| T2 最终回归 | `./mvnw -o -pl "core/trino-spi,$M" -Dtest="$T,$S,$B,$A" airstyle:check test -fae` | 0 | 509 | 0 | 5 | `T2.log`、`T2-summary.json` |

- **新增测试**　T01 的 6 例和 T02 的 16 例全部通过。另补跑 SPI 原有测试 8 例。覆盖同范围共享、跨租户和跨集群隔离、代理未知、映射过期、对象重建、裁列和缓存键一致性。
- **集成测试**　临时 MySQL 8.0.41 与 Trino 文件访问控制联调。W 写入 2 行，W、R 均读到 2 行，R 写入被拒。X 受行过滤只能读 1 行，即使清单给出相同范围也返回 `ROW_FILTER`。另测掩码、部分列授权以及 W→R→X→R 的字节与缓存匹配。撤销映射并同名重建后，`load-2` 与 `load-1` 键不同。
- **回归及失败差异**　T0 的 13 类逐类计数与 T2 一致，5 个[既有跳过项](acceptance.md#prep-t0)不变，无既有或新增未解决失败。`T01-red.log`、`T02-red.log`、`M03-red.log` 均因待实现符号缺失而编译退出 1，未执行用例。补测首轮发现缓存错列，且 POINT 实际支持映射。第二轮改用 BIT(10) 确认遗漏列误判，修复后复验通过。
- **关闭验证**　配置默认关闭，解析返回 `DISABLED`，未接入的 connector 返回空。原生 JDBC 缓存、MySQL 统计、规划及包装器回归通过。当前仅用内存对照字节键，独立统计库尚未接入，未取得库端零访问计量。M08 装配后还需复验生产调用链。

### 5. 技术决策及设计偏差

- **已确认决策**　沿用 [D1–D6](decisions.md#decisions)。[Q6/D7、Q7/D8](decisions.md#approved) 分别限定 SPI 增量和 W、R、X 的权限核验。管理员清单不能授予实际权限。
- **实际变更及原因**　原生列缓存按逻辑名索引，JDBC 还可能忽略不支持的列。M01 保留原生事务客户端，另用源端 `MySqlClient` 和 `information_schema` 核对远端列名与顺序。未扩大 SPI 审批范围。1.1 通过测试显式传入原生句柄与独立核实的源身份，未安装 M08 工厂。
- **交接后续**　1.2 已按[负责人决策](decisions.md#p1-02-start)确认 D9、D10 和 D12 存储预算。1.4 查询预算另审。
- **影响模块**　M04、M07 应直接使用 `ScopeKey.encoded()`。M08 须保证两类客户端使用同一 catalog 和已核实的源身份。M09、M12 应按实际操作和身份重新核验范围。

### 6. 遗留问题

严重程度为 P1-01 按交付影响给出的评估。编号沿用[遗留事项](progress.md#issues)，D3 为已确认的适用限制。

| 编号 | 严重程度 | 影响范围 | 处理建议 | 恢复条件 |
| --- | --- | --- | --- | --- |
| I01 | 本次本地合入已完成 | 远端交付 | [本次授权](decisions.md#history)跳过 CI，保留分支，未推送 | 后续如需远端交付，按当时规则核实权限和审批 |
| I03 | 中，限制后续实验 | M08 装配、真实发布与读取验证 | 复用临时环境反例，在正式实验环境重新登记身份、授权、代理、有效期及代次 | 完成真实调用链复验，保留独立库读写和关闭时零访问证据 |
| D3 | 高，失去冻结保证时停用 | M01–M03 及后续复用 | 同名同结构重建无法自动识别。变更前撤销旧映射，停止受影响的在途复用 | 核验数据与 DDL，签发新 `dataEpoch`，替换映射实例并验证旧键失效 |

### 7. 文档更新

| 文档 | 1.1 更新情况 |
| --- | --- |
| [design-v1.md](design-v1.md#mapping) | 已登记实际类、方法、测试与后续装配边界 |
| [implementation.md](#p1-01-handoff) | 保留原实测命令，补齐第 7 次提交、合入信息和[独立交接文档](../handover/phase1/P1-01.md) |
| [progress.md](progress.md#handoff) | 已登记模块完成、步骤集成、分支保留及后续事项 |
| [decisions.md](decisions.md#history) | 已登记本次本地合入和 CI 例外的授权范围 |
| [acceptance.md](acceptance.md#p1-01-merge) | 分开记录本地实测和合入时的代码一致性核验 |

### 8. 交付结论

- **模块完成情况**　M01–M03 已完成研发和本地验证，后续装配与真实存储验证仍按模块分工推进。
- **步骤验收结论**　P1-01 自验通过，[P1-00 独立技术验收通过](acceptance.md#p1-01-review)。阶段 1 终验尚未执行。
- **负责人确认情况**　[已确认 1.1 正式交付](decisions.md#p1-01-delivery)。已批准本次跳过 CI、合入本地 `develop` 并保留功能分支。
- **Git 集成情况**　[合入提交](acceptance.md#p1-01-merge) `d0d3d47affdd` 与功能分支交付点文件树一致，未推送。
- **下一步准入条件**　1.1 已完成交付。P1-02 已核实合入与[启动授权](decisions.md#p1-02-start)，见[准入记录](acceptance.md#p1-02-tests)。
- **下一聊天首个验证动作**　P1-02 在仓库根目录执行 `git merge-base --is-ancestor d0d3d47affdd develop`，确认退出码为 0，再按[交接文档](../handover/phase1/P1-01.md)复核 M03 接口与 T03 范围。

<a id="p1-02-handoff"></a>

## 6　阶段 1 研发交接记录 · P1-02 步骤 1.2

**P1-00 已批准交付，P1-02-R01 已关闭，步骤 1.2 已合入本地 `develop`。** [独立交接文档](../handover/phase1/P1-02.md)记录交付边界、核验命令和遗留事项。[代码清单](../P1-02.md)逐文件映射 N05、N06、C03 和 T03。各次提交与状态以[进度台账](progress.md#deps)为准。

### 维护环境和调用约束（1.2 原交付，1.2 增量见第 7 节）

1. 在独立 PostgreSQL 18 实例上，由维护人一次执行 [001-row-count.sql](../../core/trino-main/src/main/resources/managedstats/001-row-count.sql)。脚本在事务内新建 schema、序列和当前表。若部署冲突，先核对已有对象，不重置序列、覆盖或清空已有表。业务代码不执行 DDL。
2. 读取需要 schema 的 `USAGE` 和当前表的 `SELECT`。发布还需序列的 `USAGE` 和表上的 `INSERT`、`UPDATE`。统计库凭据由协调端提供。T03 用隔离容器的建库账号和受限读取角色验证，部署账号分离仍需在真实装配时验收。
3. 用 M03 校验身份、目标和时效，传入完整 K。每个逻辑维护请求只调用一次 `reserveBatch`。保留原 `Measurement` 用于重放和复核。禁止给无法确认的提交重新发号。库中无旧批次台账。
4. 使用[复现命令和证据](acceptance.md#p1-02-results)先核对 T03，再比对基线 18 个类。运行目录仅在原工作树中有效，其他工作树需重新执行。本步尚未装配生产服务。

### 交付与准入

按[负责人批准的同步方式](decisions.md#p1-02-delivery)保留原始提交备份。重放后的 `58a455619da3` 是[合入提交](acceptance.md#p1-02-merge) `368a4a0c39ac` 的第二父提交。P1-00 已复核该提交在本地 `develop` 中，负责人已[确认 D11 并批准启动 1.3](decisions.md#p1-03-start)。

<a id="p1-03-plan"></a>

## 7　P1-01、P1-02 分支迭代与 P1-03 恢复开发

<a id="iteration"></a>

**交付范围**　按 [D25 最新安排](decisions.md#scope-delivery)保留原五步和两个历史交付。P1-01、P1-02 在各自原分支依次迭代，每次独立验收并合入 `develop`。1.2 合入后再联合复验，重建 P1-03 分支。研发安排、步骤确认与 [Git 操作审批](#git)分别记录。

<a id="branch-order"></a>

### 7.1　分支交接与分步合入

| 顺序 | 责任与分支 | 起点、退出条件与交接 |
| --- | --- | --- |
| 1 | P1-01 · `feature/phase1-statistics-scope` | 已确认交付 `45b2255bfcb8`，先合入本地 `develop`。P1-00 核实两个父提交、文件树与[验收证据](acceptance.md#scope-integration) |
| 2 | P1-02 · `feature/phase1-statistics-store` | 原分支从 `58a455619da3` 快进至 1.1 的合入点 `d99a5a87a796`。保留管理文档交接提交，在本分支建立 T0，迭代 M04–M07、M20、M22 |
| 3 | P1-00 · 审查 1.2 交付 | 对照起点和实际 merge-base 复核增量。负责人确认后按第 2 节单独报批，同步基线并用 merge commit 合入 `develop`。本次 1.1 授权不得沿用 |
| 4 | P1-00 · 核实集成结果 | 两个合入提交均须可从 `develop` 追溯。核对父提交、文件差异、CI 或对应授权、[联合回归](acceptance.md#iteration-check)及映射。只合入一项、结果有差异未核清或回归失败时保持待集成，不重建分支 |
| 5 | P1-03 · `feature/phase1-mysql-analyze` | 核实旧分支全部提交和本次文档均已保留，工作区无待交接改动。按第 2 节处理旧本地同名分支，从含两项合入的最新 `develop` 重新创建。记录旧尖端、新起点与合入 SHA，确认新分支起点与当时 `develop` 一致、初始差异为空。经准入复核后继续 1.3 |

**交接核对**　核实 P1-01 交付为 1.1 合入提交的第二父提交，文件树一致。P1-02 以该合入提交为起点，按与 `develop` 的 merge-base 单列自身代码、测试和交接文档。上游变化时核对差异并补测。基线分叉或涉及已推送历史时按第 2 节处理，不得强制对齐或重复引入 P1-01 补丁。

**测试起点**　各分支按[前置回归范围](acceptance.md#p1-03-entry)在实际改造起点建立 T0，记录数据、W/R/X、源端身份、权限及冻结窗口。独立记录两项迭代和联合回归结果，不能抵扣 1.3 的两轮 T2。下表后缀只区分模块内工作单元。

**1.2 本轮记录**　[独立交接](../handover/phase1/P1-02-iteration.md)包含 002 部署、注销与重建、受限角色、控制事务、回执不明及操作恢复。起点 `8ac6047003ad` 保留管理文档。相对 `develop` 的 merge-base 为 `d99a5a87a796`，实测代码 `ee76884c1440`。见[逐文件提交映射](../P1-02.md#iteration)和[本轮 T0–T2](acceptance.md#store-iteration)。首次送审 `9be0705ab1e6` 被退回，原证据保留。

**1.2 整改记录**　按方案 A 在原分支修复 [P1-02-R02](../P1-02.md#r02)，实测 `a533cc8e3562`。见[独立 T0、失败复现及逐方法复测](acceptance.md#p1-02-r02)。由 P1-00 复验后再报负责人。未授予新的 CI 例外，合入、联合回归、重建与启动 1.3 仍各有前置条件。

#### 两项原分支改造

**1.1 本轮记录**　[独立交接](../handover/phase1/P1-01-iteration.md)列明可信绑定及 K V2 样例。起点 `7263aabe2246`，实测 `4fa80d9a0791`，已确认交付 `45b2255bfcb8`。[验收及合入记录](acceptance.md#scope-integration)保留 JWK 未决项。

| 责任与工作单元 | 输入及操作 | 交给下一位的内容 |
| --- | --- | --- |
| P1-01 · M01–M03 增量，M19-1 | 按 D16、D22 拒绝代理、凭据覆盖及错误范围，补充来源版本 | 授权对象、拒用原因、等价数据范围及测试样例 |
| P1-01 · M19-2、M19-3 | 按 D23 增加可选绑定、Coordinator 核实和 Worker 实际连接保护。用受控对象版本验证新版 K 编码 | 真实 MySQL 证据、绑定和编码契约。M08 正式装配由 P1-03 完成 |
| P1-02 · M04–M07 增量，M20-1、M20-2 | 按交接契约实现 002 迁移、对象登记、失效、重新绑定、隔离和恢复 | 有效对象版本、操作标识、影响范围及成功或失败的控制接口 |
| P1-02 · M22-1 至 M22-3 | 预留绑定、同一事务保护发布、联查读取与独立复核、锁竞争和旧值清理 | PostgreSQL 两连接时序、状态映射、预算与恢复证据 |

#### 重建 P1-03 后的第一验收点 · 基础保护联调

| 责任与工作单元 | 输入及操作 | 验证与交接 |
| --- | --- | --- |
| P1-03 · M08-1、M08-2 | JDBC 默认空集合、MySQL 工厂和双层开关。装配 M19，关闭时零库访问 | T11–T13 和真实连接验证，不放行未完成的采集 |
| P1-03 · M21-1 至 M21-3 | 接入表、列、schema、catalog 的真实 DDL，复核静态实例、透传限制、失败及重启 | 完成 T17–T21、T27–T29 适用的集成项，回交两个上游模块定位问题 |

**第一验收点退出条件**　P1-03 汇总[第一轮 T2](acceptance.md#sep-tests)、两项合入记录、本分支提交和遗留项。允许以受控采集任务触发存储竞态，真实源端连接和 DDL 不能只用模拟替代。保留待真实入口验证的清单。P1-00 独立复核，负责人确认后才能进入第二验收点。

### 7.2　第二验收点 · 真实采集与发布

| 工作单元 | 输入及实施边界 | 必验条件 |
| --- | --- | --- |
| M08-3、M09-1、M09-2 | D19 实验参数，过程权限、全列 SELECT、INSERT、维护资格、固定身份与事务准入 | T04、T05、T12–T16、T22，非法请求零发号 |
| M10-1 至 M10-3 | 提取扫描和聚合、专用写目标、两列结果，验证下推与非下推 | 原生 ANALYZE 和其他过程不变，T13、T22、T23、T30，真实行数与独立 COUNT 一致 |
| M11-1、M11-2 | 启动实际调度前一次预留，校验并移交单份不可变测量 | 空表零值、无效或重复回调、只规划及重试 |
| M11-3 至 M11-5 | 原事务成功后异步发布，取消、断线、限时复核和资源清理 | T05、T06、T20、T24–T26、T28。D24 不延长 D12 在线预算 |
| P1-03 集成 | 真实 MySQL 及 PostgreSQL，重跑第一验收点的上游回归，补齐实际采集连接、DDL 竞态和资源证据 | [第二轮 T2](acceptance.md#sep-tests)、独立统计库回读、逐文件映射和遗留清单 |

**第二验收点退出条件**　区分客户端结果、Trino 终态、来源对象代次、数据库当前值和批次复核结果。不得以 `SHOW STATS` 代替库内验证。经 P1-00 审查、负责人确认及单独 Git 审批后完成集成。1.4 准入前重查 SEP 选源证据并实测规划读取预算，不提前接入 CBO 或 NDV。

<a id="prompt-p1-01"></a>

### 7.3　给 P1-01 的迭代提示词（已交付）

```text
你是 P1-01，负责已交付 M01–M03 的代码迭代和 M19 的身份验证实现。
在 /Users/yangyf/Documents/Codex/trino 工作。先读根 AGENTS.md、若存在的 AGENTS.git.local.md、docs/code-manage.md、
docs/hbo-design/{requirements,design-v1}.md 及 docs/phase1/{decisions,design-v1,implementation,progress,acceptance}.md。
按 D13–D26 及 D25 最新交接顺序，只在 feature/phase1-statistics-scope 完成 1.1 迭代。保留原交付和验收证据。
先核验本轮启动安排、工作区、原分支和最新 develop、HEAD、merge-base，以及实施文档第 7.1 节已纳入研发基线。
确认原分支无独有改动且已按规范快进到本轮 develop 起点。若有分叉、未交接改动或基线不符，先报告，不覆盖工作区。
禁止在 P1-03 分支编码。记录本轮起点，改造完成后交 P1-00 审查，确认交付并合入 develop 后再交接。
Git 远端只允许 origin 的 https://github.com/yangyf136/trino.git。遵守审批规则，不自行 rebase、合入、推送或新建额外分支。
先核对 docs/handover/phase1/P1-01.md、docs/P1-01.md、d0d3d47affdd 的交付范围以及当前源码。按 acceptance.md 第 3 节建立 T0，
先复现身份自证、额外凭据覆盖、同名来源切换和失效代次误用，再实施以下工作。
1. 扩展 MySqlMetadata、ManagedStatisticsScope 和映射校验。保留完整原表与列绑定、集群租户、时效和有效权限核验。
   拒绝身份代理、来源未知、透传或覆盖、掩码和行过滤。W/R 只在有效数据范围相同且固定身份核实后共享，X 拒用。
   保留全列 SELECT、Trino INSERT 与管理员维护资格。表过程权限由 P1-03 在 M09 联调。
2. 按 D23 在 D7 上最小扩展可选可信绑定 SPI 和必要的 tracing、类加载器、Lakehouse 转发，其他 connector 默认拒用。
   不能用 verifiedProxy 字符串、清单或单独探测代替实际 JDBC 连接证据。核实认证链、账号、角色、代理及来源版本。
   覆盖 Worker 真实连接、连接复用、重建、投影、聚合下推、任务重试和失败清理，不能保持约束时安全拒绝。
3. 分开授权对象解析和完整 K 编码。由调用方提供受信任的 objectId、objectEpoch，保留 dataEpoch 和列指纹，
   追加来源版本并区分旧编码。提供可复现的同键、异键与拒用样例，交 P1-02 核对。禁止在此实现数据库控制表或自行生成权威代次。
4. 按 1.1 迭代独立执行 T1、T2，复跑 T01、T02、SPI 包装器、JDBC 和 MySQL 回归，补 T15、T16、T24、T27、T30 可独立执行的场景。
   至少覆盖真实 MySQL、两个同名不同实例和执行连接拒绝路径，未接通正式表过程的联调项逐项留给 P1-03。
交接时给出可信绑定的实际签名、K 编码版本、固定输入、来源与权限变更的拒绝原因、P1-02 可使用的提交及剩余联调项。
不开发 M20–M22、正式表过程、托管 ANALYZE、规划器读取或 NDV。
按验收手册保存运行号、环境、命令、退出码、真实日志、失败和跳过原因，区分真实数据库、夹具与故障注入。
按项目规范做定向格式和回归检查，分开记录实际提交、改动类和方法、M/N/C/T 映射及未完成项。
向 P1-00 提交独立验收材料并停止。不得自行合入 develop 或启动下一步。
```

<a id="prompt-p1-02"></a>

### 7.4　给 P1-02 的迭代提示词

```text
你是 P1-02，负责已交付 M04–M07 的代码迭代、M20 对象控制和 M22 受保护的预留、发布、读取、复核。
在 /Users/yangyf/Documents/Codex/trino 工作。先读根 AGENTS.md、若存在的 AGENTS.git.local.md、docs/code-manage.md、
docs/hbo-design/{requirements,design-v1}.md 及 docs/phase1/{decisions,design-v1,implementation,progress,acceptance}.md。
按 D13–D26 及 D25 最新交接顺序，只在 feature/phase1-statistics-store 完成 1.2 迭代。保留原交付和验收证据。
先核验 P1-01 本轮交付的负责人确认、确切 SHA、测试证据和本轮启动安排。核对工作区、HEAD、与 develop 的 merge-base。
负责人已确认 P1-01 交付 45b2255bfcb8331910d42e54a6d1390825917b5a 并批准本轮启动。按第 7.1 节核对本地 develop 合入点 d99a5a87a796，确认其为本分支祖先且第二父提交为该交付。保留合入点之后的交接文档，不要回退至交付提交。
基线不符、上游提交变化或有未交接改动时暂停并报告。禁止在 P1-01 或 P1-03 分支编码。
Git 远端只允许 origin 的 https://github.com/yangyf136/trino.git。遵守审批规则，不自行 rebase、合入、推送或新建额外分支。
先核对 docs/handover/phase1/P1-02.md、docs/P1-02.md、368a4a0c39ac 的交付范围及已关闭的 P1-02-R01。
核对可信绑定、K 版本及样例，接口未就绪时交 P1-00 协调。禁止猜测身份、生成虚假生产代次或重复提交上游改动。
按 acceptance.md 建立本轮 T0。先复现旧记录被删除后迟到 UPSERT 重新插入、同名同结构重建、控制状态缺失等问题。
1. 保留 001、当前表和非循环序列。在独立 PostgreSQL 18 上以 002-object-lifecycle.sql 增加 object_state 及当前表关联。
   权威 objectEpoch 控制所有相关权限键，区分管理员 dataEpoch、对象代次与采集 generation。旧编码隔离，提供迁移、清理及回退验证。
2. 实现受影响对象定位、稳定锁顺序、DDL 前提交失效、按操作标识完成、结果不明隔离及重启恢复接口。
   未确认失效提交时向 P1-03 返回阻止 DDL 的结果。不得跨 MySQL 操作持有 PostgreSQL 锁。实际 Trino DDL 接入由 P1-03 负责。
3. reserveBatch 绑定有效对象和原始批次。publish 在同一 READ COMMITTED 事务中锁定、核验并条件 UPSERT。
   读与 confirmBatch 联查有效代次。保留 UUID 校验、合法零、整版幂等、同代冲突及 SUPERSEDED，新增 INVALIDATED。
   UNKNOWN 只能按原测量换连接只读复核，禁止补发或重新发号。沿用读 1 秒、写 5 秒的存储保护，自动复核共用剩余写预算。
4. 按 1.2 迭代独立执行 T1、T2，复跑 T03、原有回归及存储定向 verify，用真实 PostgreSQL 连接和同步屏障覆盖 T17–T21、T26–T29 的存储部分，
   双向验证发布与失效的先后、并发、清理后迟到、失败隔离和重启。留存独立连接观测及资源释放证据。
交接迁移前后对象、实际接口、状态和异常映射、DDL 调用顺序、锁范围、超时与恢复方法，列出相对 develop 的 merge-base、独立代码差异及交接文档变更。
不修改 P1-01 身份语义，不接管 M21 引擎 DDL、M11 发布调度和限时复核记录，不开发采集入口、CBO 或 NDV。
按验收手册保存运行号、环境、命令、退出码、真实日志、失败和跳过原因，区分真实数据库、夹具与故障注入。
按项目规范做定向格式和回归检查，分开记录实际提交、改动类和方法、M/N/C/T 映射及未完成项。
向 P1-00 提交独立验收材料并停止。本轮交付及合入另审，不自行重建分支或启动 P1-03。
```
