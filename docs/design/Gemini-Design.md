## 0. 文档定位

本文档是本次 Trino 485 深度改造的唯一权威设计来源。

后续实现阶段中，任何与本文档不一致的行为都是缺陷——要么改实现，要么先经过我批准后修订本文档。

实现者（包括你自己）不得基于会话记忆或个人理解偏离本文档。

## 1. 选定方案复述

本设计选定**方案 B（独立控制服务发布，Trino Coordinator 本地选择与执行）\**为主骨架，将\**跨源下推强化**与**基数/统计校准**作为首批核心变换与学习任务，技术栈采用 **Java（Trino 内核适配器与控制服务）+ Python（离线学习与 LLM 编排）**。   

在运行机制上，Trino Coordinator 在查询规划期间**不发起在线远程 RPC 调用**，而是从本地内存快照读取已发布的模板绑定、审批通过的受限计划变换、基数校准参数与开关状态，结合当前查询的分析结果与权限上下文完成本地匹配与变换，随后交由 Trino 原生优化器与六类数据源（Hive、Iceberg、MySQL、Doris、StarRocks、Spark）的官方 Connector 处理。当遇到未登记模板、开关关闭、状态未知或异常时，一律回退至 Trino 原生计划路径。控制服务负责语义登记、审批、发布包构建、版本同步与紧急停用回执确认；Python 离线服务负责遥测归并、基数/统计校准与排序训练，以及调用外部 LLM 生成受限变换建议（经对照验证与专家人工审批后入库）。   

### 1.1 目标逐条与对应验证方式

- **提升端到端 `p50 latency`（最高优先级）**：在相同数据快照、参数、原用户权限、跨机房/跨 DC 拓扑与并发条件下，交错对比开源 Trino 482、Trino 485 关闭新增优化、Trino 485 开启新增优化三组结果，分别统计亚秒级交互与长批处理的端到端 `p50` 耗时改善。   
- **改善 `tail latency` 与降低超时失败率**：在三组对照与低峰期/压测场景下，核对尾部耗时分位数、查询超时/失败率以及 Coordinator 本地快照读取与异步遥测上报带来的规划与执行开销。   
- **减少跨源数据搬运与优化集群/源端资源成本**：通过强化过滤/投影/聚合下推与跨 Catalog JOIN 前置压缩，核对源端实际返回行数、跨机房链路流量与 Trino 内部交换字节，并在同等吞吐下对比资源占用。   
- **沉淀可治理、可回退、可渐进演进的内核与控制能力（并逐步减轻人工调优负担）**：验证专家显式登记与审批流、60 秒内版本同步与停用回执确认、连续性能回退自动局部停用（默认劣化 `>20%` 且连续 `3` 次）、90 天遥测留存与离线训练/LLM 建议入库闭环。   

### 1.2 Non-goals（明确排除的范围，含曾否决或未批准并入的方案元素）

- **排除方案 A 的“全量塞入内核与批处理脚本”做法**：不将语义登记、审批状态机与发布治理全放在引擎内部与零散脚本中，而是由独立 Java 控制服务统一管理发布包与回执。   
- **排除方案 C 的“外部在线服务逐查询 RPC 排序”做法**：不在每次模板命中的查询规划期间通过网络 RPC 调用外部在线排序服务。   
- **排除未经审核的任意 SQL 改写或 LLM 在线直接改写**：模型/LLM 建议必须表达为受限、可版本化的变换描述，经结果对照与专家人工审批后才能进入发布包。   
- **排除无 Semantic View 绑定的常规 SQL 首期自动语义改写**：未登记 Semantic View 的普通查询首期走原生计划；发现明确语义歧义或冲突时中断并记录原因。   
- **排除首期查询内动态重规划**：查询执行中的动态重规划不在首期主线实现，仅预留参数与扩展钩子，留作后续专项。   
- **排除依赖外部 SQL 网关绕过直连的方案**：直连 Trino 的客户端必须走统一引擎路径，不依靠纯外部 SQL 网关做独立分叉优化。   
- **排除改造六类数据源官方 Connector 内部协议/实现**：首期保留 Hive、Iceberg、MySQL、Doris、StarRocks、Spark 官方 Connector，源端物化表统一使用 Iceberg。   

