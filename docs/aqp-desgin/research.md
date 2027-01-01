# 研究档案｜外部证据、备选路径与未知项

[阶段 1 目录](README.md)　·　保留产品依据、推断边界和待执行对照实验。项目采用的约束只在[决策簿](decisions.md)发布。

<a id="sep-evidence"></a>
## SEP 公开能力

初次专项审查对照 SEP 2026.6.x LTS，Trino [485-SNAPSHOT](../../pom.xml#L13) `0c5476a17b95`，1.3 重建后的源码基线为 `6236ac968ca4`。下列 `latest` 链接会随产品更新。2026-12-29 整理的专项复核记录覆盖 2026.6 系列不同补丁页面，按具体发布说明限定适用范围。当前没有 SEP 运行环境，没有产品实测结论。

| 编号与官方依据 | 已证实行为 | 适用边界 |
| --- | --- | --- |
| <a id="sep-01"></a>[SEP-01 Managed statistics](https://docs.starburst.io/latest/optimizer/managed-statistics.html) | Coordinator 与 catalog 分别启用，代理身份不能跨用户共享。手动采集行数、空值比例、去重数、适用值域及文本大小。后台保存并可刷新，Coordinator 缓存默认 10 分钟、最多 1,000 个对象，TTL 为 0 可直读 | 选取一张表执行采集不阻止其他表沿用原方式。未说明字段冲突优先级。阶段 1 以 D5 查询内固定快照验证首次查询 |
| <a id="sep-02"></a>[SEP-02 MySQL](https://docs.starburst.io/latest/connector/mysql.html) | `collect_statistics` 无参数采整表及全部列，`columns` 数组限定列 | 以 MySQL 专页参数名为准。`experimental_mode` 是本项目过渡约定 |
| <a id="sep-03"></a>[SEP-03 后台服务](https://docs.starburst.io/latest/admin/backend-service.html) | 后台服务可使用 MySQL、PostgreSQL 或 Oracle | D6 的独立 PostgreSQL、表结构与事务方案均为项目选择 |
| <a id="sep-04"></a>[SEP-04 能力矩阵](https://docs.starburst.io/latest/connector/starburst-connectors.html) | MySQL 的托管统计为 SEP 扩展能力 | 其他 JDBC connector 须另验 |
| <a id="sep-05"></a>[SEP-05 477-e LTS](https://docs.starburst.io/latest/release/release-477-e.html) | 九类集群内表、列、schema 和 catalog DDL 会自动更新或删除统计 | 见 [M21 逐项核对](design-v1.md#m21)。没有披露逐类迁移方式 |
| <a id="sep-06"></a>[SEP-06 480-e LTS](https://docs.starburst.io/latest/release/release-480-e.html) | 曾修复 JDBC 托管采集连接泄漏 | T24 单独验资源，不据此判定本项目存在同一缺陷 |
| <a id="sep-07"></a>[SEP-07 文件访问控制](https://docs.starburst.io/latest/security/file-system-access-control.html) | 该机制不提供表过程的独立权限限制 | 不能推断任何 SELECT 用户都能采集。D22 为项目授权 |
| <a id="sep-08"></a>[SEP-08 2026.6 LTS](https://docs.starburst.io/latest/release/release-2026.6.html) | 部分系统级访问控制下注册、注销表会更新托管统计等元数据 | 适用特定访问控制及注册操作，留给后续多源适配 |

原审查对照 [SEP-01](https://docs.starburst.io/latest/optimizer/managed-statistics.html) 的 2026.6.1 页面、[SEP-02](https://docs.starburst.io/latest/connector/mysql.html) 的 2026.6.4 页面以及 2026.6.6 文档中的 [477-e](https://docs.starburst.io/latest/release/release-477-e.html) 和 [480-e](https://docs.starburst.io/latest/release/release-480-e.html) 发布说明。链接更新时保留查阅版本和差异。

<a id="sources"></a>
### 历史资料与实验代号

| 编号 | 直接来源与核实内容 | 能缩小的假设范围 |
| --- | --- | --- |
| <a id="src01"></a>SRC01 | [厂商 423-e 回顾](https://www.starburst.io/blog/starburst-enterprise-423-e-lts-product-release/) 将功能起点追溯到 407-e。[410-e](https://docs.starburst.io/latest/release/release-410-e.html) 已默认使用内存统计缓存。[413-e](https://docs.starburst.io/latest/release/release-413-e.html) 将 MySQL 列入预览 | 缓存与 JDBC 支持早于公开的九类 DDL 联动。缓存过期与 DDL 失效应分开观察 |
| <a id="src02"></a>SRC02 | [435-e](https://docs.starburst.io/latest/release/release-435-e.html) 移除部分 catalog 内通信和统计 HTTP 客户端配置要求。[443-e](https://docs.starburst.io/latest/release/release-443-e.html) 记录正式可用及内部 TLS 支持 | 能支持“存在内部通信演进”的判断。不能推出当前 DDL 经 HTTP、经过哪一台节点或按何种顺序提交 |

| 研究来源 | 对应公开依据 |
| --- | --- |
| <a id="src03"></a>SRC03 | [SEP-05](#sep-05) |
| <a id="src04"></a>SRC04 | [SEP-06](#sep-06) |
| <a id="src05"></a>SRC05 | [SEP-08](#sep-08) |
| <a id="src06"></a>SRC06 | [SEP-01](#sep-01) |
| <a id="src07"></a>SRC07 | [SEP-02](#sep-02) |
| <a id="src08"></a>SRC08 | [SEP-03](#sep-03) |

<a id="sep-alignment"></a>
### 分单元对照

规划、实现与验收使用同一张对照表。每个功能记录产品版本和原始链接、适用条件、公开能力与可证实的实现路径、本版 Trino 类和方法、拟采用的路径、差异原因、风险和验证证据。先复用已证实且适用的路径。仅有对外行为证据时对齐该行为，内部机制列为未知。项目自主方案单列依据和回归范围。要求变化涉及业务语义、兼容边界、SPI 或明显成本时，先交负责人决定。

| 功能 | 优先对齐的公开路径 | 本项目的边界与核验 |
| --- | --- | --- |
| [P1-03-J01](implementation.md#p1-03-j01)–[P1-03-J02](implementation.md#p1-03-j02) | SEP-02，MySQL 通过表过程进入采集，省略列表示全部列 | 首轮只验注册和拒绝，禁止将无参请求降级为仅行数。D19 留第二验收点。T11–T13 |
| [P1-03-J03](implementation.md#p1-03-j03)–[P1-03-J06](implementation.md#p1-03-j06) | SEP-01，Coordinator 与 catalog 分层启用，代理用户不共享。SEP-06 提示单验连接释放 | D15 使用项目配置名，D16 阶段 1 拒绝代理。T01、T02、T11、T15、T16、T24、T27、T30 |
| [P1-03-K01](implementation.md#p1-03-k01)–[P1-03-K03](implementation.md#p1-03-k03)、[P1-03-A01](implementation.md#p1-03-a01)–[P1-03-A02](implementation.md#p1-03-a02)、[P1-03-D01](implementation.md#p1-03-d01)–[P1-03-D02](implementation.md#p1-03-d02) | SEP-05，集群内变更联动统计 | 失效先提交、旧批次保护和丢回执处置由 D20、D21 与存储接口约束。T03、T17–T21 |
| [P1-03-B01](implementation.md#p1-03-b01)–[P1-03-B02](implementation.md#p1-03-b02) | SEP-05，表、列及 schema 变更自动处理 | 按语法、引擎、MySQL 三层核对可达路径，保留原生不支持行为。T13、T17–T21、T24 |
| [P1-03-C01](implementation.md#p1-03-c01)–[P1-03-C02](implementation.md#p1-03-c02) | SEP-05，catalog 变更联动统计 | 静态来源切换、关闭后再启及重启恢复采用经核实的本地机制。T19–T21、T24、T27–T30 |

<a id="sep-unknown"></a>
## 缺乏严格证据的行为

| 编号 | 仍缺乏严格证据的事项 | 对照方法与复核节点 |
| --- | --- | --- |
| SB-U01–U06 | 逐字段优先级、整表切换、未指定列继承、空数组或仅行数入口、指标冲突回退、NDV 算法与精度 | 构造原生与托管冲突、两次不同列采集、空数组及已知基数样本。1.4 前复核来源，1.5 前复核刷新及算法 |
| SB-U07–U12 | INSERT 是否必需、仅 SELECT、不同权限系统、过滤与掩码、非代理共享、内部租户和权限键 | 交叉比较维护资格、两类授权系统、W/R/X 和代理。阶段 1 执行 D16、D22、D23 |
| SB-U13–U17 | Trino 聚合复用、专用源 SQL、执行位置、抽样、特殊表与视图范围 | 对照执行计划、源 SQL 和读量。M10、M16 只对本 fork 实测负责 |
| SB-U18–U24 | 物理表及索引、历史版本、并发选版、显式事务、提交顺序、取消及未知结果、重启恢复 | 独立会话交错刷新、断线及重启，内部结构需额外可靠资料。执行 D10、D11、D20、D24 |
| SB-U25–U30 | 各 DDL 的具体处理、迟到任务保护、外部变更检测、刷新后缓存时效、查询内固定规则、缓存键与淘汰实现 | 复测同名重建、外部变更、并发采集及不同 TTL 下的首查和重查。执行 D5、D14、D20、D21 |

取得新证据时按版本和范围追加来源、复现条件、观察值及反例。涉及对外行为、权限或验收标准的变更须由负责人确认。无 SEP 环境不阻塞有独立证据的采集与持久化研发。

## 对象管理的竞争假说

| 假说 | 最小工作机制 | 可以解释的证据 | 用什么现象削弱它 |
| --- | --- | --- | --- |
| <a id="hyp01"></a>HYP01　按逻辑对象维护附属元数据 | 在集群内拿到结构化变更，按 catalog、schema、表、列和适用的身份范围更新或删除匹配项，并使相应缓存失效。零行可正常结束 | SRC03 的操作恰好覆盖不同层级，SRC05 同时涉及多个附属资源，SRC06 允许按表渐进采用 | 在隔离了共享缓存和重定向之后，一个独立逻辑别名也持续即时失效，会削弱“只按单一名称精确匹配”的版本 |
| <a id="hyp02"></a>HYP02　对象登记与版本校验 | 首次采集或其他管理操作建立带版本的身份。DDL 推进版本，查询及发布检查版本，旧数据可稍后清理 | 容易解释重建保护和并发安全，但这两种行为本身尚未在 SEP 实测 | 可重复地观察到旧任务在新身份下发布有效值，会削弱“所有读写均强制校验版本”的版本 |
| <a id="hyp03"></a>HYP03　事件消费或访问时复核 | DDL 产生事件，再由后台处理。也可能读时比对当前表描述，必要时丢弃不匹配项 | 可解释跨多组件联动、短时不一致和延迟清理 | TTL 为 0、区分后台与缓存、阻断特定故障点后，若受管 DDL 系统性依赖事前完成统计写入，可削弱纯事后模型 |

## 方案演进与放弃原因

考虑同一个 MySQL 实例的三张表。订单表 `orders` 已受保护，商品表 `products` 已获维护授权但从未采集，临时表 `temporary.tmp_orders` 已确认与受管来源不相交。DBA 可以执行 DDL，但不具备统计维护资格。

| 路线 | 核心做法 | 推动下一次修改的反例或代价 | C3-S 保留的部分 |
| --- | --- | --- | --- |
| A 冻结登记 | 维护可信对象和别名清单，排空后切换 | 首次采集 products 还要手动登记。新增、更名、注销均需同步清单 | 完整性证明、明确无关的原生路径、受控恢复 |
| B 扩展 M20 判定 | 存储区分无关、已保护、无法确认 | 查到零行后，另一请求可能先登记，再执行此前放行的 DDL | 区分无关与未知，禁止把异常解释成零命中 |
| C 动态登记和范围占用 | 登记与 DDL 共用持久协调点，空目标也占用 | 统计库故障会牵连 products。若只看当前占用，解析期间已经结束的变更仍可能漏掉 | 保护空名称、双端和父范围，拒绝旧批发布 |
| C+ 解析期间验证 | 以依赖和变更历史检查旧解析，原子转为正式保护 | 需要历史保留与过期处理。登记后目录仍可换源 | 观察覆盖解析全过程，登记、发布、采用分别校验 |
| C2 管理责任转换 | 收回普通执行资格，排空后重新解析，再建立正式登记 | 多节点收回成本高，耗时解析会延迟业务 DDL | 区分可托管与已受管，处理已获准但尚未发送的 DDL |
| C3 稀疏管理 | 只跟踪例外与在途操作，以冲突 DDL 撤销观察 | 多入口需要真正隔离旧执行者。自动退出又引入反复登记及恢复语义 | 稀疏活动索引、观察期让 DDL 优先 |
| C3-S 单 Coordinator | 同一 JVM 在两个短临界区内办理 DDL 准入和观察转换。PG 持久管理正式对象 | 进程丢失会丢失普通 DDL 记录。需在重启时保守核实。正式受管 DDL 仍依赖 PG | 首版选定 |

**关键反例**　采集解析得到旧表，随后 DBA 删除并同名重建新表，DDL 在采集登记前结束。表名、列结构甚至源实例可完全相同。若只检查“当前无 DDL”，旧表仍可能获准登记。C3-S 在正式解析前安装观察，DDL 准入时撤销这次观察。即使 DDL 已结束，旧观察也无法重新生效。

| 方案 | 用户体验与收益 | 暴露的缺点 | 取舍 |
| --- | --- | --- | --- |
| A 专用失败 | 脚本立即停止，受控工具容易发现未完成事项 | 通用工具可能重试已生效的 DDL。异常进入原生失败路径还可能标记事务失败 | 首版不采用 |
| B 原生成功附警告 | 反映已完成的业务动作，沿用客户端接口 | 警告可被忽略、覆盖或丢弃。单靠提示无法找回在办操作 | 保留客户端语义，补足服务端约束 |
| C 发布平台分开记录业务和统计状态 | 可阻断后续依赖，单独重试核查 | 需要稳定请求标识、持久记录和平台接入，通用 SQL 工具未必具备 | 已有发布平台可增强，不新增平台依赖 |
| D 等到统计终态明确 | 理想情况下只返回一个完成态 | 长故障占用资源，客户端先超时，业务结果仍不明 | 改为一次有预算的复核 |
| E 静默成功 | 客户端简单 | 运维难以及时发现局部冻结，下一条语句失败难定位 | 不采用 |
| **B+** | 保留原生结果，有限核查、明确提示、限制后续操作、独立发现和恢复 | 保护可能扩大，无法保证每个客户端读到警告，也不保证跨重启还原每笔历史 | **本次选择** |

## 可借鉴的系统与论文

| 系统与一手依据 | 它解决的局部问题 | 能迁移的原则与不能照搬的条件 |
| --- | --- | --- |
| [PostgreSQL 18 pg_statistic](https://www.postgresql.org/docs/18/catalog-pg-statistic.html) 与 [pg_attribute](https://www.postgresql.org/docs/18/catalog-pg-attribute.html) | 统计记录关联关系 OID 与列编号，删除列有独立标志 | 让名字承担寻址，身份承担连续性。外部 JDBC 名称缺少本地系统目录的事务保证，不能把 OID 或表名当作跨集群永久身份 |
| [Hive 4.0.1 HiveAlterHandler](https://raw.githubusercontent.com/apache/hive/rel/release-4.0.1/standalone-metastore/metastore-server/src/main/java/org/apache/hadoop/hive/metastore/HiveAlterHandler.java) | 第 996–1036 行的 `deleteTableColumnStats` 对比新旧名称和列名、类型，清理旧归属，保留仍匹配的统计对象并调整描述 | 提供“删除或更新”可分解的直接源码例子。原表改名与删列再建的证据强度不同，按名加类型仍可能误认重建列 |
| [Iceberg 规范](https://iceberg.apache.org/spec/index.html) 与 [提交状态核查](https://iceberg.apache.org/javadoc/latest/org/apache/iceberg/BaseMetastoreTableOperations.html) | 表 UUID、字段 ID、与快照关联的统计文件提供分层身份。普通 `checkCommitStatus` 检查当前及历史位置，找不到仍可为未知 | 将“未见本次提交”与“确定未提交”分开。同名表和只保留当前值的控制表没有相同历史证明。普通 MySQL 表不能直接取得 Iceberg 快照保证 |
| [TiDB DDL 订阅框架](https://raw.githubusercontent.com/pingcap/tidb/master/pkg/ddl/notifier/subscribe.go) 和 [统计处理入口](https://raw.githubusercontent.com/pingcap/tidb/master/pkg/statistics/handle/ddl/ddl.go) | 源码注释约定处理器可被多次调用，处理 SQL 与消费标志在同一事务提交。统计处理器接收结构化变更事件 | 重复通知可通过本地事务去重，适合控制库内收尾。订阅事务覆盖不到独立 MySQL DDL。引用为滚动 master，仅作为机制样例 |
| [Impala 自动元数据同步](https://docs.cloudera.com/cdp-private-cloud-base/latest/impala-reference/topics/impala-auto-metadata-sync.html) 与 [Debezium MySQL](https://debezium.io/documentation/reference/stable/connectors/mysql.html) | 前者用 HMS 事件刷新，明确存在延迟和绕过。后者可输出 MySQL 结构变更，特定重启条件下事件结构信息可能不完整 | CDC 可发现外部变化及辅助取证。事件发生到消费之间有窗口，断点丢失后需重建可信基线 |
| [CockroachDB 模糊结果](https://docs.cockroachlabs.com/docs/v26.2/common-errors) 和 [混合事务中的结构变更](https://docs.cockroachlabs.com/docs/v26.1/online-schema-changes) | 区分提交结果未知的 `40003`，与特定事务部分已提交而结构变更失败的 `XXA00` | 借鉴不同事实使用不同结果。这里成功与失败的子操作不同，不应直接移植错误码或重试语义 |
| [Oracle Transaction Guard](https://docs.oracle.com/en/database/oracle/oracle-database/26/adfns/transaction-guard.html) | 对支持的事务保存逻辑事务 ID 和结果，并能阻止旧在途事务再提交 | 查询结果与禁止旧请求继续提交需要协调。独立统计库里生成的 UUID 没有让 MySQL 执行器遵守它的能力 |

| 文献 | 值得读的机制 | 在此处得到的具体约束 |
| --- | --- | --- |
| Rae 等，[Online, Asynchronous Schema Change in F1](https://www.vldb.org/pvldb/vol6/p1045-rae.pdf)，VLDB 2013 | 通过版本、租约和中间状态管理新旧 schema 并存 | catalog 从关闭切换到开启时，要等旧路径排空或失去执行能力。只改配置不能排除旧进程 |
| Nishtala 等，[Scaling Memcache at Facebook](https://www.usenix.org/system/files/conference/nsdi13/nsdi13-final170.pdf)，NSDI 2013，§3.2.1 | 给回填分配令牌，删除可撤销尚未完成的回填资格 | 删除缓存项后迟到读取仍可写回旧值。缓存写入和统计发布都必须比较当前代次 |
| Lee 等，[Implementing Linearizability at Large Scale and Low Latency](https://web.stanford.edu/~ouster/cgi-bin/papers/rifl.pdf)，SOSP 2015，§3 | RPC 身份、完成记录、重复请求定位、记录回收共同决定重试保证 | 完成记录必须与其所证明的变更原子持久化。PG 操作记录能证明控制事务，不能单独证明 MySQL 已执行或未执行 |
| Burrows，[The Chubby Lock Service for Loosely-Coupled Distributed Systems](https://research.google.com/archive/chubby-osdi06.pdf#page=5)，OSDI 2006 | 对过期持有者的防护需要资源端配合识别请求代次 | 控制锁到期不能撤销已交给 MySQL 的 SQL。不能凭心跳超时重新开放可能被旧请求写入的名称 |

补充工程证据来自 [Meta 的缓存一致性复盘](https://engineering.fb.com/2022/06/08/core-infra/cache-made-consistent/) 和 [AWS 事务发件箱模式](https://docs.aws.amazon.com/prescriptive-guidance/latest/cloud-design-patterns/transactional-outbox.html)。前者展示了缓存驱逐会丢失用于比较的新版本，后者要求业务状态与待发送消息在同一数据库事务内提交。因此发件箱可以持久记录“有一次变更必须核查”，不能在 MySQL 执行前就宣称“变更成功”。

<a id="experiments"></a>
## 取得 SEP 环境后的对照实验

实验需要有授权的独立 SEP 环境、一次性测试对象、受控故障注入及还原手段。下列方案未执行。固定 SEP 精确构建、连接器版本、目录管理模式、后台数据库类型、权限系统、会话身份、代理与重试设置、采样方式及路由。以 2026.6.x 为主，具备条件才加 477-e 前后的对照构建。跨版本存在多项改动，不能把差异全部归因于同一个补丁。

1. **建立可识别的测量。** 在隔离 schema 中准备 A、B 两张同结构表和别名 A2。给 A 与重建表安排显著不同的行数、空值比例、离散值数和范围。保留一列不变作为对照。选择实际支持的类型，避免近似 NDV 的误差区间相交。原生估计与托管值无法区分时，该指标记为不可判。
2. **确立三条基线。** 同源未启用托管的对照入口、启用但未采集的表、已执行 `collect_statistics` 的表。对比源端准确聚合、[SEP 表统计展示](https://docs.starburst.io/latest/optimizer/statistics.html) 和独立新查询的计划估算。使用只读对照入口，避免它变成未受控写入路径。
3. **拆开两层缓存。** SRC06 的 `managed-statistics.cache-ttl` 与 [MySQL 元数据缓存](https://docs.starburst.io/latest/connector/mysql.html) 的 `metadata.cache-ttl`、`metadata.statistics.cache-ttl`、`metadata.cache-missing` 分开记录。先两层都禁用并关缺失缓存，再仅启用一层，最后双开。控制 schema、表名缓存和客户端结果缓存。冷启动、预热后立即查、各有效 TTL 之后查、Coordinator 重启后查分别保留。
4. **避免混淆来源。** 对每个动作留存原 SQL、最终状态、警告、Query ID、客户端重试轨迹、授权范围内的 MySQL 语句审计和后台数据库操作计数。后台还有其他功能，先测空闲、普通查询和无关 DDL 的基线噪声。无法限定到统计操作的连接失败只能说明共同依赖故障。
5. **尽量使用事件顺序。** 以可控屏障、请求关联和事务证据判断先后。仅凭多机日志毫秒时间戳不能证明提交顺序。无法观测内部提交时明确写成“行为相容”，不猜表名或未公开接口。

| 编号 | 只改变的变量及操作 | 需要记录的结果 | 可区分的解释和盲点 |
| --- | --- | --- | --- |
| E01 | 同 catalog 下对照从未采集与已采集的表，执行同类 DDL | 后台统计相关请求、两表成功率及延迟分布 | 两者均有同类访问符合统一事件处理。只有后者访问也可能由内存索引造成 |
| E02 | 采集 A，再改名为 C，旧名重建，观察 C 与新 A | 新旧名各列特征值、是否有源端扫描 | C 保留旧特征且无扫描符合迁移或稳定键。不能仅凭此区分两者 |
| E03 | 删除、改名某一列，重加同名同类型列，保留另一列 | 逐字段观察行数、变更列、未变列、值域 | 区分整表失效和列级保留。未变列值相同也可能是原生回退 |
| E04 | 同源两个独立 catalog，A2 非重定向。通过 A2 改变 A 的物理表 | A、A2 的新查询及重启后表现 | 仅一端变化支持逻辑范围假说。双端变化还可能来自读时结构校验。需与 E05 合看 |
| E05 | 对比标准集群 DDL、受控源端外部修改、相同结构重建 | 立即、延迟、冷缓存和重启时的旧值可见性 | 仅标准路径联动支持集群事件假说。外部结构变化可见但同构替换不可见，符合结构校验的局限 |
| E06 | 控制两名身份，采集者与仅有 DDL 权限者交叉执行 | 各身份维护前后可见性，拒绝的请求是否产生副作用 | 区分操作者映射与对象级撤销。须先证明两者各自能观察的统计范围 |
| E07 | 首次采集和刷新分别在读取后、发布前与改名或删除交错 | 源端读取结束、DDL、旧发布和新查询结果 | 旧特征再次可用是强反例。未出现不能证明用了代次，也可能是取消或串行执行 |
| E08 | 在已授权且可独立隔离的统计依赖故障下对比普通表、受管表、原生查询 | **源端 DDL 实际发送次数**、错误码、警告、后台写入次序 | 零发送符合前置依赖，但也可能由共享权限服务失败引起。缺少隔离时不得判定 SEP 实施 D21 |
| E09 | 确认源端成功后，分别制造后台最终写回滚与提交后应答丢失 | 客户端成功、错误、警告，后续新请求能否恢复，后台是否继续处理 | 直接区分本报告问题二的候选语义。不能精确控制故障点时只记“后台链路中断”，不宣称复现丢提交回执 |
| E10 | 仅丢失首次客户端响应，比较无重试客户端和真实生产驱动 | 网关请求数、Trino 查询数、MySQL 实际变更数和请求身份 | 区分同一操作恢复与重复提交。用一次性对象，禁止对业务资源做此实验 |
| E11 | 改变 catalog 属性，分别使用同源无关变更及更换物理来源，另测同名重建 | 旧值是否留存，是否跨源继承 | 检查作用粒度。只在构建确实支持的目录模式中执行 |
| E12 | 在支持注册及注销的连接器，对比 SRC05 所述访问控制条件 | 所有权、自定义元数据和统计是否一起改变 | 可观察是否共同行动，不能证明内部共享一个事务或一个 Java 方法。不能用这一组替代 MySQL 验收 |

补足 SRC03 的 schema 删除、重命名与 catalog 删除时，分别在支持该操作的连接器上重跑 E02、E07、E08 的范围版本。对多表建立独特测量并观察整组，既要发现残留，也要发现过度清理。语法或连接器拒绝标记为不适用，不能用模拟成功填补。

### 证据记录

| 字段组 | 必填内容 |
| --- | --- |
| 环境 | 构建、连接器、身份、双开关、缓存、目录模式、源及后台版本、路由和故障工具 |
| 请求 | 测试编号、轮次、操作与有效双端、请求号、查询号、客户端重试策略、初始统计和数据指纹 |
| 事件 | 屏障及释放顺序、源端发送和执行次数、可验证的提交顺序、警告和错误全文、前后结构 |
| 观测 | 逐字段原生基线、托管基线、动作后首次与重查、重启后结果、外部证据位置及脱敏方式 |
| 结论 | 已证实的外部表现、排除哪些具体假设、仍可解释它的其他机制、未能观测的环节 |

优先做 E02、E03、E04、E07、E08、E09。前三项帮助区分更新粒度，后三项最接近两个决策的核心。正常路径至少跨冷、热缓存独立复现。对于关键竞态，先固定顺序使两种提交顺序都真实出现，再补随机扰动。无法控制顺序时，重复若干次没有失败只代表这些样本中没有观察到故障。

若有厂商支持渠道，优先索取针对精确构建的行为承诺，询问受管范围究竟由什么生命周期事件建立、是否覆盖跨 catalog 别名、哪些 DDL 迁移统计、后台不可达是否阻止业务变更、已成功 DDL 的收尾失败怎样暴露、是否保证迟到采集不可见。行为合同比猜测内部类名更有价值。
