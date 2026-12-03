# Trino 485 跨源 SQL 的执行、语义审批与学习流程

**方案 B 中，一条 SQL 由 Trino coordinator 在本地决定是否重写。** 用户通过 JDBC、BI 或 ETL 直连 Trino。控制服务提前把模板、Semantic View 版本、审批、开关和候选排序发布到 coordinator。查询执行结束后，反馈进入离线学习流程，新的排序经发布后才会影响下一条 SQL。[设计文档 §1](design.md#L9)

下面用仓库中的 **TPC-DS Q03** 贯穿架构总图和四张流程图。用户要查询的是：筛选 11 月、制造商 `128` 的销售记录，连接销售事实表、日期维表和商品维表，按年份和品牌汇总销售额，排序取前 100。五源的实际表布局尚待确定，图中使用“事实源”和“维度源”表示其角色。[Q03 原 SQL](../testing/trino-benchmark-queries/src/main/resources/sql/trino/tpcds/q03.sql)

## 技术架构总图

沿实线从左上方的业务 SQL 读到结果返回，即可跟踪一次查询。虚线表示查询线程之外的登记、审批、版本同步和反馈。图中编号对应下方的 Q03 示例。蓝色为 Trino 原生规划，青色为 coordinator 新增适配，黄色为执行与数据源，紫色为业务语义，绿色为控制与学习，橙色为人员入口，灰色为持久存储。各模块同时用文字标识。

```mermaid
flowchart TB
    U["业务用户 / JDBC、BI、ETL<br/>编写 Q03 ①"]
    subgraph TR["Trino coordinator · core/trino-main"]
        A["Parser / Analyzer<br/>解析表列与类型，按原用户授权"]
        P["LogicalPlanner<br/>生成带行过滤、列掩码的原生树"]
        G["QueryContextExtractor / LocalDecisionMaker<br/>核对对象开关 ⑤、模板 ②、View ③、批准 ④"]
        R["ApprovedPlanRewriter<br/>解释候选 ④，校验输出与权限"]
        O["原生优化器与 connector 元数据协商<br/>决定源端运算及 Trino 剩余算子"]
        T["分片与调度"]
        L["LocalReleases<br/>后台取包、原子安装代次 ⑥"]
        F["QueryMonitor / ExecutionFeedback<br/>完成事件关联查询决策 ⑦"]
    end
    subgraph EX["Trino workers 与数据源"]
        W["执行任务 / connector 页源"]
        DB["事实源、维度源<br/>执行已接受的下推或读取文件"]
        J["Trino 剩余 JOIN、汇总及 TopN"]
    end
    OUT["客户端接收结果或终态"]
    U --> A --> P
    P -->|关闭或不在范围| O
    P -->|进入新增阶段| G
    G -->|原生或降级| O
    G -->|语义冲突| ERR["中断、记录及回调"]
    G -->|选中已批准候选| R -->|合法候选或原根| O
    O --> T --> W --> DB
    DB -->|返回行| W
    W --> J --> OUT
    ERR --> OUT
    subgraph SEM["语义元数据与人工入口"]
        EXP["业务专家<br/>维护业务口径、登记模板 ②"]
        GV["Gravitino / OSI<br/>管理 Semantic View ③ 的定义、修订及撤销"]
        WEB["专用审核 Web / 管理 API<br/>专家核对证据并批准 ④"]
        ADM["平台管理员<br/>发起隔离验证、发布、停用、恢复"]
    end
    subgraph CP["独立控制服务 · trino-adaptive-control"]
        B["语义适配与模板绑定 ②③"]
        V["离线模型提案 / 隔离验证<br/>原生 482 与候选对照"]
        PUB["ReleaseControl<br/>校验批准范围、开关、排序与停用"]
        TRAIN["反馈归并与离线排序 ⑦"]
    end
    PG[("PostgreSQL<br/>审批、版本指针、控制状态、回执")]
    LK[("HDFS / Ozone 湖存储<br/>证据、反馈、不可变包")]
    EXP -.-> GV
    EXP -.-> B
    GV -.-> B
    B -.-> V
    ADM -.-> V
    V -.->|对照证据| WEB
    EXP -.-> WEB
    WEB -.->|批准记录| PUB
    ADM -.-> PUB
    PUB -.->|先写完整包| LK
    PUB -.->|再切换代次| PG
    PUB -.->|后台同步 ⑥| L
    L -.->|安装回执经服务持久化| PUB
    L -->|本地快照| G
    G -.->|决策| F
    J -.->|查询完成| F
    F -.-> TRAIN
    TRAIN -.->|留存样本| LK
    TRAIN -.->|仅排序变化且满足条件| PUB
    classDef person fill:#FDE7D7,stroke:#995127,color:#192534
    class U,EXP,WEB,ADM,OUT person
    classDef semantic fill:#EDE5FC,stroke:#7152A1,color:#192534
    class GV,B semantic
    classDef control fill:#DFEEE1,stroke:#42754B,color:#192534
    class V,PUB,TRAIN control
    classDef engine fill:#DDEBFA,stroke:#426E9C,color:#192534
    class A,P,O,T engine
    classDef adaptive fill:#D8F1EF,stroke:#347A78,color:#192534
    class G,R,L,F adaptive
    classDef execution fill:#FBF0CF,stroke:#93762A,color:#192534
    class W,DB,J execution
    classDef storage fill:#E6EBF1,stroke:#626F83,color:#192534
    class PG,LK storage
    classDef alert fill:#F9DFE3,stroke:#A54C63,color:#192534
    class ERR alert
```

**模块边界。** 用户管理由 LDAP 承担，身份认证使用 Kerberos，授权使用 Ranger。分析、业务查询及隔离对照使用原用户的有效权限。控制服务与引擎以 `trino-adaptive-protocol` 交换稳定的模板、批准和版本数据；`Analysis`、`PlanNode` 与 connector handle 留在对应引擎版本。查询线程只访问已安装的本地快照。图中 HDFS/Ozone 的位置、五源 catalog 与机房布局均待现场确定。[接口契约](design.md#L132)

### Q03 示例索引

以下标识符、对象名及代次是说明用的夹具。Semantic View 用业务字段描述；真实 OSI 文档与 Gravitino 发布接口待元数据负责人提供。

| 图中索引 | 示例 | 在流程中的作用 |
|---|---|---|
| ① SQL 与对象 | Q03 读取 `store_sales`、`date_dim`、`item`，条件为 `d_moy = 11`、`i_manufact_id = 128`；按年份、品牌分组，按年份升序、销售额降序、品牌 ID 升序取前 100。 | 分析器解析全部引用，原用户的权限决定可见输入。哪些算子能移到事实源取决于真实 connector。 |
| ② 已登记模板 | `brand-sales-by-month@1`；示例中专家将月份声明为整数参数 1–12，将制造商 128 固定为业务条件。 | 12 月可重新匹配同模板，仍须满足批准条件；制造商换成 129 时不能沿用这个模板的批准。 |
| ③ Semantic View | `BrandSales@v1`；金额口径为 `SUM(ss_ext_sales_price)`；维度为销售年份、品牌 ID 和品牌名称；保留原 SQL 的两个内连接及连接重数。 | 专家定义业务口径，控制服务把修订绑定到 ②。发布 v2 或撤销 v1 时，旧绑定及其审批失效，触发优先控制同步。 |
| ④ 候选、证据与批准 | 候选 `fact-preagg@1` 先按销售日期键和商品键汇总金额；`approval-A` 对应 ②、③、指定源组合及权限和类型条件。证据记录快照、原生 482 结果、隔离 Runner 实际应用的动作及差异。 | 专家从审核 Web 检查重复键、NULL 和金额精度，再批准正确性。若候选实际未执行，即使结果一致也不能批准。 |
| ⑤ 开关 | 示例中总开关为 true，事实源、维度源均显式开启，库表继承；若 `date_dim` 显式关闭，则整条 Q03 原生。 | 对象开关先于语义匹配；隔离验证另查所有相关源的 `explorationAllowed`。 |
| ⑥ 发布包 | 示例代次 42 引用 ②③④⑤、排序和停用范围；安装回执标识集群、coordinator、进程实例与代次。 | 管理员发布后，coordinator 原子安装。一条查询使用一个代次；旧进程的回执不能替新实例确认停用。 |
| ⑦ 反馈与下一版排序 | `(cluster-A, query-17)` 记录代次 42、`approval-A`、实际候选、拓扑、参数、结果状态与实测耗时，和同条件的原生样本配对。 | 若满足经确认的最小样本及可复现改善判据，可发布只改变排序的代次 43；当前请求继续使用已选计划。判据数值与实际收益均须实测。 |

## 图一　一条 SQL 从编写到执行结束

```mermaid
sequenceDiagram
    box rgb(253,231,215) 客户端
    actor U as 用户 / BI / ETL
    end
    box rgb(221,235,250) 原生规划
    participant C as Trino coordinator
    end
    box rgb(216,241,239) 本地决策
    participant L as coordinator 本地优化模块
    end
    box rgb(251,240,207) 执行与源端
    participant K as Connector
    participant W as Trino workers
    participant D as 事实源和维度源
    end
    box rgb(223,238,225) 观测
    participant F as 异步反馈模块
    end
    U->>C: 编写并通过 JDBC 等入口提交 Q03 ①
    C->>C: 原生解析、类型分析、按原用户授权
    alt 原生分析或授权失败
        C-->>U: 返回原生错误，查询结束
    else 分析及授权通过
        C->>C: 生成逻辑计划，保留行过滤和列掩码
        opt 总开关已开，且为支持的独立 SELECT
            C->>L: 传入已授权的查询上下文和当前计划
            L->>L: 固定一个本地发布代次，执行图二的判断
            L-->>C: 返回原计划、合法候选计划，或语义冲突
        end
        alt 已识别语义冲突
            C->>C: 记录查询、对象、模板、View 修订和原因，触发回调
            C-->>U: 中断规划，返回错误
        else 取得原计划或合法候选计划
            C->>K: 原生优化器协商过滤、投影、聚合等下推
            K-->>C: 返回可承接的部分和剩余计算
            C->>C: 完成计划校验、分片与调度
            C->>W: 分发执行任务
            W->>D: 通过 connector 读取分区、文件或远端查询结果
            D-->>W: 返回扫描或源端计算后的数据
            W->>W: 完成剩余 JOIN、汇总、排序及 LIMIT
            W-->>C: 输出结果页或执行错误
            C-->>U: 返回结果页及最终状态，或传播失败 / 取消
            opt 已登记本次改写
                C->>L: 查询终结，移出在途集合
            end
            opt 新增反馈已启用
                C-->>F: 有界异步交接决策记录和完成事件
            end
        end
    end
```

**Q03 的具体变化**发生在逻辑计划层。获批候选可以先在事实侧按日期键、商品键汇总销售额，再连接过滤后的维表，最后按年份和品牌汇总并取前 100。即使两个源都接受了部分下推，最终 JOIN 仍可由 Trino 完成。实际是否减少源端返回行数和跨机房流量，要看 connector 的执行证据。

改动地图已把尝试重写的位置确定为 `InlineFiltersAndPushFilterThroughAggregation` 之后、`ApplyTableScanRedirection` 之前。其依据是 Q03 在初始树上的两个 JOIN 都没有显式等值键，而到选定位置时，两个 JOIN 已各自具备一个可匹配的等值键，后面仍有原生下推机会。[插入点与 482/485 计划对照](change-map.md#L7)

## 图二　coordinator 如何决定走原生、重写或中断

```mermaid
flowchart TD
    A["原生分析、授权成功<br/>保留原始对象、视图引用链和权限上下文"] --> B{"节点总开关已开<br/>且为支持的独立 SELECT？"}
    B -->|否| N["使用进入本阶段时的原生计划"]
    B -->|是| C{"本地已安装有效版本<br/>且控制状态可确认？"}
    C -->|否| N
    C -->|是，固定本次代次| D{"全部涉及对象均可识别<br/>所有源显式开启，且无库或表关闭？"}
    D -->|否| N
    D -->|是| E{"匹配已登记模板与 Semantic View"}
    E -->|无绑定或形态不支持| N
    E -->|已识别歧义或与原 SQL 冲突| X["中断规划<br/>记录冲突并触发回调"]
    E -->|唯一匹配| G{"候选仍获批准，且 View 修订、源、参数、<br/>权限、会话及类型条件均成立？"}
    G -->|否| N
    G -->|是| H{"有可比经验，且本地排序选中候选？"}
    H -->|冷启动、排序不可用或选中原生| N
    H -->|是| J{"在独立候选树应用全部动作<br/>输出、类型、权限和计划校验通过？"}
    J -->|否，丢弃候选| N
    J -->|是| R["登记在途查询、批准 ID、候选修订及代次<br/>交回合法候选计划"]
    R --> P["原生优化器继续协商下推"]
    N --> P
    classDef engine fill:#DDEBFA,stroke:#426E9C,color:#192534
    class A,N,P engine
    classDef adaptive fill:#D8F1EF,stroke:#347A78,color:#192534
    class B,C,D,E,G,H,J,R adaptive
    classDef alert fill:#F9DFE3,stroke:#A54C63,color:#192534
    class X alert
```

| 开关 | 谁配置、在哪里生效 | 对 Q03 的直接影响 |
|---|---|---|
| `adaptive-query-optimization.enabled` | coordinator 启动配置，默认 `false` | 关闭时走完整原生路径，新增后台同步和反馈上传也不启动。 |
| `automaticOptimization` | 控制服务发布的对象策略。源默认关闭，库、表默认继承，任一级显式关闭优先 | 假设事实源和商品源都开启，但日期维表明确关闭，**整条 Q03** 走原生，并跳过新增语义匹配。视图间接引用的基表也要检查。 |
| `explorationAllowed` | 每个源独立配置，默认 `false`，用于管理员影子验证或隔离重放 | 即使生产 Q03 已允许使用正式候选，只要一个涉及源没有探索许可，管理员就不能对这个组合试跑待审候选。 |

首期没有让用户通过 `SET SESSION` 扩大权限的开关。**关闭对象、缺少 View、已识别语义冲突是三个不同结果**：关闭对象时跳过匹配；允许匹配但缺 View 时回到原生；进入匹配后发现冲突时中断。[查询决策表](design.md#L234) · [开关与默认值](design.md#L262)

## 图三　SQL 怎样沉淀为模板，业务语义怎样进入生产计划

```mermaid
flowchart TD
    SQL["代表性业务 SQL，例如 Q03"] --> REG["业务专家显式登记模板<br/>标明固定业务常量、可变参数及成立条件"]
    SEM["专家定义 Semantic View<br/>Gravitino 管理元数据，遵循 OSI"] --> BIND["控制服务建立版本绑定"]
    REG --> BIND
    BIND --> SCOPE["模板 ID ＋ View 修订 ＋ 源和表<br/>＋参数、权限、类型及其他适用条件"]

    SCOPE --> GEN["控制服务离线任务<br/>从已有动作选择，或调用获准模型提出新组合"]
    GEN --> CAND["待审候选，例如事实侧预聚合"]
    CAND --> GATE{"管理员发起，且所有涉及源<br/>均允许探索？"}
    GATE -->|否| HOLD["候选留在待审状态"]
    GATE -->|是| BASE["纯开源 Trino 482<br/>执行原 SQL"]
    GATE -->|是| SHADOW["隔离 Runner<br/>使用同一动作解释器显式执行待审候选"]
    BASE --> CMP["同快照、同权限比较<br/>核对结果、重复行、NULL、精度及实际候选 ID"]
    SHADOW --> CMP
    CMP -->|结果有差异、动作未应用或证据不足| HOLD
    CMP -->|证据完整| UI["专家通过专用审核 Web 审查并批准"]
    UI --> PUB["管理员通过控制服务正式发布"]
    PUB --> LAKE["湖存储：先写证据和完整不可变发布包"]
    LAKE --> PG["PostgreSQL：事务切换当前代次<br/>持久化审批和控制状态"]
    PG --> SYNC["coordinator 后台发现新代次<br/>拉取并验证完整发布包"]
    SYNC --> LOCAL["原子安装本地快照<br/>绑定、开关、批准、排序和停用状态一起生效"]
    LOCAL --> ACK["回传安装回执，持久化到控制库"]
    LOCAL --> NEXT["下一条符合条件的 SQL 可在图二命中"]
    classDef person fill:#FDE7D7,stroke:#995127,color:#192534
    class SQL,REG,UI person
    classDef semantic fill:#EDE5FC,stroke:#7152A1,color:#192534
    class SEM,BIND,SCOPE semantic
    classDef control fill:#DFEEE1,stroke:#42754B,color:#192534
    class GEN,CAND,GATE,CMP,PUB,HOLD control
    classDef execution fill:#FBF0CF,stroke:#93762A,color:#192534
    class BASE,SHADOW execution
    classDef storage fill:#E6EBF1,stroke:#626F83,color:#192534
    class LAKE,PG storage
    classDef adaptive fill:#D8F1EF,stroke:#347A78,color:#192534
    class SYNC,LOCAL,ACK,NEXT adaptive
```

这里有两种不同的沉淀。**业务模板由专家显式登记**，决定哪些 SQL 属于同一模板、什么条件下可以复用审批。例如，Q03 中月份 `11` 能否改为其他月份，要看它是否被登记为可变参数。**执行历史由系统自动积累**，用于比较候选的快慢；日志里某个键一直没有重复，不能据此批准一个依赖该键唯一的改写。

Semantic View 修订或撤销时，控制服务会使旧绑定及其审批失效，通过优先控制路径通知已安装旧版本的 coordinator，并跟踪回执。同名 View 的新修订需要重新验证。湖存储计划采用 HDFS 和 Ozone，具体位置与分工待实际环境确定。[模板、审批、隔离验证与存储契约](design.md#L132)

## 图四　执行结束后的学习、停用与恢复

```mermaid
flowchart TD
    D["规划决策<br/>模板、候选、批准、版本、选择原因"] --> F["按 clusterId 和 queryId 归并"]
    E["完成事件<br/>耗时、行数、可用字节、失败或取消"] --> F
    F --> OBS["控制服务分批接收并写入湖<br/>重复记录幂等归并，未知指标和丢样留痕"]
    OBS --> LEARN["CPU 离线学习<br/>按模板、源表、参数、权限和拓扑配对比较"]
    LEARN --> PROMOTE{"只调整已批准候选排序<br/>且达到已约定的样本量及改善条件？"}
    PROMOTE -->|是| NORMAL["自动提交普通排序版本<br/>后台安装后影响下一条查询"]
    PROMOTE -->|条件未满足| KEEP["继续使用当前正式版本"]
    LEARN -->|提出新动作组合或扩大适用范围| REVIEW["回到图三，重新验证与审批"]

    DIFF["同快照、同权限的确定性结果<br/>出现可复现差异"] --> WRONG["停用涉事改写的全部批准范围"]
    OBS --> REGRESS{"已达到约定的连续回退判据？"}
    REGRESS -->|是| SLOW["仅停用受影响的模板和源组合"]
    WRONG --> STOP["控制服务持久化停用<br/>优先发布，不等待训练或普通发布"]
    SLOW --> STOP
    STOP --> INSTALL["各 coordinator 安装停用版本<br/>新规划排除涉事范围，标记受影响的在途查询"]
    INSTALL --> FLIGHT["管理员查看在途清单<br/>决定是否取消或重跑"]
    INSTALL --> ALL{"所有仍有服务资格的实例<br/>均已持久化有效回执？"}
    ALL -->|否| WAIT["保持待确认<br/>断联实例须由管理员确认退出后才可移除"]
    ALL -->|是| DONE["向管理员确认停用生效"]
    DONE --> RESTORE["人工确认恢复，发布新代次"]
    classDef adaptive fill:#D8F1EF,stroke:#347A78,color:#192534
    class D,INSTALL adaptive
    classDef engine fill:#DDEBFA,stroke:#426E9C,color:#192534
    class E engine
    classDef control fill:#DFEEE1,stroke:#42754B,color:#192534
    class F,OBS,LEARN,PROMOTE,NORMAL,KEEP,ALL,DONE control
    classDef person fill:#FDE7D7,stroke:#995127,color:#192534
    class REVIEW,FLIGHT,RESTORE person
    classDef alert fill:#F9DFE3,stroke:#A54C63,color:#192534
    class DIFF,WRONG,REGRESS,SLOW,STOP,WAIT alert
```

**普通发布和紧急停用各有一个验收条件。** 健康单集群的普通版本以 **5 分钟内安装**为目标；紧急停用以全部仍有服务资格的实例完成安装并持久化回执为准。在途清单独立于允许丢样的学习队列。排序自动晋升的最小样本量，以及连续回退的幅度、次数和窗口，均保留为待裁决值。[发布、停用与学习契约](design.md#L252) · [待确认事项](design.md#L455)

**沿 Q03 的生命周期回看。** 第一条尚未登记的 Q03 可以正常执行原生计划；专家完成模板登记、候选对照与批准，coordinator 安装有效版本并取得可比经验后，下一条条件相同的 Q03 才可能采用预聚合；本次运行产生的反馈再用于后续选择。