### 1.3 与被否掉方案的关键差异点

- **与方案 A 的差异**：方案 B 将语义绑定、专家审批、不可变发布包与活跃 Coordinator 停用回执抽离至独立 Java 控制服务，支持在 Trino 482/485 间共享业务契约与审批证据，代价是多一套控制服务与状态同步机制的运维。

- **与方案 C 的差异**：方案 B 在 Coordinator 本地读取内存快照做选择，避免在线 RPC 往返带来的网络延迟抖动与推理服务故障放大风险，代价是规划时无法瞬间拉取外部在线服务的逐查询实时状态。

- **与前期“渐进式学习主线”思路的差异**：方案 B 从首期即确立“独立控制服务 + 不可变发布包 + 全量活跃 Coordinator 停用回执确认”的治理骨架，而非先做无中心控制的纯统计校准补丁再补治理。

  

## 3. 架构插入点

### 3.1 在 Trino 处理链中的介入位置与交互

1. **分析与权限上下文阶段（Analyzer / `RelationPlanner`）**：

   - 在按原用户身份分析 SQL、由 `RelationPlanner` 注入行过滤与列掩码并记录引用与授权信息后，抽取表、列、函数、类型、参数槽位与对象开关检查结果 `[待核实]`。

2. **逻辑规划与受限变换阶段（`LogicalPlanner` / 逻辑 `PlanOptimizer`）**：

   - 在 `LogicalPlanner` 同时接触 `Analysis` 与初始逻辑计划的节点介入 `[待核实]`。先做 CTE/嵌套子查询/视图/Iceberg 物化视图归约与模板匹配；若命中已批准候选与基数校准参数，则生成受限变换后的候选逻辑计划，随后交由 Trino 原生下推规则组与后续优化器继续处理，最终由六类官方 Connector 决定实际下推承接能力 `[待核实]`。
   - 若未命中、开关关闭、发生语义冲突中断、或发布包/停用状态不可确认，则直接走原生逻辑计划或按规定中断并记录原因 `[待核实]`。

3. **执行与完成事件监听阶段（Execution / `QueryMonitor` / `EventListenerManager`）**：

   - 在查询完成事件分发时采集规划决策记录与执行指标，通过有界异步队列投递至后台写线程落盘至湖存储，避免在 `EventListenerManager` 同步分发路径上直接执行远端数据库写操作 `[待核实]`。
   - 对 JDBC 类源（如 MySQL，以及需核实实际页源实现的 Doris、StarRocks）的字节数统计，显式区分源端返回行数、源到 Trino 字节（不可用时记为缺失/未知）与 Trino 内部交换字节 `[待核实]`。

   

### 3.2 为什么选择这一层（继承方案论证）

- **同时具备语义与计划上下文**：`LogicalPlanner` 处可同时拿到已分析的 SQL 语义/引用/权限信息与初始逻辑计划，而普通 `PlanOptimizer.Context` 不包含完整 `Analysis`，标准 `Plugin` SPI 也未提供通用逻辑优化器注册入口，因此在规划器分析衔接处做小范围 Coordinator 扩展是必要且自然的 `[待核实]`。
- **让变换结果进入原生下推与 Connector 协商**：在逻辑计划层做受限变换，使得变换后的等价计划仍能经过原生过滤、投影、聚合、TopN 与部分聚合穿 JOIN 等下推规则及 Connector 能力判定，从而在不改官方 Connector 的前提下减少跨源数据搬运 `[待核实]`。
- **兼顾直连体验与版本复用**：在 Coordinator 本地完成选择与执行，既覆盖 JDBC/BI/ETL 直连，又能让 Semantic View、审批证据、发布包与离线训练在 Trino 482 与 485 之间共享业务契约，仅在节点/计划适配层做版本隔离。
- 

