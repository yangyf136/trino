# P1-01 步骤 1.1 迭代交接 · 固定身份与 K V2

**P1-00 独立验收通过，负责人已确认交付。** [实测记录](../../phase1/acceptance.md#p1-01-iteration)保留 JWK 三项基线同现错误。后续以[合入及启动记录](../../phase1/acceptance.md#scope-integration)为准。

## 1. 基本信息

2026-12-29 至 12-30，Trino 485-SNAPSHOT。按 [D13–D26](../../phase1/decisions.md#sep-decisions) 和[分支交接顺序](../../phase1/implementation.md#branch-order)迭代 M01–M03，新增 M19 的认证、固定来源与执行连接核验。表过程注册、开关装配和托管统计使用仍由后续步骤实现。

## 2. Git 状态

仓库 `/Users/yangyf/Documents/Codex/trino`，分支 `feature/phase1-statistics-scope`。旧交付 `97573d417558` 相对本轮本地 `develop` 为 0 个独有提交、落后 23 个，已快进至 `7263aabe2246835693704815c8becdb20d0defd4`。起点、merge-base 和第 7.1 节一致，包含 `d0d3d47affdd`。准入时 `origin/develop` 为 `5eae56d3eba8`，落后本地两次文档相关提交。原 11 个 Java 文件从原合入到本轮起点无变化。

T2 在干净的 `4fa80d9a07910a547b570d19032905ae728eb36d` 上执行。相对起点 7 个代码提交、34 个 Java 文件，新增 1,480 行、删除 139 行。《P1-01-验收摘要》记录的候选快照 `210b1d0f8cab27a419071392a7c1e992991e2b70` 比起点多 8 个提交，其中第 8 个提交只更新 7 份文档。本次补充[逐文件清单](../../P1-01.md#iteration)和验收申请，另作一次文档提交。

请 P1-00 记录本次送审的完整分支 SHA，与申请消息核对。下列命令中，倒数第二条应只列出 `docs/` 下的 Markdown，最后一条应无差异。若尖端发生变化，请先复核新增提交，再判断原实测证据是否仍然适用。

```bash
git status --short --branch
git rev-parse feature/phase1-statistics-scope
git merge-base develop feature/phase1-statistics-scope
git log --reverse --oneline 7263aabe2246..feature/phase1-statistics-scope
git diff --stat 7263aabe2246 4fa80d9a0791
git diff --name-only 4fa80d9a0791 feature/phase1-statistics-scope
git diff --exit-code 4fa80d9a0791 feature/phase1-statistics-scope -- '*.java' '*/pom.xml' pom.xml
```

## 3. 实际完成内容

[提交、文件及方法清单](../../P1-01.md#iteration)按本轮实际改动登记。核心只依赖 SPI。调用方使用同一个 catalog、事务和原表句柄请求可信绑定，收到空值即停止，不能退回旧目标或把清单当作身份凭据。

```java
// ConnectorMetadata，其他 connector 默认 Optional.empty()
default Optional<ManagedStatisticsBinding> getManagedStatisticsBinding(
        ConnectorSession session, ConnectorTableHandle tableHandle)

// ManagedStatisticsBinding 是协调端记录，仅 scanHandle 进入受保护执行
record ManagedStatisticsBinding(ManagedStatisticsTarget target, Source source, ConnectorTableHandle scanHandle)
record Source(String version, UUID instanceId, String account, String roles)

// ManagedStatisticsScope
Resolution resolve(AccessControl access, Session session, CatalogHandle catalog,
        Optional<ManagedStatisticsBinding> binding, Operation operation)
SourceObject Scope.object()
ManagedStatisticsBinding Scope.binding()
record ObjectVersion(SourceObject object, UUID objectId, long objectEpoch)
KeyResult keyFor(Scope scope, ObjectVersion version)
```

1. 由受信的 HTTP 认证入口记录身份。认证用户、原始用户、当前用户必须相同。普通用户头、insecure 认证、身份替换及 Worker 重建均不能授予 Coordinator 证明。
2. MySQL 用独立固定配置打开专用连接，核验真实登录名、授权账户、角色、代理、实例及重连策略，在同一连接上读取普通表与完整列。仅直接投影可保留原列绑定。原生 `getManagedStatisticsTarget` 不授予资格。
3. `resolve` 核对映射、权限、固定来源和时点。`Scope.object()` 含集群、来源版本、实例 UUID 和远端 catalog/schema/table 三分量。它让同一物理对象的不同权限键共用失效范围。M20 另需登记逻辑 catalog、schema、表及别名以定位 DDL，逻辑名称从原请求和 `binding.target().table()` 取得。
4. P1-02 从与该对象匹配的有效控制记录取得 `objectId`、`objectEpoch`，交给 `keyFor`。对象不匹配或映射已替换、过期即拒绝。正数只是编码前提，不能证明该代仍有效。必须在预留、发布、读取及回执复核时按 M20/M22 复核状态，禁止把在途旧请求重新绑定到新代。
5. P1-03 只将 `binding.scanHandle()` 用于采集。Worker 比较本地受信配置与句柄中 `requiredSource` 的摘要，再检查本次实际连接。摘要只用于约束传递，无法单独证明实际身份。专用连接关闭透明重连。核验失败先关连接，不准备采集 SQL。普通查询仍使用原有连接策略。

<a id="vectors"></a>

### K V2 的固定输入和验算

以 [TestManagedStatisticsScope](../../../core/trino-main/src/test/java/io/trino/managedstats/TestManagedStatisticsScope.java) 的 `testScopeIsolation`、`testInvalidatedGeneration` 为准。W 维护、R 读取，时间为 `2026-12-13T00:00:00Z`，有效期一小时。逻辑表 `tpch.item`，原列按顺序为 `i_item_sk bigint`、`i_manager_id bigint`。列指纹对列名、类型 ID 依次按下述文本规则编码后取 SHA-256。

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

### 拒用结果

| 触发条件 | 结果 |
| --- | --- |
| 关闭、清单损坏或集群错误、找不到对应用户及逻辑表 | `DISABLED`、`INVALID_MAPPING`、`MISSING_MAPPING` |
| 身份无证明或任一段代理 | `UNVERIFIED_IDENTITY` |
| 未配置核验器、凭据可覆盖、对象不合格、实际连接证据不符 | SPI 返回空，已认证且映射可用时为 `UNVERIFIED_SOURCE` |
| 已核实的来源与清单不符，包括版本、实例、账号或角色 | `SOURCE_MISMATCH` |
| 远端分量或对象版本所属对象不符、映射非当前或过期 | `OBJECT_MISMATCH`、`STALE` |
| 缺维护资格、全列读或维护写权限不足、行过滤、列掩码 | `MAINTENANCE_DENIED`、`ACCESS_DENIED`、`ROW_FILTER`、`COLUMN_MASK` |
| 零 UUID、非正对象代次 | `ObjectVersion` 构造报错，不产生键 |
| Worker 约束已变化、身份不符或无法核实 | 实际连接路径报 `SQLException`，页源传播 `JDBC_ERROR`，不得回退普通连接或发布 |

## 4. 测试与验收

运行号 `20261229T151655Z`。基线 526 项中 521 通过，5 跳过。T2 的 32 类 591 项中 586 通过，5 个相同跳过。T01、T02、T03、转发层、JDBC、MySQL 及独立身份场景见[验收记录](../../phase1/acceptance.md#p1-01-iteration)。实际使用 MySQL 8.0.41、PostgreSQL 18.7，另用受控认证、代次与故障注入。在双 Worker 上验证了实际任务重试及切换实例后拒绝。常规 T2 和另跑的认证类分开报告。

## 5. 技术决策与实现差异

D16、D22、D23 的落点包含核心认证链和 JDBC 派生句柄。固定配置只接受原生无覆盖 `ExtraCredentialProvider` 包装原生 `StaticCredentialProvider`、单端点 URL 和限定传输参数。角色按实际返回文本精确比较，无法证明相同即拒绝。实际生产构造器默认无核验器。M08 须在 Coordinator 与 Worker 同步注入管理员登记的来源，版本须随来源切换而更新。不能用服务器探测结果自动更新预期来源。

## 6. 遗留事项

- **P1-00** 已核对三项 JWK 基线同现错误，保留 I07。后续联合回归单独复测。
- **P1-02** 落实真实控制表签发、持久化失效、在途并发保护和 V1 隔离。当前只能证明编码、授权及原 T03 人工行数路径。
- **P1-03 第一验收点** 补 M08 双开关、工厂、关闭零统计库访问及 M21 真实 DDL、换源登记与重启联调。
- **P1-03 第二验收点** 补正式表过程授权与撤权、真实采集计划、聚合下推及不下推、失败零发布、同批次 TASK 重试、取消和全链资源回收。规划读取、选源及 NDV 另由 1.4、1.5 验收。

## 7. 文档更新

[设计映射](../../phase1/design-v1.md#m19)、[实施](../../phase1/implementation.md#branch-order)、[进度](../../phase1/progress.md#delta)和[验收](../../phase1/acceptance.md#p1-01-iteration)同步本轮实测。[D25 更新](../../phase1/decisions.md#scope-delivery)记录负责人确认的合入顺序及本次 CI 例外。原交接和旧测试保留，旧签名仅供追溯。

## 8. 交付结论

2026-12-30 负责人已确认交付 `45b2255bfcb8331910d42e54a6d1390825917b5a`，合入本地 `develop` 的提交为 `d99a5a87a796`。P1-02 获批从该合入点启动。

### 原送审请求（历史）

1. 按第 2 节确认送审范围，按[证据校验步骤](../../phase1/acceptance.md#p1-01-review-request)核对归档、T0 与两轮 T2。请单列 5 项既有跳过和基线同现的 3 项 JWK 错误，判断对本轮验收的影响。
2. 复核 W/R 同范围共享和 X 拒用、权限撤回，以及实际 Worker 连接重试。保持原实例时 COUNT 为 2，换到同名同结构的另一实例时须拒绝并关闭连接。按[固定输入](#vectors)核对 4 组各 282 字节的 K V2，并核对旧对象换源拒用。
3. 请给出通过或需整改的结论，列出待补证据与第 6 节后续联调的边界。待负责人确认后再固定交付 SHA 供 P1-02 接入。本次申请不包含集成、推送或下一步启动。
