# 阶段 1　研发进度与模块依赖

[技术设计](design-v1.md) · [工程实施](implementation.md) · **研发进度** · [技术决策](decisions.md) · [测试验收](acceptance.md) · [编号规范](implementation.md#numbering)

**当前进度 · 2026-12-30**　1.1、1.2 原交付保留。P1-01 本轮迭代已通过[独立验收并合入本地 `develop`](acceptance.md#scope-integration)。负责人已[批准 P1-02 启动](decisions.md#scope-delivery)，P1-00 在[首次送审](acceptance.md#store-iteration)后退回 P1-02-R02。[整改和本地复测](acceptance.md#p1-02-r02)完成，待 P1-00 独立复验。P1-03 仍待 1.2 合入及联合复验，1.4、1.5 和独立终验未启动。

**下一项**　P1-00 复核[独立交接](../handover/phase1/P1-02-iteration.md)和[整改映射](../P1-02.md#r02)。负责人确认后另审合入、CI 和联合回归。保留现有分支，不启动 1.3。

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

**1.1 原交接边界（历史）**　已从包含本轮复核记录的 `develop`（`9ed3a8c66a7c`）建立 `feature/phase1-statistics-scope`。已确认与 `b7e30ef33426` 的差异仅为管理文档。M01 用句柄夹具验证对象与列绑定，M02 核验管理员映射，M03 在两者通过后验证复用判定与缓存键。新增测试先复现失败，再实施。按 [T01](design-v1.md#t01)、[T02](design-v1.md#t02) 和[分步标准](acceptance.md#gates)交付。真实权限核验见 I03，本次合入与 CI 处理见[集成记录](acceptance.md#p1-01-merge)。

<a id="deps"></a>

## 1　模块台账

直接依赖只列实际消费的前置成果。表中 M01–M07 的提交和完成状态限原范围，代码与测试列同时索引本轮需要复验或调整的落点。新增工作另记在[增量台账](#delta)。步骤列表示负责交付的分支，工程顺序另有分步合入与分支重建条件。M08 的第一部分只提供注册及开关，M21 依赖这部分，完整入口在第二验收点交付。M12 可先用夹具验证，正式准入须看 1.3 真实发布。

点击模块看设计，点击依赖看前置状态。N、C、R、T 链接到[代码映射](design-v1.md#mapping)。后两列只记录真实研发状态和提交，不填建议分支名或基线提交。

| 步骤 | 模块 | 直接依赖 | 交付成果 | 代码映射 | 定向测试 | 状态 | 实际提交 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 1.1 | <a id="p-m01"></a>[M01 统计对象与范围](design-v1.md#m01) | [0.1](acceptance.md#baseline) | 分辨基础表、远端身份和列绑定 | [N01](design-v1.md#n01) [N02](design-v1.md#n02) [N15](design-v1.md#n15) [C01](design-v1.md#c01) [C02](design-v1.md#c02) [C23](design-v1.md#c23) [R01](design-v1.md#r01) | [T01](design-v1.md#t01) [T27](design-v1.md#t27) | 已完成（原范围） | `fc583768f890`、`8e486712701f`、`e02c9f2d11a8` |
| 1.1 | <a id="p-m02"></a>[M02 管理员权限映射](design-v1.md#m02) | [0.1](acceptance.md#baseline) | 从受控身份解析有效范围 | [N03](design-v1.md#n03) [N04](design-v1.md#n04) [N16](design-v1.md#n16) [N23](design-v1.md#n23) [C25](design-v1.md#c25) | [T02](design-v1.md#t02) [T15](design-v1.md#t15) [T16](design-v1.md#t16) | 已完成（原范围） | `bf409638d9af`、`8e486712701f` |
| 1.1 | <a id="p-m03"></a>[M03 复用资格与缓存键](design-v1.md#m03) | [M01](#p-m01)、[M02](#p-m02) | 生成共享键或明确拒用原因 | [N03](design-v1.md#n03) [N15](design-v1.md#n15) [C23](design-v1.md#c23) [R02](design-v1.md#r02) | [T02](design-v1.md#t02) [T15](design-v1.md#t15) [T27](design-v1.md#t27) | 已完成（原范围） | `3a93ba63d419`、`8e486712701f` |
| 1.1 | <a id="p-m19"></a>[M19 可信源端身份](design-v1.md#m19) | [M01](#p-m01)、[M02](#p-m02)、[M03](#p-m03) | 固定来源绑定、拒绝代理和实际 JDBC 连接核验 | [N02](design-v1.md#n02) [N03](design-v1.md#n03) [N08](design-v1.md#n08) [N14](design-v1.md#n14) [N15](design-v1.md#n15) [N16](design-v1.md#n16) [N23](design-v1.md#n23) [C05](design-v1.md#c05) [C21](design-v1.md#c21) [C22](design-v1.md#c22) [C23](design-v1.md#c23) [C25](design-v1.md#c25) | [T01](design-v1.md#t01) [T02](design-v1.md#t02) [T13](design-v1.md#t13) [T15](design-v1.md#t15) [T16](design-v1.md#t16) [T23](design-v1.md#t23) [T24](design-v1.md#t24) [T27](design-v1.md#t27) [T30](design-v1.md#t30) | 已完成 | [7 次提交](../P1-01.md#iteration) |
| 1.2 | <a id="p-m04"></a>[M04 最小存储模型](design-v1.md#m04) | [M03](#p-m03) | 表达一个可回读的行数版本 | [N05](design-v1.md#n05) [N06](design-v1.md#n06) [N18](design-v1.md#n18) [C03](design-v1.md#c03) | [T03](design-v1.md#t03) | 待验收（R02 复验） | 原版 `1bb8d2b35538`、`0d0621bce718`。本轮 `721be144a67a`、`021b034ee12a` |
| 1.2 | <a id="p-m05"></a>[M05 原子发布与回滚](design-v1.md#m05) | [M04](#p-m04) | 让读者只看到完整提交 | [N06](design-v1.md#n06) [N19](design-v1.md#n19) | [T03](design-v1.md#t03) [T20](design-v1.md#t20) | 待验收（R02 复验） | 原版 `0d0621bce718`、`5b57df023d00`。本轮 `021b034ee12a`、`ee76884c1440`、`a533cc8e3562` |
| 1.2 | <a id="p-m06"></a>[M06 幂等与乱序保护](design-v1.md#m06) | [M05](#p-m05) | 重试不重复生效，旧批次不覆盖新批次 | [N06](design-v1.md#n06) [N19](design-v1.md#n19) | [T03](design-v1.md#t03) [T20](design-v1.md#t20) [T26](design-v1.md#t26) | 待验收（R02 复验） | 原版 `144620e17b58`、`5b57df023d00`、`3d5385a8249b`。本轮 `021b034ee12a`、`ee76884c1440`、`a533cc8e3562` |
| 1.2 | <a id="p-m07"></a>[M07 已发布版本读取](design-v1.md#m07) | [M04](#p-m04)、[M05](#p-m05) | 按完整范围键批量回读 | [N06](design-v1.md#n06) [N19](design-v1.md#n19) | [T03](design-v1.md#t03) [T20](design-v1.md#t20) [T26](design-v1.md#t26) | 待验收（R02 复验） | 原版 `5b57df023d00`、`3d5385a8249b`。本轮 `021b034ee12a`、`ee76884c1440`、`a533cc8e3562` |
| 1.2 | <a id="p-m20"></a>[M20 对象生命周期](design-v1.md#m20) | [M03](#p-m03)、[M04](#p-m04)、[M19](#p-m19) | 持久化对象状态、换代与隔离恢复 | [N03](design-v1.md#n03) [N05](design-v1.md#n05) [N17](design-v1.md#n17) [N18](design-v1.md#n18) [N19](design-v1.md#n19) | [T03](design-v1.md#t03) [T17](design-v1.md#t17) [T18](design-v1.md#t18) [T19](design-v1.md#t19) [T20](design-v1.md#t20) [T21](design-v1.md#t21) [T27](design-v1.md#t27) [T28](design-v1.md#t28) [T29](design-v1.md#t29) | 待验收（R02 复验） | 本轮 `721be144a67a`、`f712e725926e`、`8c62b80279b5`、`ee76884c1440`、`a533cc8e3562` |
| 1.2 | <a id="p-m22"></a>[M22 对象并发保护](design-v1.md#m22) | [M05](#p-m05)、[M06](#p-m06)、[M07](#p-m07)、[M20](#p-m20) | 预留、同事务校验、受保护批读与提交复核 | [N03](design-v1.md#n03) [N06](design-v1.md#n06) [N17](design-v1.md#n17) [N19](design-v1.md#n19) | [T03](design-v1.md#t03) [T17](design-v1.md#t17) [T20](design-v1.md#t20) [T21](design-v1.md#t21) [T26](design-v1.md#t26) [T28](design-v1.md#t28) | 待验收（R02 复验） | 本轮 `021b034ee12a`、`8c62b80279b5`、`ee76884c1440`、`a533cc8e3562` |
| 1.3 | <a id="p-m08"></a>[M08 表过程与开关](design-v1.md#m08) | [M01](#p-m01)、[M19](#p-m19) | 先完成双层开关和插件装配，第二验收点接入实验参数 | [N02](design-v1.md#n02) [N04](design-v1.md#n04) [N07](design-v1.md#n07)（停用） [N08](design-v1.md#n08) [N12](design-v1.md#n12) [N13](design-v1.md#n13) [N14](design-v1.md#n14) [C04](design-v1.md#c04) [C05](design-v1.md#c05) [C09](design-v1.md#c09) [C12](design-v1.md#c12) [C13](design-v1.md#c13) [C14](design-v1.md#c14) [R03](design-v1.md#r03) | [T04](design-v1.md#t04) [T11](design-v1.md#t11) [T12](design-v1.md#t12) [T13](design-v1.md#t13) [T14](design-v1.md#t14) [T22](design-v1.md#t22) [T29](design-v1.md#t29) | 未开始 | — |
| 1.3 | <a id="p-m21"></a>[M21 集群内 DDL](design-v1.md#m21) | [M01](#p-m01)、[M08](#p-m08)、[M20](#p-m20) | 受管变更前失效、结果核对和重启恢复 | [N17](design-v1.md#n17) [N19](design-v1.md#n19) [N20](design-v1.md#n20) [C09](design-v1.md#c09) [C20](design-v1.md#c20) | [T11](design-v1.md#t11) [T17](design-v1.md#t17) [T18](design-v1.md#t18) [T19](design-v1.md#t19) [T20](design-v1.md#t20) [T21](design-v1.md#t21) [T27](design-v1.md#t27) [T28](design-v1.md#t28) [T29](design-v1.md#t29) | 未开始 | — |
| 1.3 | <a id="p-m09"></a>[M09 维护准入](design-v1.md#m09) | [M03](#p-m03)、[M08](#p-m08)、[M19](#p-m19) | 过程授权、全列读取、INSERT、维护资格、事务与绑定 | [N02](design-v1.md#n02) [N03](design-v1.md#n03) [N15](design-v1.md#n15) [C03](design-v1.md#c03) [C06](design-v1.md#c06) [C13](design-v1.md#c13) [C14](design-v1.md#c14) [R04](design-v1.md#r04) | [T05](design-v1.md#t05) [T13](design-v1.md#t13) [T15](design-v1.md#t15) [T16](design-v1.md#t16) [T22](design-v1.md#t22) | 未开始 | — |
| 1.3 | <a id="p-m10"></a>[M10 行数聚合计划](design-v1.md#m10) | [M01](#p-m01)、[M08](#p-m08)、[M09](#p-m09)、[M19](#p-m19) | 统计聚合、结果投影及下推证据 | [N13](design-v1.md#n13) [N21](design-v1.md#n21) [C06](design-v1.md#c06) [C14](design-v1.md#c14) [C15](design-v1.md#c15) [C16](design-v1.md#c16) [C17](design-v1.md#c17) [C18](design-v1.md#c18) [C21](design-v1.md#c21) [C24](design-v1.md#c24) [R05](design-v1.md#r05) [R06](design-v1.md#r06) | [T04](design-v1.md#t04) [T05](design-v1.md#t05) [T13](design-v1.md#t13) [T14](design-v1.md#t14) [T22](design-v1.md#t22) [T23](design-v1.md#t23) [T30](design-v1.md#t30) | 未开始 | — |
| 1.3 | <a id="p-m11"></a>[M11 采集生命周期与发布](design-v1.md#m11) | [M06](#p-m06)、[M09](#p-m09)、[M10](#p-m10)、[M22](#p-m22) | 一次预留、原提交后发布、取消与有界复核 | [N04](design-v1.md#n04) [N09](design-v1.md#n09) [N10](design-v1.md#n10) [N22](design-v1.md#n22) [C06](design-v1.md#c06) [C07](design-v1.md#c07) [C08](design-v1.md#c08) [C09](design-v1.md#c09) [C18](design-v1.md#c18) [C19](design-v1.md#c19) [R06](design-v1.md#r06) [R09](design-v1.md#r09) | [T05](design-v1.md#t05) [T06](design-v1.md#t06) [T11](design-v1.md#t11) [T13](design-v1.md#t13) [T20](design-v1.md#t20) [T22](design-v1.md#t22) [T24](design-v1.md#t24) [T25](design-v1.md#t25) [T26](design-v1.md#t26) [T28](design-v1.md#t28) | 未开始 | — |
| 1.4 | <a id="p-m12"></a>[M12 查询内预取与固定](design-v1.md#m12) | [M03](#p-m03)、[M07](#p-m07)、[M19](#p-m19)、[M22](#p-m22) | 共享截止时刻，批读去重，固定每键结果并回收资源 | [N04](design-v1.md#n04) [N09](design-v1.md#n09) [C06](design-v1.md#c06) [C07](design-v1.md#c07) [C09](design-v1.md#c09) [C10](design-v1.md#c10) | [T07](design-v1.md#t07) [T10](design-v1.md#t10) [T11](design-v1.md#t11) [T15](design-v1.md#t15) [T20](design-v1.md#t20) [T29](design-v1.md#t29) | 未登记 | — |
| 1.4 | <a id="p-m13"></a>[M13 关系适用性](design-v1.md#m13) | [M01](#p-m01)、[M19](#p-m19) | 先用原生预计算，拒绝不等价关系 | [N02](design-v1.md#n02) [C11](design-v1.md#c11) [R07](design-v1.md#r07) | [T01](design-v1.md#t01) [T08](design-v1.md#t08) | 未登记 | — |
| 1.4 | <a id="p-m14"></a>[M14 方案 1 行数选源](design-v1.md#m14) | [M12](#p-m12)、[M13](#p-m13) | D26 实验选源，原生已知含零保留，未知可补 | [N11](design-v1.md#n11) [C06](design-v1.md#c06) [R08](design-v1.md#r08) | [T09](design-v1.md#t09) | 未登记 | — |
| 1.4 | <a id="p-m15"></a>[M15 展示与规划取证](design-v1.md#m15) | [M14](#p-m14) | 关联读取等待、版本、字段来源和扫描估计 | [N09](design-v1.md#n09) [C07](design-v1.md#c07) [C11](design-v1.md#c11) [R09](design-v1.md#r09) | [T08](design-v1.md#t08) [T10](design-v1.md#t10) | 未登记 | — |
| 1.5 | <a id="p-m16"></a>[M16 单列 NDV 采集发布](design-v1.md#m16) | [M10](#p-m10)、[M11](#p-m11) | ROW_COUNT_NDV 单列与行数同版替换 | [N02](design-v1.md#n02) [N05](design-v1.md#n05) [N06](design-v1.md#n06) [N10](design-v1.md#n10) [N12](design-v1.md#n12) [N13](design-v1.md#n13) [C15](design-v1.md#c15) [R05](design-v1.md#r05) | [T03](design-v1.md#t03) [T04](design-v1.md#t04) [T06](design-v1.md#t06) [T14](design-v1.md#t14) [T23](design-v1.md#t23) [T30](design-v1.md#t30) | 未登记 | — |
| 1.5 | <a id="p-m17"></a>[M17 NDV 补缺与相容性](design-v1.md#m17) | [M14](#p-m14)、[M16](#p-m16) | 逐字段选择，按关联组回退 | [N11](design-v1.md#n11) [R08](design-v1.md#r08) | [T09](design-v1.md#t09) | 未登记 | — |
| 1.5 | <a id="p-m18"></a>[M18 跨查询端到端验收](design-v1.md#m18) | [M11](#p-m11)、[M15](#p-m15)、[M17](#p-m17) | 证明下一条独立业务查询采用统计 | [C03](design-v1.md#c03) [R09](design-v1.md#r09) [R10](design-v1.md#r10) | [T10](design-v1.md#t10) | 未登记 | — |

每个模块完成后核对实际提交、代码映射和[测试证据](acceptance.md#results)。实际提交与模块按对应关系登记。受阻时记录影响及恢复条件。模块完成不代表步骤已验收。

模块状态使用未开始、研发中、测试中、待验收、已完成、受阻、取消。取消须负责人确认。未登记表示尚无可核实的实施记录。受阻时记录恢复条件和问题编号。

<a id="delta"></a>

### 1.1　两项迭代、分步合入与 P1-03 验收

| 顺序与责任 | 范围及输入 | 输出及证据 | 当前状态 | 本轮实际提交 |
| --- | --- | --- | --- | --- |
| 1 · P1-01 | 在 `feature/phase1-statistics-scope` 迭代 M01–M03，新增 [M19](#p-m19) | 可信绑定、拒用结果、K 版本及样例、真实连接与回归。负责人已确认交付并批准合入 | 已集成 | [7 个代码提交、34 个 Java 文件](../P1-01.md#iteration) · [合入 `d99a5a87a796`](acceptance.md#scope-integration) |
| 2 · P1-02 | 在 `feature/phase1-statistics-store` 从合入点 `d99a5a87a796` 开始，迭代 M04–M07，新增 [M20](#p-m20)、[M22](#p-m22) | 对象状态、同事务发布、读取复核、迁移回退与并发证据。按 merge-base 单列存储增量 | 待验收（R02 复验） | [原五笔](../P1-02.md#iteration)及 [R02](../P1-02.md#r02) |
| 3 · P1-00 | 审查 P1-02 本轮交付 | 确认后另行报批合入 `develop`，核对 CI 或授权及[联合回归](acceptance.md#iteration-check) | 待独立复核 | — |
| 4 · P1-00 / P1-03 | 核实两项合入、复验及旧分支工作已保留 | 从最新 `develop` 重建 `feature/phase1-mysql-analyze`，记录旧尖端、新起点和空差异 | 待 1.2 合入及联合复验 | — |
| 5 · P1-03 第一验收点 | 新分支 [M08](#p-m08) 注册及开关、[M21](#p-m21) | 联调身份、存储、真实 DDL 与恢复。[首轮 T2](acceptance.md#sep-tests) 后交 P1-00 复核，负责人确认才可继续 | 待分支重建及准入复核 | — |
| 6 · P1-03 第二验收点 | 第一验收点确认后 → M08 参数、M09–M11 | 真实 MySQL 采集、原事务提交后发布、异常与资源证据、第二轮 T2 和完整映射 | 未开始 | — |

**交接契约**　身份授权的输出先定位对象，控制表签发有效对象版本，M03 再纯编码完整 K。P1-01 用受控版本验证编码，P1-02 从控制表取得有效版本，P1-03 在真实请求中组装。前两项改造独立取证。1.3 的两次联调验收均在重建分支完成。

<a id="handoff"></a>

## 2　步骤交接

按[实施顺序](implementation.md#steps)核对实际分支、基线和交付提交。每步分别记录测试结论、负责人确认和合入情况。

步骤按未启动 → 已批准启动 → 研发中 → 集成测试 → 待验收 → 待负责人确认 → 待合入 → 已集成更新。失败返回责任模块，受阻时登记恢复条件。终验独立记录结论，后续发布另行审批。

| 步骤与聊天 | 状态 | 实际分支及起点 | 交付提交 | 验收及 CI 证据 | 负责人确认 | 合入提交 | 遗留项与下一步 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 文档基线 · P1-00 | 已集成 | `feature/phase1-docs-baseline` · `d9cc3d25d317` | 原始 `ba9150705165`，恢复 `de89d841e17c` | [本地核验](acceptance.md#results)，远端 CI 获单次例外 | P1-00-01、恢复原历史及本地合入已批准 | `b7e30ef33426` | I04 已关闭，已清理合并后的临时分支 |
| 1.1 · P1-01 | 已集成 | `feature/phase1-statistics-scope` · `9ed3a8c66a7c` | [5 次代码、2 次文档提交](implementation.md#p1-01-handoff)，截至 `97573d417558` | [P1-00 技术验收通过](acceptance.md#p1-01-review)。[本地 T2](acceptance.md#p1-01-tests) 504 通过、5 既有跳过，CI 按授权跳过 | [已确认正式交付](decisions.md#p1-01-delivery)，已批准本地合入并保留功能分支 | `d0d3d47affdd` | T03 验证真实回读，M08 补测装配，I03 留存关闭时零访问证据 |
| 1.2 · P1-02 | 已集成 | `feature/phase1-statistics-store` · 重放基线 `0b8d849b7df4` | [5 次代码、4 次文档提交](../handover/phase1/P1-02.md#commits)，截至 `58a455619da3` | [T2](acceptance.md#p1-02-merge) 521 通过、5 既有跳过。T03 17 项通过，未执行远端 CI | [已批准交付及本地合入](decisions.md#p1-02-delivery)，保留功能分支 | [合入提交](acceptance.md#p1-02-merge) `368a4a0c39ac` | [P1-02-R01](acceptance.md#p1-02-r01) 已关闭，真实装配后补验 I03 |
| 1.1 迭代 · P1-01 | 已集成 | `feature/phase1-statistics-scope` · `7263aabe2246` | [实测 `4fa80d9a0791`，交付 `45b2255bfcb8`](../handover/phase1/P1-01-iteration.md) | [独立复核通过](acceptance.md#scope-integration)，本地 CI 例外 | [交付与合入已确认](decisions.md#scope-delivery) | `d99a5a87a796` | I07 的 JWK 问题保留，未推送本次合入 |
| 1.2 迭代 · P1-02 | 待验收（R02 复验） | `feature/phase1-statistics-store` · merge-base `d99a5a87a796`，起点 `8ac6047003ad` | [原五笔](../P1-02.md#iteration)，[整改](../P1-02.md#r02) `a533cc8e3562` | [原实测](acceptance.md#store-iteration)与 [R02 复测](acceptance.md#p1-02-r02) | [启动批准](decisions.md#scope-delivery)，R02 按方案 A 整改，未确认交付 | 未合入 | [独立送审](../handover/phase1/P1-02-iteration.md)，保留 I07，I08 待真实 DDL 联调 |
| 1.3 · P1-03 | 原启动已批，待重建 | [旧分支记录](#p1-03-base) · 新起点待核 | — | [旧范围复核](acceptance.md#p1-03-entry)，[两轮 T2 待验](acceptance.md#sep-tests) | D11、[D25 更新](decisions.md#scope-delivery) | — | [联合复验与准入核验](#delta) |
| 1.4 · P1-04 | 未启动 | — | — | — | — | — | 先复核 D17 证据，按 D26 做项目选源。核对 1.3 合入及 [D12](decisions.md#d12-planning)，按[验收手册 3.5](acceptance.md#planning-reads)实测，参数待定 |
| 1.5 · P1-05 | 未启动 | — | — | — | — | — | 核对 1.4 合入及真实缺项 |
| 终验 · P1-06 | 未启动 | — | — | — | — | — | 五步集成后核对 [A01–A20](acceptance.md#final) |

<a id="p1-03-base"></a>

**P1-03 分支起点与本轮快照**　1.2 原合入点为 `368a4a0c39ac`，编号规范 `96aff6958b3d` 和 D11 `a451137247fc` 随 `0c5476a17b95` 合入。旧 P1-03 从该点只新增 `757d06a7137f`，涉及七份设计及管理文档，已随 `5eae56d3eba8` 合入本地 `develop`，两者文件树一致。

2026-12-29 调整分支计划前，工作区干净。下表记录本地引用，未联网刷新。所有旧尖端均为当时 `develop` 的祖先。本轮计划还需随文档交接保留，重建前重新核对，不能据此快照删除或覆盖分支。

| 本地分支 | 当时尖端 | 相对 `develop` 独有 / 落后提交数 |
| --- | --- | --- |
| `feature/phase1-statistics-scope` | `97573d417558` | 0 / 21 |
| `feature/phase1-statistics-store` | `58a455619da3` | 0 / 6 |
| `feature/phase1-mysql-analyze` | `757d06a7137f` | 0 / 1 |

**新 P1-03 起点**　待 1.2 合入并完成联合复验后据实登记。复用 Q5 的分支名，SQL 入口沿用 D13。

**历史复核**　原文档分支在三分支对齐时转为备份。删除备份前已导出 Git bundle。恢复时按负责人批准保留原提交历史。`git merge-base --is-ancestor ba9150705165 b7e30ef33426` 成功，`git diff --stat d9cc3d25d317 b7e30ef33426` 仅含 10 个文件、1,717 行新增。阶段 0 的三份本地文件与 `docs/phase1-dev.md` 均与 `ed8af308a9d6` 一致。

<a id="issues"></a>

## 3　遗留事项

| 编号 | 影响 | 当前依据 | 解除条件 |
| --- | --- | --- | --- |
| I01 | 开发起点 | 此前查询远端失败，现已复核授权的 `origin`。本地两项提交与远端 297 项提交已在 `d9cc3d25d317` 合并并推送。当时定向查询仅返回 `master`，未见远端 `develop`、文档分支或 1.1 分支 | 1.1 合入时按授权跳过 CI。P1-02 启动核对 `origin/develop` 与本地 `develop` 均为 `10a6b77c239b`。P1-03 准入复核时 `origin/develop` 仍为该提交，本地 `368a4a0c39ac` 领先 12 个提交。以上为原准入记录。新起点见[本轮快照](#p1-03-base)，实际同步时只核对授权的 `origin`，推送另审 |
| I02 | 实现选择 | 2026-12-13 项目负责人已确认 [D1–D6](decisions.md#decisions) | 已关闭，见[决策历史](decisions.md#history)。[其余待定事项](decisions.md#open)单独跟踪 |
| I03 | 实验复现 | 阶段 0 实验服务已关停。归档 `commands.md` 的 Trino 与 MySQL 均使用 `phase0`，不能证明 W、R、X 权限 | [1.1 临时环境](acceptance.md#p1-01-tests)已验证 W、R、X 及拒用反例。后续完整实验须按[环境准备](acceptance.md#environment)重新登记实际权限、冻结代次和有效期。1.2 已验证[独立 PostgreSQL](acceptance.md#p1-02-results)及空集零连接。1.3 在真实 MySQL 装配下独立核实代理身份，按 [T05、T06](acceptance.md#d11-tests) 取得关闭托管能力时统计库零连接、零语句的库端记录 |
| I04 | 文档交接 | 合入点已核验全部 10 个文件和 669 处阶段 1 本地链接。同步上游后三处行号漂移，本轮按符号复核 [C02](design-v1.md#c02)、[C03](design-v1.md#c03)、[R06](design-v1.md#r06) | 已关闭。总体设计与需求中的 18 处跨仓库引用仍需同级 Presto 源码 |
| I05 | 容器测试 | 最初未找到 Docker socket。负责人启动服务后，经授权核验 Docker 29.10.1，并运行 MySQL 8.0.41 原生统计测试 | 已关闭，见 [T0-04](acceptance.md#prep-t0)。此容器未重建阶段 0 的 `item` 数据 |
| I06 | 存储操作超时 | M07 首轮仅靠 JDBC 网络超时，持锁时读写超过 1 秒和 5 秒。P1-02 增加服务端语句时限及清理余量 | [D12 复测及 T2](acceptance.md#p1-02-results)在本机通过。本地问题已关闭，[查询保护原则](decisions.md#d12-planning)已确认，参数留待 1.4 实测 |
| I07 | P1-01 身份与来源迭代 | [独立自验](acceptance.md#p1-01-iteration)已覆盖真实连接、两段代理、撤权及 TASK 换源拒绝。完整安全类有 3 个基线同现错误 | [P1-00 已复核](acceptance.md#scope-integration)，三项 JWK 错误不阻断本轮，根因待查，联合回归时复测。P1-03 补真实表过程的 T15、T16、T24、T27、T30 和关闭零访问证据 |
| I08 | P1-02 失效和发布竞态 | [原实现复现及存储复测](acceptance.md#store-iteration)。旧行清理后迟到批次被拒，双向锁竞争和隔离恢复已验证 | P1-00 结合 [R02](acceptance.md#p1-02-r02) 复验 M20、M22 和最终登记丢回执。M21 接入后还要按 [T20](acceptance.md#ddl-races) 验真实 DDL、采集和后续查询快照 |
| I09 | P1-03 入口与事务 | 旧 D2 入口已替代。表过程的授权、两列输出、发号和 D11 回调需重新衔接 | P1-03 分两个验收点交付，按 T04–T06、T11–T14、T22–T26、T28–T30 验证 |
| I10 | SEP 产品证据 | [SB-U01–U30](decisions.md#sep-unknown) 尚缺严格证据，未配置 SEP 实验环境 | P1-00 在 1.4 前复查选源、1.5 前复查部分列刷新。D26 项目实验已批准，不阻塞独立采集研发 |
| P1-02-R01 | M06、M07 验收阻断 | P1-00 首次验收暂不通过。代次正确但 UUID 非法的记录会进入读取结果并被复核误判为同代冲突。P1-02 在 `b937dce61be0` 修复 | [修复前复现、修复后 T03、T2 和定向 verify](acceptance.md#p1-02-r01)已完成。负责人确认 P1-00 已批准交付，[已关闭](acceptance.md#p1-02-merge)，重放后修复提交 `3d5385a8249b` |
| P1-02-R02 | 高 · M05–M07、M20、M22 交付阻断 | P1-00 退回 `9be0705ab1e6`。空白控制字段导致未检查异常逸出。P1-02 在 `a533cc8e3562` 隔离无效对象并补验登记丢回执 | [本地复测](acceptance.md#p1-02-r02)中原 605 项逐方法一致，新增 12 项通过。待 P1-00 独立复验，未关闭，未新增 CI 例外 |

新增问题时记录发现轮次、受影响的模块和步骤、处理人、下一步及复验依据。关闭时保留原条目与结论。