## 4. 核心设计与接口契约

### 4.1 关键类与数据结构 Java 签名级别草案

> 说明：以下涉及 Trino 内部类与包名的引用均标为 `[待核实]`；新增类为设计签名草案，后续 change-map 阶段将对照本地 `trino 485-SNAPSHOT` 源码核实并校准。

```java
// [待核实] Trino 内部分析与逻辑规划相关类型
package io.trino.sql.planner; // [待核实]

import io.trino.Session; // [待核实]
import io.trino.sql.analyzer.Analysis; // [待核实]
import io.trino.sql.planner.plan.PlanNode; // [待核实]

// 新增：发布包快照与本地查询决策契约
package io.trino.aqo.model; // [待核实]

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public record ReleaseBundleSnapshot(
    long releaseVersion,
    String minEngineVersion,
    String targetEngineVersion,
    Instant publishedAt,
    boolean globalKillSwitch,
    Map<String, Boolean> objectSwitches,
    Map<String, TemplateBindingSpec> bindingsByTemplateKey,
    Map<String, CardinalityCalibrationSpec> calibrationsByKey
) {}

public record TemplateBindingSpec(
    String templateId,
    int templateFormatVersion,
    String semanticViewId,
    String semanticViewVersion,
    List<String> guardConditions,
    List<CandidateActionSpec> approvedCandidates
) {}

public record CandidateActionSpec(
    String candidateId,
    String approvalId,
    String actionType,
    Map<String, Object> actionPayload,
    int priorityRank,
    double expectedP50GainRatio
) {}

public record CardinalityCalibrationSpec(
    String sourceType,
    String objectPattern,
    double rowCountScaleFactor,
    long sampleCount
) {}

public record PlanningDecisionRecord(
    String queryId,
    long releaseVersion,
    Optional<String> templateId,
    Optional<String> candidateId,
    DecisionOutcome outcome,
    Optional<String> fallbackOrConflictReason
) {
  public enum DecisionOutcome {
    APPLIED_CANDIDATE,
    NATIVE_FALLBACK,
    SEMANTIC_CONFLICT_ABORTED
  }
}

public interface ReleaseBundleProvider { // [待核实]
  ReleaseBundleSnapshot currentSnapshot();
  Optional<ReleaseBundleSnapshot> fetchAndInstall(long targetVersion);
  AckResult acknowledgeRevocation(long releaseVersion, String coordinatorId);
}

public interface PlanTransformEngine { // [待核实]
  PlanNode applyApprovedTransform(
      Session session,
      Analysis analysis,
      PlanNode initialPlan,
      TemplateBindingSpec binding,
      CandidateActionSpec candidate);
}

public interface TelemetryEmitter { // [待核实]
  void emitPlanningDecision(PlanningDecisionRecord decision);
  void emitExecutionTelemetry(ExecutionTelemetryRecord record);
}
```

### 4.2 模块间接口：输入 / 输出 / 错误约定

1. **控制服务 $\leftrightarrow$ Coordinator（发布包与停用回执）**：
   - **输入**：Coordinator 携带节点 ID、当前已安装 `releaseVersion` 与引擎版本请求发布包；停用时控制服务下发目标停用版本/撤销指令。
   - **输出**：不可变发布包元数据与校验摘要；Coordinator 返回安装/卸载回执（`ACK` / `REJECTED` / 版本号）。
   - **错误约定**：网络超时、校验失败、版本不兼容或状态无法确认时，Coordinator 拒绝安装新包，当前或后续规划严格回退原生计划；紧急停用时若在 60 秒内未集齐全部活跃 Coordinator 回执，控制服务返回超时告警状态，且不将停用视为全量已确认。   
