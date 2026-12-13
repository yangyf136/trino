# 阶段 1　研发进度与模块依赖

[技术设计](design-v1.md) · [工程实施](implementation.md) · **研发进度** · [技术决策](decisions.md) · [测试验收](acceptance.md)

**2026-12-13 基线审查**　阶段 1 研发起点为 `dbe38e991110`。阶段 0 有[实测归档](acceptance.md#baseline)。阶段 1 尚无模块交付提交或功能测试结论。`—` 表示尚无记录。

<a id="prep"></a>

## P1-PREP　研发准备

**当前阶段**　P1-00 已收到[第十六节 Q1–Q7 的批准](decisions.md#approved)。当前进行文档基线准备，尚未进入 P1-01。以下检查日期为 2026-12-13。

| 编号 | 状态 | 事实及下一项核验 |
| --- | --- | --- |
| PREP-01 实施管理 | 已确认 | 四级管理、五步交付、七个聊天，见[实施规范](implementation.md#steps) |
| PREP-02 Git 初始化 | 本地已核验 | `master` 和 `develop` 均指向 `dbe38e991110`。带注释的 `aqp-phase0-native` 解引用为 `aac4ddd3ecab`，与 `AQP/phase0-native` 一致。远端见 I01 |
| PREP-03 文档基线 | 本地待审 | 从 `develop` 建立 `feature/phase1-docs-baseline`，共同起点为 `dbe38e991110`。负责人确认[方案 C](decisions.md#history)的 10 个文件。合入后在新工作树复验，见 I04 |
| PREP-04 工具链 | 版本核对通过 | `java -version` 为 Temurin 25.0.4，`./mvnw --version` 为 Maven 3.9.16。Docker 客户端和服务端均为 29.10.1。仅核实版本，尚未执行容器测试，见 I05 |
| PREP-05 原生归档 | 归档已核对 | `aac4ddd3ecab` 的 S01–S09 报告及原始资料见[实测基线](acceptance.md#baseline)。新环境另行复核 |
| PREP-06 SPI | 已批准 | Q6 / D7 限 N01、C01、C02，实际改动与包装器回归尚未执行 |
| PREP-07 权限 | 方案已批准 | Q7 / D8 采用 W、R、X。实验登记实际授权、映射起止时间和数据代次，验证拒用反例 |
| PREP-08 原生测试 | 未执行 | 在确认的研发基线上运行[原有测试](acceptance.md#verification)，登记执行、失败及跳过情况 |
| PREP-09 CI | 未核实 | 本地存在 [CI 工作流](../../.github/workflows/ci.yml)，待核对 fork 的实际运行状态和合并检查 |

<a id="deps"></a>

## 1　模块台账

直接依赖只列实际消费的前置成果。比如 M12 可以用 M07 的人工样本独立验证，但 1.4 正式交接必须使用 1.3 的真实发布。先在各模块复现失败用例，再实现通过路径。每步仅增加该步行为，无须为每个模块添加生产开关。

点击模块看设计，点击依赖看前置状态。N、C、R、T 链接到[代码映射](design-v1.md#mapping)。后两列只记录真实研发状态和提交，不填建议分支名或基线提交。

| 步骤 | 模块 | 直接依赖 | 交付成果 | 代码映射 | 定向测试 | 状态 | 实际提交 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1.1 | <a id="p-m01"></a>[M01 统计对象与范围](design-v1.md#m01) | [0.1](acceptance.md#baseline) | 分辨基础表、远端身份和列绑定 | [N01](design-v1.md#n01) [N02](design-v1.md#n02) [C01](design-v1.md#c01) [C02](design-v1.md#c02) [R01](design-v1.md#r01) | [T01](design-v1.md#t01) | 未登记 | — |
| 1.1 | <a id="p-m02"></a>[M02 管理员权限映射](design-v1.md#m02) | [0.1](acceptance.md#baseline) | 从受控身份解析有效范围 | [N03](design-v1.md#n03) [N04](design-v1.md#n04) | [T02](design-v1.md#t02) | 未登记 | — |
| 1.1 | <a id="p-m03"></a>[M03 复用资格与缓存键](design-v1.md#m03) | [M01](#p-m01)、[M02](#p-m02) | 生成共享键或明确拒用原因 | [N03](design-v1.md#n03) [R02](design-v1.md#r02) | [T02](design-v1.md#t02) | 未登记 | — |
| 1.2 | <a id="p-m04"></a>[M04 最小存储模型](design-v1.md#m04) | [M03](#p-m03) | 表达一个可回读的行数版本 | [N05](design-v1.md#n05) [N06](design-v1.md#n06) [C03](design-v1.md#c03) | [T03](design-v1.md#t03) | 未登记 | — |
| 1.2 | <a id="p-m05"></a>[M05 原子发布与回滚](design-v1.md#m05) | [M04](#p-m04) | 让读者只看到完整提交 | [N06](design-v1.md#n06) | [T03](design-v1.md#t03) | 未登记 | — |
| 1.2 | <a id="p-m06"></a>[M06 幂等与乱序保护](design-v1.md#m06) | [M05](#p-m05) | 重试不重复生效，旧批次不覆盖新批次 | [N06](design-v1.md#n06) | [T03](design-v1.md#t03) | 未登记 | — |
| 1.2 | <a id="p-m07"></a>[M07 已发布版本读取](design-v1.md#m07) | [M04](#p-m04)、[M05](#p-m05) | 按完整范围键批量回读 | [N06](design-v1.md#n06) | [T03](design-v1.md#t03) | 未登记 | — |
| 1.3 | <a id="p-m08"></a>[M08 托管入口与参数](design-v1.md#m08) | [M01](#p-m01) | 只给 MySQL 注册目标及列属性 | [N07](design-v1.md#n07) [N08](design-v1.md#n08) [C04](design-v1.md#c04) [C05](design-v1.md#c05) [R03](design-v1.md#r03) | [T04](design-v1.md#t04) | 未登记 | — |
| 1.3 | <a id="p-m09"></a>[M09 维护身份授权](design-v1.md#m09) | [M03](#p-m03)、[M08](#p-m08) | 保留原授权，再验证可见范围 | [C03](design-v1.md#c03) [C06](design-v1.md#c06) [R04](design-v1.md#r04) | [T05](design-v1.md#t05) | 未登记 | — |
| 1.3 | <a id="p-m10"></a>[M10 MySQL 行数采集](design-v1.md#m10) | [M01](#p-m01)、[M08](#p-m08) | 声明整表行数并复用聚合 | [N02](design-v1.md#n02) [N08](design-v1.md#n08) [R05](design-v1.md#r05) | [T04](design-v1.md#t04) [T05](design-v1.md#t05) | 未登记 | — |
| 1.3 | <a id="p-m11"></a>[M11 采集生命周期与发布](design-v1.md#m11) | [M06](#p-m06)、[M09](#p-m09)、[M10](#p-m10) | 真实回调到独立库，保持失败语义 | [N04](design-v1.md#n04) [N09](design-v1.md#n09) [N10](design-v1.md#n10) [C06](design-v1.md#c06) [C07](design-v1.md#c07) [C08](design-v1.md#c08) [C09](design-v1.md#c09) [R06](design-v1.md#r06) | [T05](design-v1.md#t05) [T06](design-v1.md#t06) | 未登记 | — |
| 1.4 | <a id="p-m12"></a>[M12 查询内预取与固定](design-v1.md#m12) | [M03](#p-m03)、[M07](#p-m07) | 固定命中、缺失或超时状态 | [N04](design-v1.md#n04) [N09](design-v1.md#n09) [C06](design-v1.md#c06) [C07](design-v1.md#c07) [C09](design-v1.md#c09) [C10](design-v1.md#c10) | [T07](design-v1.md#t07) | 未登记 | — |
| 1.4 | <a id="p-m13"></a>[M13 关系适用性](design-v1.md#m13) | [M01](#p-m01) | 先用原生预计算，拒绝不等价关系 | [N02](design-v1.md#n02) [C11](design-v1.md#c11) [R07](design-v1.md#r07) | [T01](design-v1.md#t01) [T08](design-v1.md#t08) | 未登记 | — |
| 1.4 | <a id="p-m14"></a>[M14 方案 1 行数选源](design-v1.md#m14) | [M12](#p-m12)、[M13](#p-m13) | 已知含零保留，未知可补 | [N11](design-v1.md#n11) [C06](design-v1.md#c06) [R08](design-v1.md#r08) | [T09](design-v1.md#t09) | 未登记 | — |
| 1.4 | <a id="p-m15"></a>[M15 展示与规划取证](design-v1.md#m15) | [M14](#p-m14) | 将版本、字段来源和扫描估计关联 | [N09](design-v1.md#n09) [C07](design-v1.md#c07) [C11](design-v1.md#c11) [R09](design-v1.md#r09) | [T08](design-v1.md#t08) [T10](design-v1.md#t10) | 未登记 | — |
| 1.5 | <a id="p-m16"></a>[M16 单列 NDV 采集发布](design-v1.md#m16) | [M10](#p-m10)、[M11](#p-m11) | 行数和指定列 NDV 同版发布 | [N02](design-v1.md#n02) [N05](design-v1.md#n05) [N06](design-v1.md#n06) [N08](design-v1.md#n08) [N10](design-v1.md#n10) [R05](design-v1.md#r05) | [T03](design-v1.md#t03) [T04](design-v1.md#t04) [T06](design-v1.md#t06) | 未登记 | — |
| 1.5 | <a id="p-m17"></a>[M17 NDV 补缺与相容性](design-v1.md#m17) | [M14](#p-m14)、[M16](#p-m16) | 逐字段选择，按关联组回退 | [N11](design-v1.md#n11) [R08](design-v1.md#r08) | [T09](design-v1.md#t09) | 未登记 | — |
| 1.5 | <a id="p-m18"></a>[M18 跨查询端到端验收](design-v1.md#m18) | [M11](#p-m11)、[M15](#p-m15)、[M17](#p-m17) | 证明下一条独立业务查询采用统计 | [C03](design-v1.md#c03) [R09](design-v1.md#r09) [R10](design-v1.md#r10) | [T10](design-v1.md#t10) | 未登记 | — |

每个模块完成后核对实际提交、代码映射和[测试证据](acceptance.md#results)。实际提交与模块按对应关系登记。受阻时记录影响及恢复条件。模块完成不代表步骤已验收。

模块状态使用未开始、研发中、测试中、待验收、已完成、受阻、取消。取消须负责人确认。未登记表示尚无可核实的实施记录。受阻时记录恢复条件和问题编号。

<a id="handoff"></a>

## 2　步骤交接

按[实施顺序](implementation.md#steps)核对实际分支、基线和交付提交。每步分别记录测试结论、负责人确认和合入情况。

步骤按未启动 → 研发中 → 集成测试 → 待验收 → 待负责人确认 → 待合入 → 已集成更新。失败返回责任模块，受阻时登记恢复条件。终验独立记录结论，后续发布另行审批。

| 步骤与聊天 | 状态 | 实际分支及起点 | 交付提交 | 验收及 CI 证据 | 负责人确认 | 合入提交 | 遗留项与下一步 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 文档基线 · P1-00 | 本地待审 | `feature/phase1-docs-baseline` · `dbe38e991110` | 本表首次入库提交¹ | [文档检查](acceptance.md#results)，CI 未核实 | Q3、P1-00-01 范围已确认 | — | I01、I04，等待远端核验及合入审批 |
| 1.1 · P1-01 | 未启动 | — | — | — | — | — | 核对 P1-PREP |
| 1.2 · P1-02 | 未启动 | — | — | — | — | — | 核对 1.1 合入及 D9、D10、D12 |
| 1.3 · P1-03 | 未启动 | — | — | — | — | — | 核对 1.2 合入及 D11 |
| 1.4 · P1-04 | 未启动 | — | — | — | — | — | 核对 1.3 合入及 D12 |
| 1.5 · P1-05 | 未启动 | — | — | — | — | — | 核对 1.4 合入及真实缺项 |
| 终验 · P1-06 | 未启动 | — | — | — | — | — | 五步集成后核对 [A01–A15](acceptance.md#final) |

¹ 在含文档基线的分支运行 `git log -1 --diff-filter=A --format=%H -- docs/phase1/progress.md` 取得首次提交号。合入时另记合入提交。

<a id="issues"></a>

## 3　遗留事项

| 编号 | 影响 | 当前依据 | 解除条件 |
| --- | --- | --- | --- |
| I01 | 开发起点 | 本地缺失引用已补齐。此前 `git ls-remote` 返回 `Error in the HTTP2 framing layer`。本次本地跟踪引用 `origin/master` 为 `541df8b6f6f2`，比本地 `master` 多 297 个提交，不能据此判断远端 `develop` 状态 | P1-00 保留 Q2 起点。同步前仅核对授权的 `origin`，核实同名分支和标签。发现差异先交负责人确认，不自动移动基线 |
| I02 | 实现选择 | 2026-12-13 项目负责人已确认 [D1–D6](decisions.md#decisions) | 已关闭，见[决策历史](decisions.md#history)。[其余待定事项](decisions.md#open)单独跟踪 |
| I03 | 实验复现 | 阶段 0 服务已关停，原有结果只作对照 | 按[环境准备](acceptance.md#environment)复核数据指纹、权限、统计缺项与独立库配置 |
| I04 | 文档交接 | P1-00-01 已明确暂存范围。三份阶段 0 同名文件与归档不同，均保留。总体设计和需求另有 18 处指向仓库外 Presto 源码的引用 | P1-00 在合入后从新工作树核验 10 个文件及阶段 1 文档链接。查看跨仓库引用需同级 Presto 源码 |
| I05 | 容器测试 | 最初未找到 Docker socket。负责人启动服务后，沙箱内访问被拒，经授权只读查询成功 | 服务可用性问题已关闭，`docker version` 返回服务端 29.10.1。实际容器测试另行登记 |

新增问题时记录发现轮次、受影响的模块和步骤、处理人、下一步及复验依据。关闭时保留原条目与结论。
