# P1-02 步骤 1.2 迭代交接 · 对象代次与发布保护

**P1-00 对本轮迭代的首次独立验收暂不通过。P1-02-R02 已完成本地整改，申请独立复验。** 适用于 `feature/phase1-statistics-store`。原 [1.2 交付](P1-02.md)、[R01 证据](../../phase1/acceptance.md#p1-02-r01)和 P1-01 身份语义保留。本次未合入、未推送、未重建或启动 P1-03。

## 1. 交接起点及审查范围

- 负责人已按 [D25 最新安排](../../phase1/decisions.md#scope-delivery)确认 P1-01 的 `45b2255bfcb8331910d42e54a6d1390825917b5a`。本地 `develop` 与 merge-base 均为 `d99a5a87a7960b05354ada93b20268c430e7178a`。第二父为该交付，树相同。原合入 `368a4a0c39ac` 和 R01 `3d5385a8249b` 均可追溯。
- 分支准入 HEAD 为 `8ac6047003adef82e2bd33c1d0dd2614cd653f0c`，工作区干净。此提交仅交接八份文档。已核对上游 321 项归档和四组 282 字节 K V2，原安全类 I07 另记。原 001、驱动及依赖无变化。
- 首次实测代码 `ee76884c14403eac98805b4100144486ba615a7f`，首次送审 `9be0705ab1e6659137c13a7247f0b06e3fae8a99`。逐文件、类、方法和 M/N/C/T 见[变更清单](../../P1-02.md#iteration)。运行号 `20261230T013804Z`，见[证据和未验范围](../../phase1/acceptance.md#store-iteration)。原归档 160 项校验通过。
- [R02 增量](../../P1-02.md#r02)及实测 `a533cc8e3562a9c52d1265fbd71fac4bd399bc88`，两份 Java 文件。运行号 `20261230T021334Z-R02`，见[逐方法对照](../../phase1/acceptance.md#p1-02-r02)。复验送审 SHA 由申请及 `delivery.txt` 提供。以下最后两条应分别只列六份 Markdown 和无差异。

```bash
git status --short --branch
tip=$(git rev-parse feature/phase1-statistics-store)
git merge-base develop "$tip"
git show -s --format='%H %P %T' d99a5a87a796 d99a5a87a796^2
git diff --stat d99a5a87a796 8ac6047003ad
git diff --stat develop..."$tip" -- core
git log --reverse --oneline 8ac6047003ad.."$tip"
git diff --stat 9be0705ab1e6 a533cc8e3562
git diff --name-status a533cc8e3562 "$tip"
git diff --exit-code a533cc8e3562 "$tip" -- . ':(exclude)docs'
```

## 2. 运维部署与回退

1. 停用托管并排空老读写者，冻结清单、别名和外部数据变更。备份独立库和序列，记录来源、授权版本与数据指纹。001 已有 `current_table_stats` 及 `collection_generation`，不要重复部署或重置序列。
2. 由 schema 所有者一次执行 [002](../../../core/trino-main/src/main/resources/managedstats/002-object-lifecycle.sql)。新建 `object_state`，物理唯一键按集群、实例 UUID 和精确远端三分量构成，缺省分量相等，空串仍有别。来源版本另核实。逻辑别名数组有 GIN 索引，操作标识有部分索引。当前表新增指向控制行的外键、正代次及清理索引。K 仍为完整字节主键。
3. 迁移前的行保持两个关联字段为空。新写入由 `registered_version` 检查约束强制关联，`NOT VALID` 只豁免存量。旧 K 不回填、不匹配、不自动复用。重新核实来源、映射和冻结窗口，逐个物理对象登记，再重新采集。按对象分批 `cleanInvalidated(objectId, limit)`，只清更早代次，跳过正在锁定的行。未绑定旧行由管理员离线备份后另行处理。保留所有控制行。
4. 迁移提交前可回滚整个事务。提交后如需回退，停用并排空，隔离整个新 schema 和凭据，普通请求退回原生路径。实验验证了隔离改名、旧写失败和原样恢复。不得在原库放开旧版写者，恢复服务先核实所有未决操作及代次。测试未演练生产备份恢复或主备切换。
5. PostgreSQL 凭据只给协调端。实验以容器 owner 部署和管理，`stats_reader` 仅有 schema 使用和两表查询，`stats_writer` 另有序列使用、当前表插入更新和控制行加锁所需的列更新权限。两者都不能完成对象失效。生产授权及双开关的实际装配交给 M08/M21。

## 3. 可信绑定到行数

按 [P1-01 的契约](P1-01-iteration.md#vectors)先获得授权的 `Scope`。身份、账号、角色和权限仍由上游验证。协调端管理路径通过 `store.objects()` 获取 `ManagedStatisticsObjectManager`。同一物理对象的所有逻辑别名在冻结窗口一起 `register(List<Scope>)`，按权限分出的 K 共用一条控制记录。普通调用只用 `resolve(scope)`，取不到有效版本就停止。

```text
Scope → resolve → ObjectVersion → mapping.keyFor(scope, version) → ScopeKey
                                          ├─ reserveBatch(key) → Batch → Measurement → publish
                                          ├─ readPublished(keys[, remaining]) → Map<ScopeKey, Snapshot>
                                          └─ confirmBatch(originalMeasurement) → PublishResult
```

`dataEpoch` 由管理员管理，`objectEpoch` 由控制记录签发和递增，`generation` 由非循环序列在预留时产生。仅在实际执行获准后发号。绑定一旦取得就保留完整 K 和原批次。原样重放只用于明确允许的幂等场景。回执不明时只读复核，禁止重新解析、换代或重发。调用方必须在绑定前重新核准当前权限，扫描期间不持统计库锁。存储没有源端连接，也不保存查询对象。

| 返回或故障 | 调用方处理 |
| --- | --- |
| `resolve` 为空，预留抛 `SQLException` | 拒绝维护，不能发起扫描。预留未获确认不沿用臆测的序号 |
| `PUBLISHED`、`DUPLICATE` | 原批已确认，后者发布时间不变。M11 另核对 Trino 终态 |
| `SUPERSEDED` | 同一 K 已有更晚代次，不覆盖，无法断言历史是否提交 |
| `INVALIDATED` | 控制记录已明确换代或状态非 `ACTIVE`，不换绑、不重发 |
| `UNKNOWN` | 缺少控制证据、活动行绑定无效、复核缺行或旧值、复核读失败或超时。仅允许原测量换连接只读复核，不重新发号 |
| 同代不同合法 ID、时间或行数 | `SQLException` 冲突，保留当前值。损坏的 UUID 不作为合法冲突参与比较 |
| 提交前 SQL 故障、无权限、锁等待超时 | 本次失败，事务回滚。读失败交调用方回退，读缺项与行数零区分 |

## 4. 给 M21 的调用顺序

- 预先核对双开关、原生 DDL 能力、授权、受管范围和别名。关闭期间不可调用本接口。将表、schema 或 catalog 组装为 `Target`，重命名同时给两个名称。按已核实的集群调用 `beginChange(clusterId, targets)`。
- 只有本次直接返回的 `Change` 允许发送源端 DDL。空命中、冲突、统计库异常、失效提交回执丢失均不得发送。用 `Blocked.operationId()` 排查可能已提交的失效。异常也按拒绝处理。
- 控制编辑在短事务内用 `SHARE ROW EXCLUSIVE` 串行化登记和范围选择，按 UUID 顺序 `FOR UPDATE` 锁受影响行并一并换代。同集群有未完操作时暂停新登记，覆盖尚不存在的重命名目标。预留和发布各自只锁对应对象行。条件 UPSERT 与发布核验同一 `READ COMMITTED` 事务。批读和复核单条语句取得一致视图。调用 MySQL 前控制事务、连接均已结束。
- 源端终态明确后 `completeChange(change, verified)`。映射必须完整覆盖原对象 ID。值为空列表表示注销，非空为重新核实的全套原别名。确定源端未变也使用新代次。改变来源、数据代次或名称时先注销，再以新身份登记。重新启用前同样先隔离旧版并重新核实。
- 源端结果不明调用 `quarantine(change)`。最终登记明确回滚时仍然隔离，回执不明先按[下表](#receipt)核查。重启先阻止在途通知和新请求，按 `pendingChanges(clusterId)` 枚举，先将遗留在办操作隔离。确认没有源端在途操作、重新检查来源和终态后，才允许 `reconcile(change, verified)`。操作标识、整组对象和代次必须一致。对 `pendingChanges` 返回的 `Change` 只能做恢复，不能以其为凭据补发 DDL。迟到调用失败，不自动解封或重放。
- D12 每次读 1 秒、写 5 秒。自动复核复用写余量，显式复核用独立读预算。锁等待和网络留出清理时间。此处没有跨 SQL 请求预算、15 分钟记录管理或业务查询缓存。

<a id="receipt"></a>

### 4.1 最终登记丢回执

先阻止迟到通知和新操作，保留原 `Change` 的操作标识、全体对象 ID 及目标代次。用新连接核对 `pendingChanges`、各对象 `resolve` 及必要的管理员只读观测。仅凭在办列表为空无法判定成功。下面两行均基于源端结果已核实、按同一绑定重新登记的实验，客户端都收到相同的 `SQLException`。

| 独立观测 | 处理 |
| --- | --- |
| 实际已提交。整组处于目标新代次，`ACTIVE`、`operation_id IS NULL`，绑定仍匹配且可解析 | 以当前有效版本为准。旧测量仍失效。旧完成和隔离通知均被拒绝，无须再登记 |
| 实际回滚。整组仍是 `INVALIDATING`，原操作 ID 和目标新代次保留 | 禁止使用旧版。先用匹配的操作隔离，再核实源端、别名与无在途操作后 `reconcile`。隔离后及恢复后的迟到完成均被拒绝 |

不得因为丢回执重放 DDL，也不能由当前状态还原完整历史。对象已再次换代、注销、绑定不符或无法查询时，停止自动处置，保留证据供管理员核对。选中的控制行解码失败时，失效申请返回 `Blocked`，在办清单或完成操作抛 `SQLException`。不能跳过坏行继续处理不完整的集合。对无法核实绑定的活动行，预留报 `SQLException`（含 `UNKNOWN`）且不发号，发布和复核返回 `UNKNOWN`。批读保留其他可核实的键，包括零行。

## 5. 申请独立复验

请 P1-00 先核对 R02 的受损控制行、最终登记两种实际结果和 605 项原用例对照，再复查本次代码与交接文档差异、原三项失败复现、原 17 项 T03 和 R01、两种锁顺序、回执不明、重启、资源归还，以及 T0/T2 逐方法差异。确认后再由负责人单独审批交付和集成。集成后仍需按 [7.1](../../phase1/implementation.md#branch-order) 联合复验及重建核验。真实 Trino DDL、开关、真实采集、取消及限时复核归 1.3，规划采用及 NDV 归 1.4、1.5。