2. **Coordinator $\rightarrow$ 湖存储（执行遥测与规划记录）**：
   - **输入**：查询 ID、集群标识、模板/Semantic View/审批版本、决策结果、降级/冲突原因、耗时、排队/规划时间、源端返回行数、源到 Trino 字节（不可用时置空/未知标记）、内部交换字节及失败/取消原因。
   - **输出**：按分区写入 Parquet/湖表文件，并记录队列积压、丢弃或重试计数。
   - **错误约定**：队列满或写入异常时执行有界丢弃/本地暂存并打点告警，严禁阻塞查询规划或执行主线程。
   - 
3. **湖存储 $\leftrightarrow$ Python 离线服务 $\leftrightarrow$ Java 控制服务（学习与审批）**：
   - **输入**：Python 离线服务读取湖中遥测（保留 90 天）与 Semantic View 元数据，输出基数校准参数、候选排序分值及受限变换草案；双引擎对照产出结果集比对与耗时证据；业务专家在控制服务提交批准或撤销。   
   - **输出**：PostgreSQL 中更新的模板绑定、审批状态与新 `release_version` 发布包。   
   - **错误约定**：对照不一致、类型边界不满足或专家未批准的候选，不得标记为可生效发布状态；撤销操作立即生成新版本并触发回执确认。   

### 4.3 开关设计（默认值均使行为与改造前 Trino 完全一致）

| **开关名称**                                      | **作用域/类型**                       | **默认值** | **改造前等价行为说明**                                       |
| ------------------------------------------------- | ------------------------------------- | ---------- | ------------------------------------------------------------ |
| `aqo.enabled` `[待核实]`                          | Coordinator Config (`boolean`)        | `false`    | 关闭整个新增优化与发布包应用，完全走 Trino 原生逻辑          |
| `aqo.semantic-binding.enabled` `[待核实]`         | Coordinator Config (`boolean`)        | `false`    | 不执行模板/Semantic View 绑定与冲突中断，走原生计划          |
| `aqo.plan-rewrite.enabled` `[待核实]`             | Coordinator Config (`boolean`)        | `false`    | 不执行受限计划变换，保持原生逻辑计划                         |
| `aqo.cardinality-calibration.enabled` `[待核实]`  | Coordinator Config (`boolean`)        | `false`    | 不注入离线基数校准因子，使用原生估算                         |
| `aqo.telemetry.enabled` `[待核实]`                | Coordinator Config (`boolean`)        | `false`    | 不向新增异步遥测队列写入扩展记录                             |
| `aqo.bundle-sync-timeout-seconds` `[待核实]`      | Coordinator / Control Config (`long`) | `60`       | 同步/停用确认时限基准（仅在启用同步时生效；默认关闭时不触发新同步） |
| `aqo.regression-degradation-threshold` `[待核实]` | Control / Engine Config (`double`)    | `0.20`     | 连续性能回退劣化阈值（默认 `20%`，仅在启用回退熔断时生效）   |
| `aqo.regression-consecutive-count` `[待核实]`     | Control / Engine Config (`int`)       | `3`        | 连续回退触发局部停用的次数阈值（默认 `3` 次）                |
| `aqo.pinned-candidate-id` `[待核实]`              | Session Property (`String`)           | `""`       | 未指定固定候选，走默认逻辑                                   |
| `aqo.query-bypass` `[待核实]`                     | Session Property (`boolean`)          | `false`    | 单次查询旁路开关；全局 `aqo.enabled=false` 时整体已关闭      |

### 4.4 `trino-spi` 边界说明

首期设计**不修改 `trino-spi` 公共接口** `[待核实]`。原因如下：   

1. 现有标准 `Plugin` SPI 未提供通用逻辑优化器注册入口，且普通 `PlanOptimizer.Context` 不含完整 `Analysis`，若强行向 `trino-spi` 添加内部规划器钩子，会扩大公共 SPI 变更面并增加对第三方 Connector 生态的兼容性沟通成本 `[待核实]`。   
2. 六类数据源（Hive、Iceberg、MySQL、Doris、StarRocks、Spark）均使用官方 Connector，保持 `trino-spi` 不变可避免干扰现有 Connector 编译与加载兼容性 `[待核实]`。   

