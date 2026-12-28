# 阶段 1　研发进度与模块依赖

[技术设计](design-v1.md) · [工程实施](implementation.md) · **研发进度** · [技术决策](decisions.md) · [测试验收](acceptance.md) · [编号规范](implementation.md#numbering)

**当前进度**　负责人已批准 [D11 方案 A 和 P1-03 启动](decisions.md#p1-03-start)。[P1-00 总体复核](acceptance.md#p1-03-entry)通过。1.3 处于启动准备阶段，M08–M11 均未开始编码，T04–T06 尚未执行。1.4、1.5 未启动。

**2026-12-28 集成进度**　步骤 1.1、1.2 已合入本地 `develop`。负责人确认 P1-00 已批准 P1-02 交付，[P1-02-R01 已关闭](acceptance.md#p1-02-merge)。[交接记录](../handover/phase1/P1-02.md)保留重放前后的提交映射。

**2026-12-13 基线审查**　阶段 0 的[实测归档](acceptance.md#baseline)使用源码 `dbe38e991110`。本轮 P1-01 准入复核基于本地 `develop` 的 `b7e30ef33426`。1.1 的本地交付见[代码清单](../P1-01.md)和[回归记录](acceptance.md#p1-01-tests)。`—` 表示尚无记录。

<a id="prep"></a>

## P1-PREP　研发准备

**准入结论（2026-12-13）**　P1-00 复核后，负责人已批准启动 1.1 本地研发。文档已集成，原生回归无失败，5 个既有跳过项已逐项核实。

| 编号 | 状态 | 事实及下一项核验 |
| --- | --- | --- |
| PREP-01 实施管理 | 已确认 | 四级管理、五步交付、七个聊天，见[实施规范](implementation.md#steps) |
| PREP-02 Git 初始化 | 已核验 | `master` 与 `origin/master` 均为 `d9cc3d25d317`，是文档合入提交的第一父提交。带注释标签 `aqp-phase0-native` 指向 `aac4ddd3ecab`。远端范围见 I01 |
| PREP-03 文档基线 | 已集成 | [方案 C](decisions.md#history) 的 10 个文件在合入点与原提交逐字节一致。独立检出含引用目标的 77 个文件，核验通过，见[交接记录](#handoff)和 I04 |
| PREP-04 工具链 | 已核验 | Temurin 25.0.4、Maven 3.9.16、Docker 客户端和服务端 29.10.1。MySQL 8.0.41 的 arm64 镜像摘要与阶段 0 归档一致 |
| PREP-05 原生归档 | 已核验 | `aac4ddd3ecab` 的 S01–S09 报告、`item` 的 18,000 行、指纹 `97972E36CC45A151` 和 `i_manager_id` 原生 NDV 空值已核对。本轮未重跑阶段 0 |
| PREP-06 SPI | 范围已核验 | [D7](decisions.md#approved) 限 M01 的 N01、C01、C02。现有默认方法和三处转发定位已核实。接口与 T01 已在功能分支验证 |
| PREP-07 权限 | 方案已批准 | [D8](decisions.md#approved) 采用 W、R、X。归档仅有 `phase0` 身份，1.1 临时环境的授权、有效期与代次见 I03 |
| PREP-08 原生测试 | 已建立 T0 基线 | [T0-04](acceptance.md#prep-t0) 覆盖 6 个模块、13 个测试类，共 479 例，474 通过、5 跳过、0 失败、0 错误。未执行新增功能测试 |
| PREP-09 CI | 文档合入单独获批 | 负责人分别批准文档基线和本轮准入记录以本地文档测试、链接和差异核验替代远端 CI。未取得远端 CI 运行结果。1.1 的 CI 例外另行获批，见[变更历史](decisions.md#history) |

**1.1 交接边界**　已从包含本轮复核记录的 `develop`（`9ed3a8c66a7c`）建立 `feature/phase1-statistics-scope`。已确认与 `b7e30ef33426` 的差异仅为管理文档。M01 用句柄夹具验证对象与列绑定，M02 核验管理员映射，M03 在两者通过后验证复用判定与缓存键。新增测试先复现失败，再实施。按 [T01](design-v1.md#t01)、[T02](design-v1.md#t02) 和[分步标准](acceptance.md#gates)交付。真实权限核验见 I03，本次合入与 CI 处理见[集成记录](acceptance.md#p1-01-merge)。

<a id="deps"></a>

## 1　模块台账

直接依赖只列实际消费的前置成果。比如 M12 可以用 M07 的人工样本独立验证，但 1.4 正式交接必须使用 1.3 的真实发布。先在各模块复现失败用例，再实现通过路径。每步仅增加该步行为，无须为每个模块添加生产开关。

点击模块看设计，点击依赖看前置状态。N、C、R、T 链接到[代码映射](design-v1.md#mapping)。后两列只记录真实研发状态和提交，不填建议分支名或基线提交。

| 步骤 | 模块 | 直接依赖 | 交付成果 | 代码映射 | 定向测试 | 状态 | 实际提交 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1.1 | <a id="p-m01"></a>[M01 统计对象与范围](design-v1.md#m01) | [0.1](acceptance.md#baseline) | 分辨基础表、远端身份和列绑定 | [N01](design-v1.md#n01) [N02](design-v1.md#n02) [C01](design-v1.md#c01) [C02](design-v1.md#c02) [R01](design-v1.md#r01) | [T01](design-v1.md#t01) | 已完成 | `fc583768f890`、`8e486712701f`、`e02c9f2d11a8` |
| 1.1 | <a id="p-m02"></a>[M02 管理员权限映射](design-v1.md#m02) | [0.1](acceptance.md#baseline) | 从受控身份解析有效范围 | [N03](design-v1.md#n03) [N04](design-v1.md#n04) | [T02](design-v1.md#t02) | 已完成 | `bf409638d9af`、`8e486712701f` |
| 1.1 | <a id="p-m03"></a>[M03 复用资格与缓存键](design-v1.md#m03) | [M01](#p-m01)、[M02](#p-m02) | 生成共享键或明确拒用原因 | [N03](design-v1.md#n03) [R02](design-v1.md#r02) | [T02](design-v1.md#t02) | 已完成 | `3a93ba63d419`、`8e486712701f` |
| 1.2 | <a id="p-m04"></a>[M04 最小存储模型](design-v1.md#m04) | [M03](#p-m03) | 表达一个可回读的行数版本 | [N05](design-v1.md#n05) [N06](design-v1.md#n06) [C03](design-v1.md#c03) | [T03](design-v1.md#t03) | 已完成 | `1bb8d2b35538`、`0d0621bce718` |
| 1.2 | <a id="p-m05"></a>[M05 原子发布与回滚](design-v1.md#m05) | [M04](#p-m04) | 让读者只看到完整提交 | [N06](design-v1.md#n06) | [T03](design-v1.md#t03) | 已完成 | `0d0621bce718`、`5b57df023d00` |
| 1.2 | <a id="p-m06"></a>[M06 幂等与乱序保护](design-v1.md#m06) | [M05](#p-m05) | 重试不重复生效，旧批次不覆盖新批次 | [N06](design-v1.md#n06) | [T03](design-v1.md#t03) | 已完成 | `144620e17b58`、`5b57df023d00`、`3d5385a8249b` |
| 1.2 | <a id="p-m07"></a>[M07 已发布版本读取](design-v1.md#m07) | [M04](#p-m04)、[M05](#p-m05) | 按完整范围键批量回读 | [N06](design-v1.md#n06) | [T03](design-v1.md#t03) | 已完成 | `5b57df023d00`、`3d5385a8249b` |
| 1.3 | <a id="p-m08"></a>[M08 托管入口与参数](design-v1.md#m08) | [M01](#p-m01) | 只给 MySQL 注册目标及列属性 | [N07](design-v1.md#n07) [N08](design-v1.md#n08) [C04](design-v1.md#c04) [C05](design-v1.md#c05) [R03](design-v1.md#r03) | [T04](design-v1.md#t04) | 未开始 | — |
| 1.3 | <a id="p-m09"></a>[M09 维护身份授权](design-v1.md#m09) | [M03](#p-m03)、[M08](#p-m08) | 保留原授权，再验证可见范围 | [C03](design-v1.md#c03) [C06](design-v1.md#c06) [R04](design-v1.md#r04) | [T05](design-v1.md#t05) | 未开始 | — |
| 1.3 | <a id="p-m10"></a>[M10 MySQL 行数采集](design-v1.md#m10) | [M01](#p-m01)、[M08](#p-m08) | 声明整表行数并复用聚合 | [N02](design-v1.md#n02) [N08](design-v1.md#n08) [R05](design-v1.md#r05) | [T04](design-v1.md#t04) [T05](design-v1.md#t05) | 未开始 | — |
| 1.3 | <a id="p-m11"></a>[M11 采集生命周期与发布](design-v1.md#m11) | [M06](#p-m06)、[M09](#p-m09)、[M10](#p-m10) | 按 [D11](decisions.md#p1-03-start) 在原事务成功后发布，分开记录取消和批次复核结果 | [N04](design-v1.md#n04) [N09](design-v1.md#n09) [N10](design-v1.md#n10) [C06](design-v1.md#c06) [C07](design-v1.md#c07) [C08](design-v1.md#c08) [C09](design-v1.md#c09) [R06](design-v1.md#r06) | [T05](design-v1.md#t05) [T06](design-v1.md#t06) | 未开始 | — |
| 1.4 | <a id="p-m12"></a>[M12 查询内预取与固定](design-v1.md#m12) | [M03](#p-m03)、[M07](#p-m07) | 共享截止时刻，批读去重，固定每键结果并回收资源 | [N04](design-v1.md#n04) [N09](design-v1.md#n09) [C06](design-v1.md#c06) [C07](design-v1.md#c07) [C09](design-v1.md#c09) [C10](design-v1.md#c10) | [T07](design-v1.md#t07) [T10](design-v1.md#t10) | 未登记 | — |
| 1.4 | <a id="p-m13"></a>[M13 关系适用性](design-v1.md#m13) | [M01](#p-m01) | 先用原生预计算，拒绝不等价关系 | [N02](design-v1.md#n02) [C11](design-v1.md#c11) [R07](design-v1.md#r07) | [T01](design-v1.md#t01) [T08](design-v1.md#t08) | 未登记 | — |
| 1.4 | <a id="p-m14"></a>[M14 方案 1 行数选源](design-v1.md#m14) | [M12](#p-m12)、[M13](#p-m13) | 已知含零保留，未知可补 | [N11](design-v1.md#n11) [C06](design-v1.md#c06) [R08](design-v1.md#r08) | [T09](design-v1.md#t09) | 未登记 | — |
| 1.4 | <a id="p-m15"></a>[M15 展示与规划取证](design-v1.md#m15) | [M14](#p-m14) | 关联读取等待、版本、字段来源和扫描估计 | [N09](design-v1.md#n09) [C07](design-v1.md#c07) [C11](design-v1.md#c11) [R09](design-v1.md#r09) | [T08](design-v1.md#t08) [T10](design-v1.md#t10) | 未登记 | — |
| 1.5 | <a id="p-m16"></a>[M16 单列 NDV 采集发布](design-v1.md#m16) | [M10](#p-m10)、[M11](#p-m11) | 行数和指定列 NDV 同版发布 | [N02](design-v1.md#n02) [N05](design-v1.md#n05) [N06](design-v1.md#n06) [N08](design-v1.md#n08) [N10](design-v1.md#n10) [R05](design-v1.md#r05) | [T03](design-v1.md#t03) [T04](design-v1.md#t04) [T06](design-v1.md#t06) | 未登记 | — |
| 1.5 | <a id="p-m17"></a>[M17 NDV 补缺与相容性](design-v1.md#m17) | [M14](#p-m14)、[M16](#p-m16) | 逐字段选择，按关联组回退 | [N11](design-v1.md#n11) [R08](design-v1.md#r08) | [T09](design-v1.md#t09) | 未登记 | — |
| 1.5 | <a id="p-m18"></a>[M18 跨查询端到端验收](design-v1.md#m18) | [M11](#p-m11)、[M15](#p-m15)、[M17](#p-m17) | 证明下一条独立业务查询采用统计 | [C03](design-v1.md#c03) [R09](design-v1.md#r09) [R10](design-v1.md#r10) | [T10](design-v1.md#t10) | 未登记 | — |

每个模块完成后核对实际提交、代码映射和[测试证据](acceptance.md#results)。实际提交与模块按对应关系登记。受阻时记录影响及恢复条件。模块完成不代表步骤已验收。

模块状态使用未开始、研发中、测试中、待验收、已完成、受阻、取消。取消须负责人确认。未登记表示尚无可核实的实施记录。受阻时记录恢复条件和问题编号。

<a id="handoff"></a>

## 2　步骤交接

按[实施顺序](implementation.md#steps)核对实际分支、基线和交付提交。每步分别记录测试结论、负责人确认和合入情况。

步骤按未启动 → 已批准启动 → 研发中 → 集成测试 → 待验收 → 待负责人确认 → 待合入 → 已集成更新。失败返回责任模块，受阻时登记恢复条件。终验独立记录结论，后续发布另行审批。

| 步骤与聊天 | 状态 | 实际分支及起点 | 交付提交 | 验收及 CI 证据 | 负责人确认 | 合入提交 | 遗留项与下一步 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 文档基线 · P1-00 | 已集成 | `feature/phase1-docs-baseline` · `d9cc3d25d317` | 原始 `ba9150705165`，恢复 `de89d841e17c` | [本地核验](acceptance.md#results)，远端 CI 获单次例外 | P1-00-01、恢复原历史及本地合入已批准 | `b7e30ef33426` | I04 已关闭，已清理合并后的临时分支 |
| 1.1 · P1-01 | 已集成 | `feature/phase1-statistics-scope` · `9ed3a8c66a7c` | [5 次代码、2 次文档提交](implementation.md#p1-01-handoff)，截至 `97573d417558` | [P1-00 技术验收通过](acceptance.md#p1-01-review)。[本地 T2](acceptance.md#p1-01-tests) 504 通过、5 既有跳过，CI 按授权跳过 | [已确认正式交付](decisions.md#p1-01-delivery)，已批准本地合入并保留功能分支 | `d0d3d47affdd` | T03 验证真实回读，M08 补测装配，I03 留存关闭时零访问证据 |
| 1.2 · P1-02 | 已集成 | `feature/phase1-statistics-store` · 重放基线 `0b8d849b7df4` | [5 次代码、4 次文档提交](../handover/phase1/P1-02.md#commits)，截至 `58a455619da3` | [T2](acceptance.md#p1-02-merge) 521 通过、5 既有跳过。T03 17 项通过，未执行远端 CI | [已批准交付及本地合入](decisions.md#p1-02-delivery)，保留功能分支 | [合入提交](acceptance.md#p1-02-merge) `368a4a0c39ac` | [P1-02-R01](acceptance.md#p1-02-r01) 已关闭，真实装配后补验 I03 |
| 1.3 · P1-03 | 已批准启动 | `feature/phase1-mysql-analyze` · [本地文档合入点](#p1-03-base) | — | [前置复核通过](acceptance.md#p1-03-entry)，本步尚未测试 | [D11 方案 A 及 M08–M11 已获批](decisions.md#p1-03-start) | — | 按[实施顺序](implementation.md#p1-03-plan)先建立 T0，装配后补验 I03 |
| 1.4 · P1-04 | 未启动 | — | — | — | — | — | 核对 1.3 合入及 [D12](decisions.md#d12-planning)，按[验收手册 3.5](acceptance.md#planning-reads)实测，参数待定 |
| 1.5 · P1-05 | 未启动 | — | — | — | — | — | 核对 1.4 合入及真实缺项 |
| 终验 · P1-06 | 未启动 | — | — | — | — | — | 五步集成后核对 [A01–A15](acceptance.md#final) |

<a id="p1-03-base"></a>

**P1-03 分支起点**　`368a4a0c39ac` 是 1.2 合入点。按负责人指定的顺序，先将五份管理文档合入本地 `develop`，再从该文档合入点创建 `feature/phase1-mysql-analyze`。可用 `git log -1 --first-parent --merges --format='%H %P' --fixed-strings --grep='Merge phase 1 documentation for managed ANALYZE readiness' develop` 定位，第一父提交应为 `368a4a0c39ac`。建分支时核对 HEAD 与该合入点一致，模块提交列仅登记实际实施提交。

**历史复核**　原文档分支在三分支对齐时转为备份。删除备份前已导出 Git bundle。恢复时按负责人批准保留原提交历史。`git merge-base --is-ancestor ba9150705165 b7e30ef33426` 成功，`git diff --stat d9cc3d25d317 b7e30ef33426` 仅含 10 个文件、1,717 行新增。阶段 0 的三份本地文件与 `docs/phase1-dev.md` 均与 `ed8af308a9d6` 一致。

<a id="issues"></a>

## 3　遗留事项

| 编号 | 影响 | 当前依据 | 解除条件 |
| --- | --- | --- | --- |
| I01 | 开发起点 | 此前查询远端失败，现已复核授权的 `origin`。本地两项提交与远端 297 项提交已在 `d9cc3d25d317` 合并并推送。当时定向查询仅返回 `master`，未见远端 `develop`、文档分支或 1.1 分支 | 1.1 合入时按授权跳过 CI。P1-02 启动核对 `origin/develop` 与本地 `develop` 均为 `10a6b77c239b`。P1-03 准入复核时 `origin/develop` 仍为该提交，本地 `368a4a0c39ac` 领先 12 个提交。按本地基线启动，推送另审 |
| I02 | 实现选择 | 2026-12-13 项目负责人已确认 [D1–D6](decisions.md#decisions) | 已关闭，见[决策历史](decisions.md#history)。[其余待定事项](decisions.md#open)单独跟踪 |
| I03 | 实验复现 | 阶段 0 实验服务已关停。归档 `commands.md` 的 Trino 与 MySQL 均使用 `phase0`，不能证明 W、R、X 权限 | [1.1 临时环境](acceptance.md#p1-01-tests)已验证 W、R、X 及拒用反例。后续完整实验须按[环境准备](acceptance.md#environment)重新登记实际权限、冻结代次和有效期。1.2 已验证[独立 PostgreSQL](acceptance.md#p1-02-results)及空集零连接。1.3 在真实 MySQL 装配下独立核实代理身份，按 [T05、T06](acceptance.md#d11-tests) 取得关闭托管能力时统计库零连接、零语句的库端记录 |
| I04 | 文档交接 | 合入点已核验全部 10 个文件和 669 处阶段 1 本地链接。同步上游后三处行号漂移，本轮按符号复核 [C02](design-v1.md#c02)、[C03](design-v1.md#c03)、[R06](design-v1.md#r06) | 已关闭。总体设计与需求中的 18 处跨仓库引用仍需同级 Presto 源码 |
| I05 | 容器测试 | 最初未找到 Docker socket。负责人启动服务后，经授权核验 Docker 29.10.1，并运行 MySQL 8.0.41 原生统计测试 | 已关闭，见 [T0-04](acceptance.md#prep-t0)。此容器未重建阶段 0 的 `item` 数据 |
| I06 | 存储操作超时 | M07 首轮仅靠 JDBC 网络超时，持锁时读写超过 1 秒和 5 秒。P1-02 增加服务端语句时限及清理余量 | [D12 复测及 T2](acceptance.md#p1-02-results)在本机通过。本地问题已关闭，[查询保护原则](decisions.md#d12-planning)已确认，参数留待 1.4 实测 |
| P1-02-R01 | M06、M07 验收阻断 | P1-00 首次验收暂不通过。代次正确但 UUID 非法的记录会进入读取结果并被复核误判为同代冲突。P1-02 在 `b937dce61be0` 修复 | [修复前复现、修复后 T03、T2 和定向 verify](acceptance.md#p1-02-r01)已完成。负责人确认 P1-00 已批准交付，[已关闭](acceptance.md#p1-02-merge)，重放后修复提交 `3d5385a8249b` |

新增问题时记录发现轮次、受影响的模块和步骤、处理人、下一步及复验依据。关闭时保留原条目与结论。
