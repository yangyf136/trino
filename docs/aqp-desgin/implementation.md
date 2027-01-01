# 实施计划｜任务、依赖与交接

[阶段 1 目录](README.md)　·　按交付顺序维护工作包，批准状态查[进度](progress.md)，通过条件查[验收门槛](acceptance.md#joint-gates)。

<a id="steps"></a>
## 责任范围

| 步骤 | 聊天 | 功能分支 | 模块 |
| --- | --- | --- | --- |
| 1.1 | P1-01 统计对象与权限隔离 | `feature/phase1-statistics-scope`（复用） | M01–M03 迭代、M19 |
| 1.2 | P1-02 PostgreSQL 统计存储 | `feature/phase1-statistics-store`（复用） | M04–M07 迭代、M20、M22 |
| 1.3 | P1-03 MySQL 表过程采集 | `feature/phase1-mysql-analyze` | M08–M11、M21 及上游联调 |
| 1.4 | P1-04 规划器统计接入 | `feature/phase1-planner-statistics` | M12–M15 |
| 1.5 | P1-05 单列 NDV 与业务验证 | `feature/phase1-column-ndv` | M16–M18 |

P1-00 负责设计变更、跨模块依赖、独立复核和准入报告。

<a id="joint-order"></a>
## 先后顺序与停点

```mermaid
flowchart TD
    A["P1-00 核对文档基线及授权"] --> B["1.1 可信范围"]
    B --> C["权限和 K V2"]
    B --> D["DDL 真实目标"]
    C --> E["P1-01 独立复核、确认、合入"]
    D --> E
    E --> F["1.2 快照和完整性"]
    F --> G["登记与复核"]
    F --> H["预期原组"]
    H --> I["判定与一致读"]
    I --> J["收尾与恢复"]
    G --> K["M22 并发"]
    H --> K
    K --> L["权限、故障及回归"]
    J --> L
    L --> M["P1-02 独立复核、确认、合入"]
    M --> N["联合回归与 P1-03 新起点复核"]
    N --> O["首轮 M08 装配、M21、B+ 与 S1"]
    O --> P["P1-00 复核及负责人确认"]
    P --> Q["第二轮 M08 参数、M09–M11"]
    Q --> R["P1-03 独立复核、确认、合入"]
    R --> S["P1-04 查询读取"] --> T["P1-05 单列 NDV"] --> U["P1-06 独立验收"]
```

<a id="git"></a>
**分支交接**　每轮先保护原工作区和未交付变更，核对分支、基线、merge-base 与授权范围。D43 复用原有分支名，须从包含前序正式交付的 develop 核定新起点。合入前复核实测提交至候选提交的全部差异，代码变化重新测。合入后查父提交和文件树。历史改写、集成、远端与发布分别执行[仓库审批规范](../code-manage.md)，历史 CI 例外仅适用原轮次。图中箭头表示前置条件，跨步骤须取得负责人确认。

<a id="numbering"></a>
## 编号规范与登记位置

| 标识 | 唯一含义 | 正式登记位置 |
| --- | --- | --- |
| P1-00 至 P1-06、1.1 至 1.5 | 责任角色、交付步骤。聊天重建沿用角色号，交接另记日期和基线 | [责任范围](#steps) |
| Q1–Q7、D1–D43 | 工程决策、技术决策。C3-S 和 B+ 作为方案名称，引用决定用 D27–D38 | [决策簿](decisions.md) |
| M01–M22 | 功能模块 | [技术设计](design-v1.md)，依赖见[模块索引](#modules) |
| N01–N26、C01–C28、R01–R10 | 新增、修改、复用。已取消的 N07 保留原号 | [源码附录](code-map.md) |
| `P1-步骤号-组字母序号` | 步骤号和序号各两位，组为单个大写字母。例 [P1-01-A01](#p1-01-a01) | 本页各步工作包表 |
| `P1-步骤号-R序号` | R 组专供整改。例 [P1-02-R01](evidence.md#p1-02-r01)、[P1-02-R02](evidence.md#store-delivery)，始终使用全称 | [实测台账](evidence.md) |
| T0–T3、T01–T30、T20-1 至 T20-8 | 测试层次、场景组和组内竞态，执行轮次按原日志名登记 | [验收手册](acceptance.md#test-levels) |
| LC01–LC12、F01–F18、INV01–INV08 | 生命周期案例、反馈故障和不变量。INV08 分为 INV08-A、INV08-B | [生命周期](acceptance.md#scope-cases)、[反馈](acceptance.md#feedback-cases)、[不变量](acceptance.md#invariants) |
| I01–I10、JR01–JR14、A01–A20 | 遗留问题、联合风险、阶段终验 | [进度](progress.md#issues)、[风险](acceptance.md#risks)、[终验](acceptance.md#final) |
| S1、SRC01–SRC08、HYP01–HYP03 | 恢复流程、研究来源和待证假说。H1、H2 沿用阶段 0 留出集原名 | [恢复](operations.md#recovery)、[研究](research.md#sources) |
| SEP-01 至 SEP-08、SB-U01 至 SB-U30、E01–E12 | 官方依据、产品未知项、对照实验 | [研究档案](research.md#sep-evidence) |

工作包以整串编号为键。表中箭头和前置列均按完整编号解读。组字母只分类，顺序取决于前置条件与授权。第一验收点 J 为注册和装配，K 为初始化及观察，A 为执行资格与保护交接，D 为反馈，B 为真实表和 schema 变更，C 为目录及恢复，E 为联验。L 专用于第二验收点。跨步骤必须满足[独立门槛](acceptance.md#joint-gates)，不凭编号或单一技术依赖放行。

历史证据的提交号、命令、日志路径、运行号和原始文稿保持原样。正式引用使用新编号。新增前同时检查同名、前置依赖、反向链接和引用语义。停用编号不得复用。

<a id="modules"></a>
## 模块索引

D、Q 序号不补零，M、N、C、R、I、A 和测试组使用两位序号。跨文档引用保留前导零、连字符和所属步骤。

0.1 代表阶段 0 基线。M 为设计单元，N 为新增对象，C 为修改点，R 为复用点，T 为测试组。工作包编号表达本轮施工次序。

| 步骤 | 模块 | 直接依赖 | 代码映射 | 定向测试 |
| --- | --- | --- | --- | --- |
| 1.1 | <a id="p-m01"></a>[M01 统计对象与范围](design-v1.md#m01) | [0.1](evidence.md#baseline) | [N01](code-map.md#n01) [N02](code-map.md#n02) [N15](code-map.md#n15) [C01](code-map.md#c01) [C02](code-map.md#c02) [C23](code-map.md#c23) [R01](code-map.md#r01) [N24](code-map.md#n24) | [T01](acceptance.md#t01) [T27](acceptance.md#t27) |
| 1.1 | <a id="p-m02"></a>[M02 管理员权限映射](design-v1.md#m02) | [0.1](evidence.md#baseline) | [N03](code-map.md#n03) [N04](code-map.md#n04) [N16](code-map.md#n16) [N23](code-map.md#n23) [C25](code-map.md#c25) | [T02](acceptance.md#t02) [T15](acceptance.md#t15) [T16](acceptance.md#t16) |
| 1.1 | <a id="p-m03"></a>[M03 复用资格与缓存键](design-v1.md#m03) | [M01](#p-m01)、[M02](#p-m02) | [N03](code-map.md#n03) [N15](code-map.md#n15) [C23](code-map.md#c23) [R02](code-map.md#r02) | [T02](acceptance.md#t02) [T15](acceptance.md#t15) [T27](acceptance.md#t27) |
| 1.1 | <a id="p-m19"></a>[M19 可信源端身份](design-v1.md#m19) | [M01](#p-m01)、[M02](#p-m02)、[M03](#p-m03) | [N02](code-map.md#n02) [N03](code-map.md#n03) [N08](code-map.md#n08) [N14](code-map.md#n14) [N15](code-map.md#n15) [N16](code-map.md#n16) [N23](code-map.md#n23) [C05](code-map.md#c05) [C21](code-map.md#c21) [C22](code-map.md#c22) [C23](code-map.md#c23) [C25](code-map.md#c25) [C26](code-map.md#c26) | [T01](acceptance.md#t01) [T02](acceptance.md#t02) [T13](acceptance.md#t13) [T15](acceptance.md#t15) [T16](acceptance.md#t16) [T23](acceptance.md#t23) [T24](acceptance.md#t24) [T27](acceptance.md#t27) [T30](acceptance.md#t30) |
| 1.2 | <a id="p-m04"></a>[M04 最小存储模型](design-v1.md#m04) | [M03](#p-m03) | [N05](code-map.md#n05) [N06](code-map.md#n06) [N18](code-map.md#n18) [C03](code-map.md#c03) | [T03](acceptance.md#t03) |
| 1.2 | <a id="p-m05"></a>[M05 原子发布与回滚](design-v1.md#m05) | [M04](#p-m04) | [N06](code-map.md#n06) [N19](code-map.md#n19) | [T03](acceptance.md#t03) [T20](acceptance.md#t20) |
| 1.2 | <a id="p-m06"></a>[M06 幂等与乱序保护](design-v1.md#m06) | [M05](#p-m05) | [N06](code-map.md#n06) [N19](code-map.md#n19) | [T03](acceptance.md#t03) [T20](acceptance.md#t20) [T26](acceptance.md#t26) |
| 1.2 | <a id="p-m07"></a>[M07 已发布版本读取](design-v1.md#m07) | [M04](#p-m04)、[M05](#p-m05) | [N06](code-map.md#n06) [N19](code-map.md#n19) | [T03](acceptance.md#t03) [T20](acceptance.md#t20) [T26](acceptance.md#t26) |
| 1.2 | <a id="p-m20"></a>[M20 对象生命周期](design-v1.md#m20) | [M03](#p-m03)、[M04](#p-m04)、[M19](#p-m19) | [N03](code-map.md#n03) [N05](code-map.md#n05) [N17](code-map.md#n17) [N18](code-map.md#n18) [N19](code-map.md#n19) [N25](code-map.md#n25) [C27](code-map.md#c27) | [T03](acceptance.md#t03) [T17](acceptance.md#t17) [T18](acceptance.md#t18) [T19](acceptance.md#t19) [T20](acceptance.md#t20) [T21](acceptance.md#t21) [T27](acceptance.md#t27) [T28](acceptance.md#t28) [T29](acceptance.md#t29) |
| 1.2 | <a id="p-m22"></a>[M22 对象并发保护](design-v1.md#m22) | [M05](#p-m05)、[M06](#p-m06)、[M07](#p-m07)、[M20](#p-m20) | [N03](code-map.md#n03) [N06](code-map.md#n06) [N17](code-map.md#n17) [N19](code-map.md#n19) | [T03](acceptance.md#t03) [T17](acceptance.md#t17) [T20](acceptance.md#t20) [T21](acceptance.md#t21) [T26](acceptance.md#t26) [T28](acceptance.md#t28) |
| 1.3 | <a id="p-m08"></a>[M08 表过程与开关](design-v1.md#m08) | [M01](#p-m01)、[M19](#p-m19) | [N02](code-map.md#n02) [N04](code-map.md#n04) [N07](code-map.md#n07)（停用） [N08](code-map.md#n08) [N12](code-map.md#n12) [N13](code-map.md#n13) [N14](code-map.md#n14) [C04](code-map.md#c04) [C05](code-map.md#c05) [C09](code-map.md#c09) [C12](code-map.md#c12) [C13](code-map.md#c13) [C14](code-map.md#c14) [R03](code-map.md#r03) | [T04](acceptance.md#t04) [T11](acceptance.md#t11) [T12](acceptance.md#t12) [T13](acceptance.md#t13) [T14](acceptance.md#t14) [T22](acceptance.md#t22) [T29](acceptance.md#t29) |
| 1.3 | <a id="p-m21"></a>[M21 集群内 DDL](design-v1.md#m21) | [M01](#p-m01)、[M08](#p-m08)、[M20](#p-m20)、[M19](#p-m19)、[M22](#p-m22) | [N17](code-map.md#n17) [N19](code-map.md#n19) [N20](code-map.md#n20) [C09](code-map.md#c09) [C20](code-map.md#c20) [N26](code-map.md#n26) [C26](code-map.md#c26) [C28](code-map.md#c28) | [T11](acceptance.md#t11) [T17](acceptance.md#t17) [T18](acceptance.md#t18) [T19](acceptance.md#t19) [T20](acceptance.md#t20) [T21](acceptance.md#t21) [T27](acceptance.md#t27) [T28](acceptance.md#t28) [T29](acceptance.md#t29) |
| 1.3 | <a id="p-m09"></a>[M09 维护准入](design-v1.md#m09) | [M03](#p-m03)、[M08](#p-m08)、[M19](#p-m19)、[M20](#p-m20)、[M21](#p-m21) | [N02](code-map.md#n02) [N03](code-map.md#n03) [N15](code-map.md#n15) [C03](code-map.md#c03) [C06](code-map.md#c06) [C13](code-map.md#c13) [C14](code-map.md#c14) [R04](code-map.md#r04) | [T05](acceptance.md#t05) [T13](acceptance.md#t13) [T15](acceptance.md#t15) [T16](acceptance.md#t16) [T22](acceptance.md#t22) |
| 1.3 | <a id="p-m10"></a>[M10 行数聚合计划](design-v1.md#m10) | [M01](#p-m01)、[M08](#p-m08)、[M09](#p-m09)、[M19](#p-m19) | [N13](code-map.md#n13) [N21](code-map.md#n21) [C06](code-map.md#c06) [C14](code-map.md#c14) [C15](code-map.md#c15) [C16](code-map.md#c16) [C17](code-map.md#c17) [C18](code-map.md#c18) [C21](code-map.md#c21) [C24](code-map.md#c24) [R05](code-map.md#r05) [R06](code-map.md#r06) | [T04](acceptance.md#t04) [T05](acceptance.md#t05) [T13](acceptance.md#t13) [T14](acceptance.md#t14) [T22](acceptance.md#t22) [T23](acceptance.md#t23) [T30](acceptance.md#t30) |
| 1.3 | <a id="p-m11"></a>[M11 采集生命周期与发布](design-v1.md#m11) | [M06](#p-m06)、[M09](#p-m09)、[M10](#p-m10)、[M22](#p-m22)、[M21](#p-m21) | [N04](code-map.md#n04) [N09](code-map.md#n09) [N10](code-map.md#n10) [N22](code-map.md#n22) [C06](code-map.md#c06) [C07](code-map.md#c07) [C08](code-map.md#c08) [C09](code-map.md#c09) [C18](code-map.md#c18) [C19](code-map.md#c19) [R06](code-map.md#r06) [R09](code-map.md#r09) | [T05](acceptance.md#t05) [T06](acceptance.md#t06) [T11](acceptance.md#t11) [T13](acceptance.md#t13) [T20](acceptance.md#t20) [T22](acceptance.md#t22) [T24](acceptance.md#t24) [T25](acceptance.md#t25) [T26](acceptance.md#t26) [T28](acceptance.md#t28) |
| 1.4 | <a id="p-m12"></a>[M12 查询内预取与固定](design-v1.md#m12) | [M03](#p-m03)、[M07](#p-m07)、[M19](#p-m19)、[M22](#p-m22)、[M20](#p-m20)、[M21](#p-m21) | [N04](code-map.md#n04) [N09](code-map.md#n09) [C06](code-map.md#c06) [C07](code-map.md#c07) [C09](code-map.md#c09) [C10](code-map.md#c10) | [T07](acceptance.md#t07) [T10](acceptance.md#t10) [T11](acceptance.md#t11) [T15](acceptance.md#t15) [T20](acceptance.md#t20) [T29](acceptance.md#t29) |
| 1.4 | <a id="p-m13"></a>[M13 关系适用性](design-v1.md#m13) | [M01](#p-m01)、[M19](#p-m19)、[M21](#p-m21) | [N02](code-map.md#n02) [C11](code-map.md#c11) [R07](code-map.md#r07) | [T01](acceptance.md#t01) [T08](acceptance.md#t08) |
| 1.4 | <a id="p-m14"></a>[M14 方案 1 行数选源](design-v1.md#m14) | [M12](#p-m12)、[M13](#p-m13) | [N11](code-map.md#n11) [C06](code-map.md#c06) [R08](code-map.md#r08) | [T09](acceptance.md#t09) |
| 1.4 | <a id="p-m15"></a>[M15 展示与规划取证](design-v1.md#m15) | [M14](#p-m14) | [N09](code-map.md#n09) [C07](code-map.md#c07) [C11](code-map.md#c11) [R09](code-map.md#r09) | [T08](acceptance.md#t08) [T10](acceptance.md#t10) |
| 1.5 | <a id="p-m16"></a>[M16 单列 NDV 采集发布](design-v1.md#m16) | [M10](#p-m10)、[M11](#p-m11) | [N02](code-map.md#n02) [N05](code-map.md#n05) [N06](code-map.md#n06) [N10](code-map.md#n10) [N12](code-map.md#n12) [N13](code-map.md#n13) [C15](code-map.md#c15) [R05](code-map.md#r05) | [T03](acceptance.md#t03) [T04](acceptance.md#t04) [T06](acceptance.md#t06) [T14](acceptance.md#t14) [T23](acceptance.md#t23) [T30](acceptance.md#t30) |
| 1.5 | <a id="p-m17"></a>[M17 NDV 补缺与相容性](design-v1.md#m17) | [M14](#p-m14)、[M16](#p-m16) | [N11](code-map.md#n11) [R08](code-map.md#r08) | [T09](acceptance.md#t09) |
| 1.5 | <a id="p-m18"></a>[M18 跨查询端到端验收](design-v1.md#m18) | [M11](#p-m11)、[M15](#p-m15)、[M17](#p-m17) | [C03](code-map.md#c03) [R09](code-map.md#r09) [R10](code-map.md#r10) | [T10](acceptance.md#t10) |

<a id="joint-scope"></a>
## 1.1　从统计权限中分离对象范围

P1-01-C04 为条件工作包。先在 P1-01-C01 判定是否需要扩展，适用时在 P1-01-C02 前完成，否则记录免改依据。输入为冻结的来源和写入口清单。交付给 1.2 的是带版本的覆盖描述和校验契约，交付给 1.3 的是执行资格约束。PG 代次由 1.2 签发。

| 工作包 | 前置条件 | 动作与交付 | 定向检查 |
| --- | --- | --- | --- |
| <a id="p1-01-a01"></a>**P1-01-A01** | M01 基线 | 从 `ManagedStatisticsTarget`、`ManagedStatisticsScope.SourceObject` 提取独立对象描述，保留远端三分量 | T01 同名异实例分离、缺省与空值分离 |
| <a id="p1-01-a02"></a>**P1-01-A02** | [P1-01-A01](#p1-01-a01) | 新增版本化来源、可写 Catalog、别名、原名、重定向名及父前缀的范围核实 | DBA 不可见入口仍受保护，缺项不出具完整结论 |
| <a id="p1-01-a03"></a>**P1-01-A03** | [P1-01-A02](#p1-01-a02) | 对照 `IdentifierMapping` 与真实物理目标处理大小写、空目标及依赖名称 | 同物理别名合并，兄弟表不误封。无法精确定位则扩围或拒绝 |
| <a id="p1-01-a04"></a>**P1-01-A04** | [P1-01-A02](#p1-01-a02) | 携带来源、路由和激活版本，定义失效条件 | T27 同名重建及 A→B→A 不能复用旧结果 |
| <a id="p1-01-b01"></a>**P1-01-B01** | [P1-01-A03](#p1-01-a03)、[P1-01-A04](#p1-01-a04) | 修改 `ManagedStatisticsScope.resolve` 调用边界。完整对象范围不从用户 Scope 拼接 | T02、T15，DBA 无维护权限也能定位，缺映射不能采集 |
| <a id="p1-01-b02"></a>**P1-01-B02** | [P1-01-B01](#p1-01-b01) | 首次与刷新提供时效、撤权、过滤、掩码和结构复核输入 | T15、T16，W/R/X、代理、额外凭据、过期及策略变化 |
| <a id="p1-01-b03"></a>**P1-01-B03** | [P1-01-B02](#p1-01-b02) | 回归 `keyFor`，版本由 M20 签发，K V2 编码不变 | 复跑四组 282 字节固定向量，列和访问范围不误合并 |
| <a id="p1-01-c01"></a>**P1-01-C01** | [P1-01-A03](#p1-01-a03)、[P1-01-A04](#p1-01-a04) | 新增 D40 不可变执行约束，明确可核实、扩围、拒绝及原因 | 旧令牌、映射改变与空目标反例，交 M21 使用 |
| <a id="p1-01-c04"></a>**P1-01-C04** | [P1-01-C01](#p1-01-c01)（评估后按需） | 现有扩展点不足时增加最小可选 `ConnectorMetadata` 条件及 tracing、类加载、路由等必要转发 | 在依赖该扩展的 P1-01-C02、P1-01-C03 联验前完成。记录使用或免改依据，验证未启用插件和包装器 |
| <a id="p1-01-c02"></a>**P1-01-C02** | [P1-01-C01](#p1-01-c01)、[P1-01-C04](#p1-01-c04)（如适用） | 复用 `MySqlManagedStatisticsIdentityVerifier` 的来源核验能力，核对 `MySqlClient` 和 `BaseJdbcClient.execute` 真实连接及最终目标 | T27、T30，真实 DBA 会话，换源和重连拒绝，不借用只读扫描连接 |
| <a id="p1-01-c03"></a>**P1-01-C03** | [P1-01-C02](#p1-01-c02) | 回归 `MySqlMetadata.getManagedStatisticsBinding`、缓存、投影、下推与实际扫描 | 双 Worker TASK 同源通过、换源拒绝，释放连接 |

<a id="joint-store"></a>
## 1.2　快照、登记、变更与终态证据

接受 1.1 的同版对象描述。输出完整快照、预期原组、原操作结果、复核与恢复接口。测试中用受控回调观察是否获准发送，真实 DDL 留给 1.3。

| 工作包 | 前置条件 | 动作与交付 | 定向检查 |
| --- | --- | --- | --- |
| <a id="p1-02-a01"></a>**P1-02-A01** | [P1-01-A03](#p1-01-a03)、[P1-01-A04](#p1-01-a04) 及 1.1 集成 | 扩充 `requireVersion/decodeVersion` 相关解码，严格核实别名元素、完整来源和控制状态 | 空白字段、坏 JSON 元素、重复冲突或错组均不能产生可用快照 |
| <a id="p1-02-a02"></a>**P1-02-A02** | [P1-02-A01](#p1-02-a01) | 新增 `loadProtectionSnapshot`，核对独立授权范围、全部活动与未决成员 | 扫描域不可信、跨关闭域或数据缺失整体拒绝 |
| <a id="p1-02-a03"></a>**P1-02-A03** | [P1-02-A02](#p1-02-a02) | 复用 `change` 的短事务控制锁，在获取屏障后的新语句使用完整视图 | 与未提交登记及失效交错，禁止拼接多次读视图 |
| <a id="p1-02-a04"></a>**P1-02-A04** | [P1-02-A03](#p1-02-a03) | 定义截断、超时、容量和完整性失败结果 | 慢连接、大范围和损坏行不发布部分结果 |
| <a id="p1-02-b01"></a>**P1-02-B01** | [P1-01-B03](#p1-01-b03)、[P1-02-A04](#p1-02-a04) | 受控 `register` 变体接收完整对象描述和独立授权依据 | 不借其他用户授权，旧冻结入口不能绕过控制器 |
| <a id="p1-02-b02"></a>**P1-02-B02** | [P1-02-B01](#p1-02-b01) | `resolve` 核实已有对象，复用物理唯一约束 | 两次首次登记、注销再登记、同集群在办阻止新登记 |
| <a id="p1-02-c01"></a>**P1-02-C01** | [P1-02-B02](#p1-02-b02) | 新增 `inspectRegistration`，独立读完整绑定 | 回滚、提交未知、迟到提交。当前匹配不证明历史请求成功 |
| <a id="p1-02-d01"></a>**P1-02-D01** | [P1-02-A04](#p1-02-a04) | 定义预期原组，包含原 ID、绑定、别名、数据代次和版本 | 空目标没有控制行，交 F 持有，不能伪造 |
| <a id="p1-02-d02"></a>**P1-02-D02** | [P1-02-D01](#p1-02-d01) | 增强 `beginChange/invalidate`，事务内比较原组再换代 | 少、多、零命中和旧版本整组阻止。回执丢失不得补发 |
| <a id="p1-02-e01"></a>**P1-02-E01** | [P1-02-C01](#p1-02-c01)、[P1-02-D02](#p1-02-d02) | `reserveBatch/publish/readPublished/confirmBatch` 并发回归 | 旧批不首写、不覆盖，清理后不复活。合法零、幂等、P1-02-R01、P1-02-R02 保留 |
| <a id="p1-02-f01"></a>**P1-02-F01** | [P1-02-A04](#p1-02-a04)、[P1-02-D02](#p1-02-d02) | 固定全组目标、显式注销和 `FinalizationResult` 四态 | 无去向不等于注销，错别名及混合状态不能误确认 |
| <a id="p1-02-f02"></a>**P1-02-F02** | [P1-02-F01](#p1-02-f01) | 原 ID 集与原操作号并集，权威库单语句一致读，独立判定 | 旧事务仍在提交时见 INVALIDATING 不证明回滚 |
| <a id="p1-02-g01"></a>**P1-02-G01** | [P1-02-F02](#p1-02-f02) | `finalizeAndInspect` 复用 `finish`，原写一次，传递同一截止时间 | 分辨执行、提交和关闭异常。无余量零读，有余量至多一次读，禁止重写 |
| <a id="p1-02-g02"></a>**P1-02-G02** | [P1-02-G01](#p1-02-g01) | 复核 `completeChange/quarantine/reconcile` 匹配和迟到拒绝 | 注销也核实原绑定。未知不自动抢写，恢复回执再丢不重放 |
| <a id="p1-02-h01"></a>**P1-02-H01** | [P1-02-E01](#p1-02-e01)、[P1-02-G02](#p1-02-g02) | `TestPostgresManagedStatisticsStore`、`TestManagedStatisticsRecovery` 及新增方法 | 真实 PG 最小权限、重启、并发、连接和锁归还。交出故障控制点及证据 |

<a id="iteration-check"></a>
## 联合准入

P1-00 在新集成树执行[联合门槛](acceptance.md#joint-gates)，保留逐方法差异。确认两个交付均为祖先，核对有效分支和备份，获批后再核定或重建 1.3 起点。记录新 SHA、merge-base、空差异和已有工作的去向。旧准入记录仅用于比较。

<a id="first"></a>
## 1.3 第一验收点　装配与真实 DDL

参阅[分单元产品对照](research.md#sep-alignment)和[变更入口反查](code-map.md#ddl-sites)。

先完成过程注册和装配，再接入生命周期控制器。结果传递和待办监测均通过后，才用 ADD COLUMN 贯通真实业务链。首轮拒绝正式采集，分别标记受控观察、测量和真实业务 SQL。

| 工作包 | 前置条件 | 首轮动作 | 主要断言 |
| --- | --- | --- | --- |
| <a id="p1-03-j01"></a>**P1-03-J01** | 联合准入、首轮授权 | 修改 `JdbcModule.setup` 和 `JdbcConnector.getTableProcedures`，独立装配 JDBC 表过程集合。 | T13。空集合、原有过程与其他 JDBC connector 兼容。 |
| <a id="p1-03-j02"></a>**P1-03-J02** | [P1-03-J01](#p1-03-j01) | MySQL 独立贡献 N12，按 catalog 配置提供过程元数据。 | T11–T13。关闭时不暴露，开启时仍拒绝正式执行。 |
| <a id="p1-03-j03"></a>**P1-03-J03** | [P1-03-J02](#p1-03-j02) | 新增 N08 元数据工厂，复用 `DefaultJdbcMetadataFactory.create` 的事务缓存与监听。 | 双实例隔离，缓存命中及清理。 |
| <a id="p1-03-j04"></a>**P1-03-J04** | [P1-03-J03](#p1-03-j03) | 装配 N04 和 Coordinator 控制入口。 | 双开关四组合，Worker 无 PG 凭据。 |
| <a id="p1-03-j05"></a>**P1-03-J05** | [P1-03-J04](#p1-03-j04) | 把 M19 来源校验器接入 MySQL 生产构造路径。 | 真实插件注入，未知来源及错误凭据拒绝。 |
| <a id="p1-03-j06"></a>**P1-03-J06** | [P1-03-J05](#p1-03-j05) | 从原表绑定到 Worker 实际连接逐段核实受保护句柄。 | 换源、重试及关闭对照。 |
| <a id="p1-03-k01"></a>**P1-03-K01** | [P1-03-J06](#p1-03-j06) | N20 `ManagedStatisticsLifecycleController.initialize` 载入完整快照，建立 P/F 与就绪状态。 | LC01–LC04。别名、父范围、空目标缺证不开放。 |
| <a id="p1-03-k02"></a>**P1-03-K02** | [P1-03-K01](#p1-03-k01) | 短锁内检查 P/F，撤销冲突观察并登记普通 DDL 在途资格。 | LC05–LC09。覆盖双端、未知与重复完成。 |
| <a id="p1-03-k03"></a>**P1-03-K03** | [P1-03-K02](#p1-03-k02) | 以夹具驱动 `beginObservation/confirmActivation/finishActivation`，联调上游登记与复核。 | 区分首次、刷新和登记未知，正式 SQL 不登记。 |
| <a id="p1-03-a01"></a>**P1-03-A01** | [P1-03-K03](#p1-03-k03) | N20 `beginDdl/finishDdl` 绑定原操作，复用 `beginChange` 和 `finalizeAndInspect`，独立组合业务、原生和统计结果。 | F01–F08。前置未确认零发送，重复通知不能再次执行。 |
| <a id="p1-03-a02"></a>**P1-03-A02** | [P1-03-A01](#p1-03-a01) | 控制器在短锁内原子交接 P/F，形成未决快照，保留原生异常。 | F15–F17。无先解除后补保护的窗口，迟到回调不得放行。 |
| <a id="p1-03-d01"></a>**P1-03-D01** | [P1-03-A02](#p1-03-a02) | 新增 N26 `DdlStatisticsOutcome`，调整核心 Metadata、MetadataManager、TracingMetadata、直接调用方和测试替身。Task 调 `WarningCollector.add` | F09–F13。复用 `DataDefinitionExecution` 和 `QueryStateMachine`，最终错误优先 |
| <a id="p1-03-d02"></a>**P1-03-D02** | [P1-03-A02](#p1-03-a02) | M21 授权待办视图、事件、指标与告警。复用查询终态监听，不持有会话 | 日志失联、缺样、无可读警告仍有保护与处置渠道 |
| <a id="p1-03-b01"></a>**P1-03-B01** | [P1-03-A02](#p1-03-a02)、[P1-03-D01](#p1-03-d01)、[P1-03-D02](#p1-03-d02) | `AddColumnTask.execute → MetadataManager.addColumn → MySqlClient.addColumn → BaseJdbcClient.execute`，接 C26 | 真实 ADD COLUMN、已知拒绝、无操作、换源、原生成功与统计未知 |
| <a id="p1-03-b02"></a>**P1-03-B02** | [P1-03-B01](#p1-03-b01) | DROP/RENAME TABLE、DROP/RENAME COLUMN、DROP SCHEMA 对应 Task、C20、C28、Connector 及系统安全回调 | T17–T21，改名空目标、级联、多别名和并发创建。旁路治理 |
| <a id="p1-03-c01"></a>**P1-03-C01** | [P1-03-B02](#p1-03-b02) | `DropCatalogTask.execute`、`MetadataManager.dropCatalog`、`CoordinatorDynamicCatalogManager.createCatalog/dropCatalog`。对照 FileCatalogStore | 激活版本防重用，存储与内存分记，删除失败及同名重建 |
| <a id="p1-03-c02"></a>**P1-03-C02** | [P1-03-C01](#p1-03-c01)、[P1-02-H01](#p1-02-h01) | N20 `recover/close` 结合 M20 受控恢复 | F14–F17、T27–T30，真实杀进程、双故障、换源和再启 |
| <a id="p1-03-e01"></a>**P1-03-E01** | [P1-03-B02](#p1-03-b02)、[P1-03-C02](#p1-03-c02)、[P1-03-D01](#p1-03-d01)、[P1-03-D02](#p1-03-d02) | 复用 `TestWarnings`、`TestJdbcWarnings`、`TestQueryStateMachine`，补生命周期及真实反馈测试 | LC01–LC10、F01–F17、T20 八种顺序及客户端联合回归 |

**P1-03-B01 先做加列**　先复现有注释的 ADD COLUMN 在 MySQL 下层才拒绝的情形。复用真实能力判断前移已知拒绝，核验权限、无操作和禁止项零控制写。成功路径验证反馈和告警后，再按[入口矩阵](design-v1.md#ddl)扩至 P1-03-B02。后发现连接或目标变化时零发送，原代次不可恢复。

交付首轮引擎差异、客户端与双库观察记录、未决处置和异常重启证据。停在 P1-00 独立复核与负责人确认处，获准后进入第二验收点。

<a id="second"></a>
## 1.3 第二验收点　真实行数采集

| 工作包 | 前置条件 | 第二轮动作 | 主要断言 |
| --- | --- | --- | --- |
| <a id="p1-03-l01"></a>**P1-03-L01** | [P1-03-E01](#p1-03-e01)、首轮确认及第二轮授权 | M08 参数 · `StatementAnalyzer.visitTableExecute`、`getTableHandleForExecute`、N13 | T04、T14，分析和拒绝零登记 |
| <a id="p1-03-l02"></a>**P1-03-L02** | [P1-03-L01](#p1-03-l01) | M09 · N09 协调 M03、M19、N20 和 M20，核验执行资格 | T05、T15、T16，首次登记、已有绑定和撤权 |
| <a id="p1-03-l03"></a>**P1-03-L03** | [P1-03-L02](#p1-03-l02) | M10 · `LogicalPlanner.createTableExecutePlan` 适配专用目标，复用统计聚合、受保护扫描和 N21 | T22–T24、T30，执行位置、Worker 与独立计数 |
| <a id="p1-03-l04"></a>**P1-03-L04** | [P1-03-L03](#p1-03-l03) | M11 · 统计回调、`QueryStateMachine.transitionToFinishing` 及原事务成功后发布，N22 原测量复核 | T06、T20、T24–T26、F18，取消、提交未知、迟到拒绝 |

独立交付真实采集、事务后发布和只读复核证据。复验首轮门槛，确认后再申请集成。

## 后续工作

| 责任 | 准入与工作顺序 | 必须交付及停止点 |
| --- | --- | --- |
| P1-04 | 1.3 正式交付集成后复核 SEP 证据和 D12 规划预算。M12/M13 重验身份及当前关系，M14 选源，M15 记录原因 | 证明 D5 与 T20-6、未决回退、合法零保留。新解析不能复用旧对象 |
| P1-05 | 1.4 验收后按 D19 验 M16–M18 同批行数和单列 NDV | 列变化整表失效，旧组不拼接。保留扫描消费及业务结果对照 |
| P1-06 | 依照[阶段终验表](acceptance.md#final)复验 | 向负责人交付独立结论和证据索引 |

<a id="handoff"></a>
## 统一交接单

接手人先查[当前状态](progress.md)，再由模块索引定位范围。每轮一张交接单，引用已登记的实测记录和代码映射。记录未运行项、受控替身、证据目录和校验清单。若有退回，保留原失败、整改提交与同条件复验三者的关联。

```text
步骤与模块    <日期、聊天编号、当前状态、步骤、M 编号、交付目标、前置成果>
工作区        <仓库、分支、基线、merge-base、HEAD、未提交变更>
实现与映射    <实际提交、文件、类或方法、附录编号、设计偏差>
测试与验收    <运行号、命令、退出码、执行/失败/跳过数、基线差异、关闭验证、集成与回归证据>
决策与风险    <已确认依据、待决项、阻塞及恢复条件>
文档与交付    <五份文档更新情况、验收结论、负责人确认、CI、合入提交>
下一步        <可继续的模块、首个验证动作、需审批的操作>
```