## 5. 改动清单

| **改动ID** | **内容摘要**                                                 | **涉及Trino模块**                                            | **前置依赖改动ID**                 | **验收标准**                                                 | **所属实现阶段**             |
| ---------- | ------------------------------------------------------------ | ------------------------------------------------------------ | ---------------------------------- | ------------------------------------------------------------ | ---------------------------- |
| `[AQO-01]` | 新增 AQO 配置项与 Session 属性注册骨架，全部默认关闭/空值    | `trino-main` 配置与会话模块 `[待核实]`                       | 无                                 | 单元测试 `AqoConfigTest` 与 `AqoSessionPropertiesTest` 通过，且默认配置下 `aqo.enabled == false` | 阶段 1（基线与遥测闭环）     |
| `[AQO-02]` | 在分析与逻辑规划衔接处提取 `Analysis` 摘要、Ranger 权限上下文与对象开关状态，未启用或开关关闭时直通原生路径 | `trino-main` Analyzer / `LogicalPlanner` `[待核实]`          | `[AQO-01]`                         | 在 `aqo.enabled=false` 或目标表关闭开关时，执行 `SELECT 1` 与典型跨表查询，返回的逻辑计划与原生完全一致且无新增状态变更 | 阶段 1（基线与遥测闭环）     |
| `[AQO-03]` | 实现有界异步遥测采集器，记录规划决策与执行指标（含源端返回行数、源到 Trino 字节缺失/未知区分、内部交换字节），严禁同步写远端库 | `trino-main` `QueryMonitor` / `EventListenerManager` 扩展 `[待核实]` | `[AQO-01]`                         | 集成测试在开启 `aqo.telemetry.enabled=true` 运行查询后，落盘记录包含 `queryId` 与三类流量字段，且队列满时触发丢弃计数而不抛未捕获异常阻塞查询 | 阶段 1（基线与遥测闭环）     |
| `[AQO-04]` | 搭建 Java 控制服务与 PostgreSQL 权威库及不可变发布包存储，实现版本发布、60 秒同步/停用回执确认及状态未知回退原生契约 | 外部 Java 控制服务 + Coordinator 同步客户端 `[待核实]`       | `[AQO-01]`                         | 集成测试验证发布包生成、Coordinator 回执上报及停用撤销后原模板不再应用变换，状态不可达时查询返回原生计划结果 | 阶段 2（控制面与下推/基数）  |
| `[AQO-05]` | 实现逻辑计划层 CTE/子查询/视图/物化视图归约与模板匹配、Semantic View 显式绑定及冲突中断记录 | `trino-main` 逻辑计划重写器 `[待核实]`                       | `[AQO-02]`, `[AQO-04]`             | 当 `aqo.semantic-binding.enabled=true` 时：未绑定模板返回原生计划；存在明确语义冲突的测试 SQL 中断并返回冲突记录；合法绑定模板按预期进入候选选择 | 阶段 2（控制面与下推/基数）  |
| `[AQO-06]` | 实现受限计划变换执行器与六源下推强化适配，变换后进入原生下推规则组与 Connector 协商 | `trino-main` 逻辑 `PlanOptimizer` 扩展 `[待核实]`            | `[AQO-04]`, `[AQO-05]`             | 在开启 `aqo.plan-rewrite.enabled=true` 且有已批准变换时，测试跨源查询的源端返回行数或扫描字节较关闭时下降，且结果集与原生一致 | 阶段 2（控制面与下推/基数）  |
| `[AQO-07]` | 接入离线基数校准参数与 `aqo.pinned-candidate-id` 支持，并在 Coordinator 侧记录连续性能回退熔断判定（默认 `>20%` 且连续 `3` 次） | `trino-main` 基数/计划选择与熔断状态机 `[待核实]`            | `[AQO-03]`, `[AQO-04]`, `[AQO-06]` | 单元测试与集成测试验证指定 `aqo.pinned-candidate-id` 时按指定候选执行；模拟连续 3 次超 `20%` 耗时劣化后自动触发局部停用并记录状态 | 阶段 2（控制面与下推/基数）  |
| `[AQO-08]` | 搭建 Python 离线学习服务（90 天遥测归并、基数/排序训练）与外部 LLM 受限变换建议生成及双引擎对照审批流 | 外部 Python 离线服务 + Java 控制服务审核接口                 | `[AQO-03]`, `[AQO-04]`             | 端到端冒烟测试验证遥测落盘 -> 离线生成候选与对照报告 -> 专家审批入库 -> 新 Release Bundle 下发全链路打通 | 阶段 3（离线学习与治理强化） |

## 6. 兼容性与渐进策略

### 6.1 默认关闭原则与新旧路径并存

- 所有新增开关默认关闭（`false` 或空），确保首期代码合入后，未显式开启的集群与查询行为与改造前 Trino 完全一致。
- 原生逻辑计划与优化器路径作为默认主干保留；新路径仅在开关开启、模板/Semantic View 已登记、版本与权限校验通过且变换合法时进入，任一环节不满足或发生异常即回退原生路径或按语义冲突规则中断。
- 

### 6.2 开启开关的完整验证路径

1. **单机/本地验证**：在本地测试环境开启对应开关，运行回归与跨源用例，核对结果正确性、规划耗时及落盘遥测字段完整性。   
2. **受控/影子验证**：使用管理员账号或受限范围开启优化与低峰期探索，观察源端实际执行、跨机房传输量及连续回退熔断行为。   
3. **三组对照验收**：在相同数据快照、参数、原用户权限、跨机房/跨 DC 拓扑与并发下，交错对比开源 Trino 482、Trino 485 关闭新增优化、Trino 485 开启新增优化，分亚秒交互与长批处理统计指标。   

### 6.3 对 Connector 插件生态与已有 SQL 行为的影响评估

- **对 Connector 插件生态**：首期不修改 `trino-spi` 且保留六类官方 Connector，现有 Connector 无需重新编译即可加载；但各源的实际下推与统计能力仍受限于各自 Connector 与驱动实现（如 JDBC 字节统计缺失）。   
- **对已有 SQL 行为**：开关关闭时无任何行为变更；开关开启后，仅对已显式登记模板且满足条件的只读查询生效，未登记模板走原生计划，语义冲突查询按约定中断并留痕，其余 SQL 保持原生执行语义。   

## 7. 测试与验证策略

### 7.1 每项改动的单元测试位置与形态

- `[AQO-01]`：配置与 Session 属性单元测试（位于新增配置测试类 `[待核实]`），校验默认值全为关闭/空值及非法阈值参数校验。
- `[AQO-02]`：分析摘要与开关拦截单元测试（位于规划器相关测试类 `[待核实]`），校验开关关闭与表级关闭时的直通行为及 Ranger 权限/掩码信息保留。
- `[AQO-03]`：遥测队列与序列化单元测试（位于事件与遥测测试类 `[待核实]`），校验三类流量字段映射、缺失值语义及队列满时的非阻塞降级。
- `[AQO-04]`：发布包校验、版本切换与回执状态机单元测试（位于控制服务与客户端测试类 `[待核实]`），校验 SHA-256 校验、60 秒超时判定与状态未知回退。
- `[AQO-05]`：逻辑归约、模板匹配与语义冲突单元测试（位于逻辑规划测试类 `[待核实]`），校验常量 guards 与参数槽位分离及冲突中断输出。
- `[AQO-06]`：受限变换与下推衔接单元测试（位于优化器测试类 `[待核实]`），校验变换动作合法性检查与失效回退。
- `[AQO-07]`：基数校准因子应用与连续回退熔断计数器单元测试（位于优化器与熔断测试类 `[待核实]`），校验 `>20%` 且连续 `3` 次触发局部停用的边界条件。
- `[AQO-08]`：Python 离线训练/LLM 建议格式校验与结果集比对单元测试，校验受限变换 Schema 合法性与 `NULL`/重复键/精度边界检查。

### 7.2 `QueryRunner` / 本地实例验证场景与具体 SQL 用例清单

基于本地测试 `QueryRunner` `[待核实]` 与跨源改造的 TPC-DS 用例集，执行以下用例并检查开关状态与返回结果：

1. **默认关闭回归用例（开关全部默认关闭）**：
   - SQL：`SELECT count(*) FROM tpcds.sf1.store_sales WHERE ss_sold_date_sk IS NOT NULL;` `[待核实]`
   - 预期：返回结果与改造前一致，且不触发新增变换或扩展遥测写入。
2. **表级开关关闭回退用例（`aqo.enabled=true`，`store_sales` 开关关闭）**：
   - SQL：`SELECT ss_item_sk, SUM(ss_ext_sales_price) FROM tpcds.sf1.store_sales GROUP BY 1 LIMIT 10;` `[待核实]`
   - 预期：跳过新增变换，走原生计划并返回一致结果。
3. **未登记模板走原生路径用例（`aqo.enabled=true`、`aqo.semantic-binding.enabled=true`，未登记 SQL）**：
   - SQL：`SELECT c_customer_sk, c_last_name FROM tpcds.sf1.customer WHERE c_birth_year = 1985 LIMIT 20;` `[待核实]`
   - 预期：未匹配到已登记 Semantic View，走原生计划并返回一致结果。
4. **语义冲突中断用例（`aqo.enabled=true`、`aqo.semantic-binding.enabled=true`，命中存在冲突定义的模板）**：
   - SQL：命中已标记语义冲突的测试模板查询 `[待核实]`。
   - 预期：查询按设计中断并返回语义冲突错误，同时记录冲突对象与版本。
5. **跨源聚合/过滤下推与结果等价验证用例（`aqo.enabled=true`、`aqo.plan-rewrite.enabled=true`，参照 TPC-DS Q03 思路构造跨源 Join + 汇总查询）**：
   - SQL：连接事实表与维表并按维度汇总排序取 Top N 的跨源查询 `[待核实]`。
   - 预期：开启前后结果集一致（含 `NULL`、重复键与金额精度），且开启后源端返回行数或下推证据符合预期。
6. **Pin 计划参数生效用例（`aqo.enabled=true`、`aqo.plan-rewrite.enabled=true`，设置 `aqo.pinned-candidate-id`）**：
   - SQL：命中对应模板的查询 `[待核实]`。
   - 预期：按指定候选执行，决策记录中体现该 `candidateId`。

### 7.3 性能验证方法

- **三组对照交错压测**：在相同数据快照、参数、原用户权限、跨机房/跨 DC 拓扑与并发下，交错执行开源 Trino 482、Trino 485（关开关）、Trino 485（开开关），将亚秒级交互查询与长批处理查询分开统计 `p50`、尾部耗时、超时率、源端返回行数及跨机房链路流量。
- **归因隔离核查**：对实际未增加下推、跨机房流量无法归属或收益来自 482 到 485 原生变化的用例，单独记录归因结论，避免误把原生升级收益或偶然源端空闲归因于本方案。
- 

## 8. 风险与待确认

### 8.1 从方案中原样带入的已知风险

- 控制服务、审批数据与湖中反馈的运维归属，以及可接受的常规发布时延尚待明确。
- 明细保留期（已定 90 天）、记录大小与峰值写入量对存储与是否需要引入消息队列的影响需持续核对。
- 版本切换、撤销、断网和 Coordinator 重启时的状态一致性，必须在排序算法正式投入使用前完成验证。
- Doris、StarRocks 的具体 Connector/驱动/版本、代表性表布局，以及跨机房链路流量的可归属测量能力是验证跨源下推与搬运减少的前提。
- Gravitino 与 OSI 实际可用能力与版本兼容性在后续工程落地中仍需按实际部署环境核验。
- 连续性能回退的最终阈值在首批同模板、同拓扑实测基线跑出后仍需结合实测复核（当前先按 `>20%` 且连续 `3` 次写入默认配置）。
- 

### 8.2 细化过程中新识别的风险

- **Coordinator 内存与发布包快照膨胀风险**：若已登记模板、候选动作与基数校准条目随业务增长而增大，Coordinator 内存快照与版本切换时的序列化/反序列化可能增加 GC 压力 `[待核实]`。
- **多 Coordinator 并发写湖存储的文件碎片与冲突风险**：在每分钟约 10,000 次提交量级下，若多个 Coordinator 直接向湖存储写小文件，可能产生大量小文件或并发写入冲突 `[待核实]`。
- **规划与执行上下文跨阶段传递遗漏风险**：从 `RelationPlanner` / `LogicalPlanner` 到优化器与 `QueryMonitor` 的上下文传递若缺少明确生命周期清理，可能出现字段丢失或内存滞留 `[待核实]`。

### 8.3 待批准第三方依赖清单（尚未批准，不得引入）

目前**没有任何第三方依赖获得批准**；以下为计划引入的第三方依赖候选项，须经你逐个批准后方可引入：

- `org.postgresql:postgresql`（Java 控制服务连接 PostgreSQL 权威控制库）——**待批准**
- `org.apache.gravitino:client-java`（或对应 Gravitino 客户端依赖，用于对接 Gravitino/OSI 语义元数据）——**待批准**
- `lightgbm` / `xgboost` / `scikit-learn` / `pandas` / `polars`（Python 离线服务用于基数校准、候选排序训练与遥测处理）——**待批准**
- 外部 LLM SDK / HTTP 客户端依赖（Python 离线服务调用外部 LLM 生成受限变换建议）——**待批准**

### 8.4 仍待我确认的问题

由于你在本轮未逐条回答上一轮列出的 6 个“类别 2”重大决策，以下事项仍待你明确拍板：

1. **逻辑归约与受限变换挂载点**：在 `LogicalPlanner` 处直接增加预处理与受限候选变换阶段（选项 A），还是仅在 `LogicalPlanner` 传递 `Analysis` 摘要并将归约/变换封装为独立逻辑 `PlanOptimizer`（选项 B）？
2. **多候选评估与落选方式**：命中模板后采用单路替换直接改写逻辑计划（选项 A），还是并行评估候选与原生计划后再择一（选项 B）？
3. **发布包同步与停用触发机制**：采用纯定时轮询拉取（选项 A），还是控制服务轻量通知 + Coordinator 立即拉取并保留定时轮询兜底（选项 B）？
4. **遥测从 Coordinator 到湖存储的传输链路**：Coordinator 后台有界队列直接批量写湖存储（选项 A），还是先经消息队列再由消费服务批量落湖（选项 B）？
5. **SQL 文本、字面量与样本在离线/LLM 链路中的处理口径**：按当前“数据可出域”原样传递结构、Schema 与必要参数/样本并预留脱敏接口（选项 A），还是在送入外部 LLM 前先统一剥离/掩码部分字段与字面量（选项 B）？
6. **首期验证用例与六源纳管节奏**：全 6 源接入框架但首期用 3–5 条代表性跨源 TPC-DS 用例打通（选项 A），还是先打通主力跨源组合与核心用例、其余源紧随补齐（选项 B）？

## 9. 修订记录

| **版本** | **日期**   | **修订人** | **修订说明**                                                 |
| -------- | ---------- | ---------- | ------------------------------------------------------------ |
| v0.1     | 2026-11-28 | AI 协作者  | 基于已确认的方案 B 增强基线及工程参数（6 类数据源、Java 控制服务 + Python 离线/LLM、90 天保留、60 秒同步/停用时限、`>20%` 且连续 `3` 次回退默认值）编制首版可执行设计草案，待确认剩余 6 项决策与第三方依赖。 |