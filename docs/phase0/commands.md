# 执行手册 · P0-v1

以下代码均为**待批准操作**。首次建立基线从 S01 开始。在同一 Bash 会话逐段运行，完成每段验收和实录再进入下一段。命令示例中的 `RUN` 由本次运行生成。复跑已保存的分支见文末。`operations.md` 是操作台账，单次查询的实际 SQL、session、时间和结果另随样本保存。

## S01　从设计提交建立新分支

收到确认后再打开 `bash --noprofile --norc`。先核对输入，任一 `test` 失败即停。将以下三份文档复制到新工作树后，在**新树**的 `operations.md` 登记确认原话及时间，再提交。

```bash
set -euo pipefail
SRC=/Users/yangyf/Documents/Codex/trino
BASE=dbe38e991110a12c90b899fe07137aa99ca4b0aa
BR=AQP/phase0-native
WT="$HOME/.codex/worktrees/aqp-phase0-native/trino"
cd "$SRC"
test "$(git rev-parse "$BASE^{commit}")" = "$BASE"
test -z "$(git branch --list "$BR")"
test ! -e "$WT"
shasum -a 256 -c <<'SUM'
368bef8589b4d2dd3f20ff48c0c6c110934798aba38e3c37bd0fa59fe0186d78  docs/hbo-design/design-v1.md
711d6f8d82c9fa7f3e46d5fa1dcca06fdece9a13eefdff38d79119020e16196d  docs/hbo-design/requirements.md
SUM
git worktree add -b "$BR" "$WT" "$BASE"
cd "$WT"
P="$WT/docs/phase0"
mkdir -p "$P/inputs"
cp "$SRC/docs/phase0/"{steps,commands,operations}.md "$P/"
cp "$SRC/docs/hbo-design/"{design-v1,requirements}.md "$P/inputs/"
test "$(git branch --show-current)" = "$BR"
test "$(git rev-parse HEAD)" = "$BASE"
```

Codex 执行时把新工作树挂到当前对话，记录该操作。在新树登记审批后，将 `steps.md` 顶部、版本表和 `operations.md` 当前状态改为“已确认”，注明台账条目，然后运行以下命令并登记输出。

```bash
git add -- docs/phase0
git diff --cached --check
git commit -m "Record the native HBO control protocol"
test "$(git rev-parse HEAD^)" = "$BASE"
git log -1 --format='%H %P %s'
```

## S02　实验环境

```bash
RUN=$(date -u +%Y%m%dT%H%M%SZ)
E="$P/runs/$RUN"
test ! -e "$E"
mkdir -p "$E"/{env,build,checks,data,b,diag,paired}
LAB=$(mktemp -d /private/tmp/trino-phase0.XXXXXXXX)
MY="phase0-mysql-$RUN"
export JAVA_HOME=$(/usr/libexec/java_home -v 25)
export PATH="$JAVA_HOME/bin:$PATH" TZ=UTC LC_ALL=C
MVN=(./mvnw -B -ntp -nsu "-Dmaven.repo.local=$LAB/m2")
{
  date -u
  sw_vers
  uname -m
  sysctl hw.memsize hw.ncpu
  ulimit -Sn
  ulimit -Hn
  df -h "$LAB" "$WT"
  java -version
  "${MVN[@]}" -v
  python3 --version
  python3 -c 'import sys; assert sys.version_info >= (3, 9)'
  docker version --format '{{.Client.Version}} {{.Server.Version}}'
  printf 'worktree=%s\nruntime=%s\nrun=%s\n' "$WT" "$LAB" "$RUN"
} > "$E/env/host.txt" 2>&1
fdlimit=$(ulimit -Sn)
if [[ "$fdlimit" != unlimited ]] && ((fdlimit < 4096)); then ulimit -Sn 4096; fi
ulimit -Sn >> "$E/env/host.txt"
python3 - <<'PY'
import socket
for port in (13306, 18080, 18081, 18082):
    with socket.socket() as s:
        s.bind(("127.0.0.1", port))
PY
# 首建选仓库 MySQL 测试的固定版本；复跑时传入首次留存的 digest。
IMAGE_REF=${PHASE0_MYSQL_IMAGE:-mysql:8.0.41}
docker pull --platform=linux/arm64 "$IMAGE_REF" > "$E/env/mysql-pull.txt" 2>&1
IMAGE=$(docker image inspect --format '{{index .RepoDigests 0}}' "$IMAGE_REF")
printf '%s\n' "$IMAGE" > "$E/env/mysql-image.txt"
docker image inspect --format '{{.Id}} {{.Os}}/{{.Architecture}}' "$IMAGE_REF" >> "$E/env/host.txt"
```

核对 arm64、JDK 版本、空闲端口、镜像平台及 4096 的文件描述符最低要求。专用 JVM 各用 2 GiB 堆，`ActiveProcessorCount=2` 控制 JVM 并行度，MySQL 限 2 CPU 和 1536 MiB，宿主另需操作系统、构建及 JVM 堆外空间。登记宿主上同时运行的负载，测量窗口内保持一致。若主机资源或 Docker 服务不具备，保留预检输出并暂停。[构建要求](../../README.md) · [系统检查](../../core/trino-main/src/main/java/io/trino/server/TrinoSystemRequirements.java) · [MySQL 测试镜像](../../plugin/trino-mysql/src/test/java/io/trino/plugin/mysql/TestingMySqlServer.java)

## S03　构建发行包与原有测试

```bash
"${MVN[@]}" -pl core/trino-server-core,plugin/trino-mysql,plugin/trino-tpcds -am \
  -DskipTests -Dair.check.skip-all=true install > "$E/build/maven.log" 2>&1
ART=485-SNAPSHOT
SERVER="$WT/core/trino-server-core/target/trino-server-core-$ART.tar.gz"
ZIPS=("$WT/plugin/trino-mysql/target/trino-mysql-$ART.zip" "$WT/plugin/trino-tpcds/target/trino-tpcds-$ART.zip")
shasum -a 256 "$SERVER" "${ZIPS[@]}" > "$E/build/artifacts.sha256"
TESTS=TestQueryManagerConfig,TestAdaptiveReorderPartitionedJoin,TestAdaptivePartitioning,TestAdaptivePlanner
"${MVN[@]}" -pl core/trino-main "-Dtest=$TESTS" test > "$E/build/tests.log" 2>&1
python3 - "$E/build" "$TESTS" <<'PY'
from pathlib import Path
import shutil, sys, xml.etree.ElementTree as ET
for name in sys.argv[2].split(","):
    f, = Path("core/trino-main/target/surefire-reports").glob("TEST-*." + name + ".xml")
    s = ET.parse(f).getroot().attrib
    assert int(s["tests"]) > int(s.get("skipped", 0)), s
    assert int(s["failures"]) == int(s["errors"]) == 0, s
    shutil.copy2(f, sys.argv[1])
PY
```

从 reactor 构建该提交的原生代码。`trino-server-core` 已含 filesystem exchange；只向发行包增加同次构建的 MySQL 和 TPC-DS 插件。核对实际归档摘要与测试报告。[发行包清单](../../core/trino-server-core/src/main/provisio/trino-core.xml) · [插件安装](../../docs/src/main/sphinx/installation/plugins.md)

## S04　启动集群，验证一次查询的证据

以下命令依次设置环境、准备采集器、运行冒烟查询。只在本轮生成随机测试密码。保存在 Git 的配置使用 Trino 环境变量引用。

```bash
(umask 077 && openssl rand -hex 24 > "$LAB/mysql-password")
export MYSQL_PASSWORD=$(cat "$LAB/mysql-password")
docker run -d --name "$MY" --platform=linux/arm64 --cpus=2 --memory=1536m \
  -p 127.0.0.1:13306:3306 -e MYSQL_RANDOM_ROOT_PASSWORD=yes \
  -e MYSQL_DATABASE=phase0 -e MYSQL_USER=phase0 -e MYSQL_PASSWORD "$IMAGE" \
  --innodb-stats-auto-recalc=OFF --innodb-stats-persistent-sample-pages=65535 \
  --default-time-zone=+00:00 > "$E/env/mysql-container-id.txt"
mysqlsql() {
  docker exec "$MY" sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u phase0 -D phase0 -B -e "$1"' sh "$1"
}
for ((i=0;i<120;i++)); do
  if mysqlsql 'SELECT 1' >/dev/null 2>&1; then break; fi
  sleep 1
done
mysqlsql 'SELECT VERSION(), @@time_zone, @@innodb_stats_auto_recalc, @@innodb_stats_persistent_sample_pages' > "$E/env/mysql.txt"
mkdir -p "$LAB/exchange"
for conn in mysql tpcds; do
  unzip -q "$WT/plugin/trino-$conn/target/trino-$conn-$ART.zip" -d "$LAB/plugin-$conn"
done
nodes=(coordinator worker1 worker2)
ports=(18080 18081 18082)
for i in 0 1 2; do
  n=${nodes[$i]}; dir="$LAB/$n"; cfg="$dir/etc"
  mkdir -p "$cfg/catalog"
  tar -xzf "$SERVER" --strip-components=1 -C "$dir"
  for conn in mysql tpcds; do
    jar=$(find "$LAB/plugin-$conn" -name "trino-$conn-$ART.jar" -type f)
    test -f "$jar"
    cp -R "$(dirname "$jar")" "$dir/plugin/$conn"
  done
  printf 'node.environment=phase0\nnode.id=phase0-%s\nnode.data-dir=%s/data\nnode.internal-address=127.0.0.1\n' \
    "$n" "$dir" > "$cfg/node.properties"
  role=false; if [[ "$n" = coordinator ]]; then role=true; fi
  cat > "$cfg/config.properties" <<EOF
coordinator=$role
http-server.http.port=${ports[$i]}
discovery.uri=http://127.0.0.1:18080
retry-policy=TASK
fault-tolerant-execution-task-memory=256MB
fault-tolerant-execution-coordinator-task-memory=256MB
EOF
  if [[ "$role" = true ]]; then printf 'node-scheduler.include-coordinator=false\n' >> "$cfg/config.properties"; fi
  cat > "$cfg/jvm.config" <<'EOF'
-server
-Xms2G
-Xmx2G
-XX:ActiveProcessorCount=2
-XX:+ExitOnOutOfMemoryError
-Djdk.attach.allowAttachSelf=true
-Duser.timezone=UTC
--add-modules=jdk.incubator.vector
EOF
  printf 'exchange-manager.name=filesystem\nexchange.base-directories=%s/exchange\n' "$LAB" > "$cfg/exchange-manager.properties"
  printf 'connector.name=tpcds\ntpcds.split-count=4\n' > "$cfg/catalog/tpcds.properties"
  cat > "$cfg/catalog/mysql.properties" <<'EOF'
connector.name=mysql
connection-url=jdbc:mysql://127.0.0.1:13306?useSSL=false&allowPublicKeyRetrieval=true
connection-user=phase0
connection-password=${ENV:MYSQL_PASSWORD}
metadata.cache-ttl=0s
statistics.enabled=true
EOF
  cp -R "$cfg" "$E/env/$n"
  "$dir/bin/launcher" start
done
```

同机三个进程读写同一个 exchange 路径。配置示例取自该版本的[部署文档](../../docs/src/main/sphinx/installation/deployment.md)和[本地 exchange 文档](../../docs/src/main/sphinx/admin/fault-tolerant-execution.md)。

从本手册的两个标记代码块提取 `collect.py` 和 `summary.py`。脚本作为批准协议的一部分保存，首次运行与复跑使用相同内容。

```bash
mkdir -p "$P/tools"
python3 - "$P" <<'PY'
import pathlib, re, sys
p = pathlib.Path(sys.argv[1])
doc = (p / "commands.md").read_text()
for name in ("collect.py", "summary.py"):
    pattern = r"^~~~python\n# " + re.escape(name) + r"\n(.*?)^~~~$"
    source, = re.findall(pattern, doc, re.M | re.S)
    (p / "tools" / name).write_text(source)
PY
# launcher start 是异步的。等待三个进程完成启动，再等 coordinator 看见两台 worker。
for port in "${ports[@]}"; do
  for ((i=0;i<180;i++)); do
    if curl -fsS "http://127.0.0.1:$port/v1/info" 2>/dev/null | jq -e '.starting == false' >/dev/null; then break; fi
    sleep 1
  done
  curl -fsS "http://127.0.0.1:$port/v1/info" | jq -e '.starting == false' >/dev/null
done
curl -fsS http://127.0.0.1:18080/v1/info > "$E/env/trino-info.json"
jq -e '.starting == false and .nodeVersion.version == "485-SNAPSHOT"' "$E/env/trino-info.json"
export PHASE0_COORD_PID=$(lsof -nP -tiTCP:18080 -sTCP:LISTEN | sort -u)
ps -p "$PHASE0_COORD_PID" -o pid=,time=,comm= > "$E/env/coordinator.txt"
query() { python3 "$P/tools/collect.py" "$E/$1" "$2" "$3"; }
nodesql='SELECT node_id, node_version, coordinator, state FROM system.runtime.nodes ORDER BY node_id'
nodecheck='length == 3 and all(.[]; .[1] == "485-SNAPSHOT" and .[3] == "active") and ([.[] | select(.[2])] | length) == 1'
for ((i=1;i<=30;i++)); do
  query "checks/discovery-$i" B "$nodesql"
  if jq -e "$nodecheck" "$E/checks/discovery-$i/rows.json" >/dev/null; then break; fi
  sleep 2
done
query checks/nodes B "$nodesql"
jq -e "$nodecheck" "$E/checks/nodes/rows.json"
query checks/session B 'SHOW SESSION'
query checks/task B 'SELECT count(*) FROM tpcds.tiny.item'
gzip -dc "$E/checks/task/info.json.gz" | jq -e '.finalQueryInfo and (.pruned == false) and (.stages.stages | length > 0) and .queryStats.peakTaskTotalMemory and .queryStats.totalCpuTime and .queryStats.planningTime'
```

冒烟时核对 `sample.json` 的 `queryId` 与 `info.json.gz` 内 `queryId`、`session.systemProperties`、`session.catalogProperties`。确认终态阶段中有非空的 `plan`。若 worker 尚未入群或证据不完整，记录输出并停在 S04。健康轮询属于本步骤，业务 SQL 不自动重试。单独运行的 `EXPLAIN` 有自己的 ID，用于组间核查。对实际动作，从业务 ID 的 `AdaptivePlanNode.initialPlan/currentPlan` 或同 ID 的原生日志取出初始和运行时计划，再用其完成阶段核对实际执行的一侧或分区数。

## S05　冻结输入

执行下列操作一次。MySQL 的 `phase0` schema 由新容器创建；CTAS 遇到同名表即停。数据规模、列顺序、字符串规范化和原生统计维护对所有组相同。`checksum` 对行序不敏感。[TPC-DS 生成器](../../docs/src/main/sphinx/connector/tpcds.md) · [校验函数](../../docs/src/main/sphinx/functions/aggregate.md)

```bash
mkdir -p "$P/sql/"{cal,holdout}
cat > "$P/sql/cal/S.sql" <<'SQL'
SELECT i_item_sk, i_brand_id FROM item
WHERE i_item_sk BETWEEN 1 AND 8 ORDER BY i_item_sk
SQL
cp testing/trino-product-tests/src/test/resources/sql-tests/testcases/tpcds/q52.sql "$P/sql/cal/Q.sql"
cat > "$P/sql/cal/D.sql" <<'SQL'
SELECT count(*) AS matches, sum(s.ss_quantity) AS units
FROM item i JOIN store_sales s ON i.i_item_sk = s.ss_item_sk
SQL
# H1 是同模板的未来参数，H2 使用另一条仓库 TPC-DS SQL。
sed 's/"i_manager_id" = 1/"i_manager_id" = 2/' "$P/sql/cal/Q.sql" > "$P/sql/holdout/H1.sql"
rg -q '"i_manager_id" = 2' "$P/sql/holdout/H1.sql"
cp testing/trino-product-tests/src/test/resources/sql-tests/testcases/tpcds/q55.sql "$P/sql/holdout/H2.sql"
cat > "$P/inputs/workload.csv" <<'CSV'
event_time_utc,split,template,path
2020-01-01T00:00:00Z,cal,S,sql/cal/S.sql
2020-01-01T00:01:00Z,cal,Q52,sql/cal/Q.sql
2020-01-01T00:02:00Z,cal,D,sql/cal/D.sql
2020-01-01T00:10:00Z,holdout,Q52,sql/holdout/H1.sql
2020-01-01T00:11:00Z,holdout,Q55,sql/holdout/H2.sql
CSV
(cd "$P" && shasum -a 256 sql/cal/*.sql sql/holdout/*.sql inputs/workload.csv > inputs/workload.sha256)
date -u > "$E/env/workload-frozen.txt"
tables=(date_dim item store_sales)
columns=(d_date_sk,d_year,d_moy i_item_sk,i_manager_id,i_brand_id,i_brand ss_sold_date_sk,ss_item_sk,ss_ext_sales_price,ss_quantity)
selects=('d_date_sk,d_year,d_moy' 'i_item_sk,i_manager_id,i_brand_id,CAST(rtrim(i_brand) AS varchar(50)) AS i_brand' 'ss_sold_date_sk,ss_item_sk,ss_ext_sales_price,ss_quantity')
fingerprint() {
  local dest=$1
  for i in 0 1 2; do
    local t=${tables[$i]} cols=${columns[$i]}
    query "$dest/$t" B "SELECT count(*), to_hex(checksum(ROW($cols))) FROM mysql.phase0.$t"
    query "$dest/$t-stats" B "SHOW STATS FOR mysql.phase0.$t"
  done
}
for i in 0 1 2; do
  t=${tables[$i]}; cols=${columns[$i]}; projection=${selects[$i]}
  query "data/load-$t" B "CREATE TABLE mysql.phase0.$t AS SELECT $projection FROM tpcds.sf1.$t"
  query "data/source-$t" B "SELECT count(*), to_hex(checksum(ROW($cols))) FROM (SELECT $projection FROM tpcds.sf1.$t) src"
  query "data/ddl-$t" B "SHOW CREATE TABLE mysql.phase0.$t"
done
mysqlsql 'ANALYZE TABLE phase0.date_dim, phase0.item, phase0.store_sales' > "$E/data/native-analyze.tsv"
awk -F '\t' '$3=="status" && $4=="OK" {ok++} END {exit ok!=3}' "$E/data/native-analyze.tsv"
fingerprint data/before
for t in "${tables[@]}"; do
  cmp "$E/data/source-$t/rows.json" "$E/data/before/$t/rows.json"
done
# 用同一生成器投影独立算出校准查询的参考结果。
cte="WITH date_dim AS (SELECT ${selects[0]} FROM tpcds.sf1.date_dim),
item AS (SELECT ${selects[1]} FROM tpcds.sf1.item),
store_sales AS (SELECT ${selects[2]} FROM tpcds.sf1.store_sales)"
for t in S Q D; do
  query "data/reference-$t" B "$cte $(cat "$P/sql/cal/$t.sql")"
done
```

核对 `native-analyze.tsv` 中三张表各自返回 `status / OK`。登记当前原生统计条件为“导入后一次 InnoDB `ANALYZE TABLE`，无额外直方图”。从此到 S08 完成，专属库只接收实验读取。回放切点为 `2020-01-01T00:10:00Z`，等于切点的事件进入留出集。该时间轴是实验输入，实际操作时间见台账。

## S06　原生 B 的自然波动

```bash
plan() {
  local path=$1 profile=$2 t=$3
  query "$path" "$profile" "EXPLAIN (TYPE DISTRIBUTED, FORMAT TEXT) $(cat "$P/sql/cal/$t.sql")"
}
sample() {
  local path=$1 profile=$2 t=$3
  query "$path" "$profile" "$(cat "$P/sql/cal/$t.sql")"
  cmp "$E/$path/rows.sha256" "$E/data/reference-$t/rows.sha256"
  if [[ "$t" = S ]]; then cmp "$E/$path/rows.json" "$E/data/reference-S/rows.json"; fi
}
for t in S Q; do plan "b/plans/$t" B "$t"; done
for r in 1 2; do for t in S Q; do sample "b/warm/$r/$t" B "$t"; done; done
for ((r=1;r<=20;r++)); do
  for t in S Q; do sample "b/measure/$r/$t" B "$t"; done
done
python3 "$P/tools/summary.py" "$E" b > "$E/b/summary.json"
```

核查每个模板的 20 次计量、结果和必需指标。记录 min、P50、P95、max、MAD。整段保持热缓存和串行访问，预热另存。S 的返回顺序由唯一键确定，Q 保留原始返回行及可容纳排序并列的行多重集。若 `LIMIT` 边界并列改变了返回行，结果核对失败，暂停。S06 通过后才执行下段。

## S07　受控正反例与单动作

```bash
for g in dB dJ dP dA; do
  for t in D S; do plan "diag/plans/$g/$t" "$g" "$t"; done
  for r in 1 2; do for t in D S; do sample "diag/warm/$g/$r/$t" "$g" "$t"; done; done
  for r in 1 2 3; do for t in D S; do sample "diag/measure/$g/$r/$t" "$g" "$t"; done; done
done
```

采集器对四个 `d` 组统一采用初始分区数 4、目标 16、分区压力 64 kB/任务、原构建侧门槛 1 kB、大小比 1.5，关闭 MySQL Join 下推，指定分区 Join 和书写顺序。D 的右输入为事实表，S 无 Join。这里只预登记其用途，是否触发由终态证据判定。诊断启用 `debug_adaptive_planner`，正式计时采用默认关闭值。

逐例打开 `diag/plans/<组>/<模板>/rows.json`，用以下命令从同次业务执行的终态展开阶段与动作。将检查结果逐条写入 `$E/diag/actions.tsv`，字段为 `sample、queryId、group、template、initial_plan_path、stage/fragment、action、before、after、final_plan_path、result_sha256、reason`。Join 和分区数分别填“已执行 / 无触发 / 证据不足”。附上证明变化的输入表或分区数。ID 重编号本身不足以证明动作。诊断通过须至少有一个“已执行”、一个开关打开的“无触发”，两个单动作组均有可复核的结果。证据不足时停下核对。

```bash
# 对每一条 diag/measure 的样本执行同样的抽取。
for f in "$E"/diag/measure/*/*/*/info.json.gz; do
  out=${f%/info.json.gz}
  gzip -dc "$f" | jq '[.stages.stages[] | {stageId,state,plan,subStages}]' > "$out/stages.json"
done
```

## S08　原生 A 与同轮 B

```bash
for g in B A; do for t in S Q; do plan "paired/plans/$g/$t" "$g" "$t"; done; done
for r in 1 2; do
  for t in S Q; do for g in B A; do sample "paired/warm/$r/$t/$g" "$g" "$t"; done; done
done
for ((r=1;r<=20;r++)); do
  order=(B A); if ((r % 2 == 0)); then order=(A B); fi
  for t in S Q; do for g in "${order[@]}"; do sample "paired/measure/$r/$t/$g" "$g" "$t"; done; done
done
fingerprint data/after
for t in "${tables[@]}"; do
  for suffix in '' '-stats'; do
    cmp "$E/data/before/$t$suffix/rows.sha256" "$E/data/after/$t$suffix/rows.sha256"
  done
done
python3 "$P/tools/summary.py" "$E" paired > "$E/paired/summary.json"
```

核查 B/A 的 `EXPLAIN` 中对应的扫描、谓词、Join 顺序、左右输入、分布和交换结构，允许生成的 ID 不同。每个业务查询还有各自的终态计划。对 `paired/measure/*/*/*/info.json.gz` 按 S07 的证据口径填写 `$E/paired/actions.tsv`。两项均开而无触发时照实记录。发生计划结构、统计、结果或采样偏差即停，保留全部已运行样本。

## S09　保存、独立复算与复跑

1. 在 `$E/report.md` 按 `steps.md` 的验收表记录实际版本、资源、数据及 SQL 摘要，B 波动、B/A 配对结果、失败和重试、网络计数语义、诊断正反例及证据链接。汇总同步列出整批客户端时间与 CPU；用首发至末条取尽的墙钟跨度说明整批历时，另列查询时间之和。失败尝试保留各自的目录、错误及操作记录。
2. 检查所有实测工作项的 `sample.json`，正式区只有 `sql/cal/S.sql`、`sql/cal/Q.sql` 的原文，诊断区只有 D/S；查 `request.sql` 和工作负载清单，留出 SQL 的执行次数必须为 0。用同次 `queryId` 的终态 stage 与原生日志核对动作，完成 `actions.tsv`。运行下面的摘要、提交及独立复算命令。
3. 用刚导出的脚本与 SQL 在同一冻结环境复跑 S、Q 的 B/A 各一次和诊断 D/S 的 `dA` 各一次。核对结果摘要、初始结构、指标可读性、正反例动作。若 S07 的正例仅出现在 `dJ` 或 `dP`，额外重放**那份已登记的样本组合**。复跑证据单列，排除在前述 20 轮之外。这一步验证同一环境下另一份检出可执行。
4. 保存日志，正常停止这次创建的节点和容器，在台账逐项标记完成、受阻或取消。第二次提交加入复跑证据与验收记录。最终提交号由 `git log -1` 读出并交付；分支内的收据引用前一笔证据提交，避免文件自引用。

```bash
(cd "$P" && shasum -a 256 -c inputs/workload.sha256)
# hashes 列出本次 runs 目录内除清单自身以外的证据；运行目录不含临时安装包。
hashes() {
  (cd "$1" && python3 - <<'PY'
from hashlib import sha256
from pathlib import Path
for f in sorted(Path(".").rglob("*")):
    if f.is_file() and f != Path("SHA256SUMS"):
        print(sha256(f.read_bytes()).hexdigest(), " " + f.as_posix())
PY
  )
}
hashes "$E" > "$E/SHA256SUMS"
(cd "$E" && shasum -a 256 -c SHA256SUMS > /dev/null)
git add -- docs/phase0
git diff --cached --check -- docs/phase0/steps.md docs/phase0/commands.md docs/phase0/operations.md docs/phase0/tools
git commit -m "Save native Trino control measurements"
EVIDENCE=$(git rev-parse HEAD)
mkdir "$LAB/review"
git archive "$EVIDENCE" docs/phase0 | tar -x -C "$LAB/review"
COPY="$LAB/review/docs/phase0"
(cd "$COPY/runs/$RUN" && shasum -a 256 -c SHA256SUMS > /dev/null)
for series in b paired; do
  python3 "$COPY/tools/summary.py" "$COPY/runs/$RUN" "$series" | cmp - "$E/$series/summary.json"
done
for g in B A dA; do
  cases=(S Q); if [[ "$g" = dA ]]; then cases=(D S); fi
  for t in "${cases[@]}"; do
    sql=$(cat "$COPY/sql/cal/$t.sql")
    python3 "$COPY/tools/collect.py" "$E/replay/plans/$g/$t" "$g" "EXPLAIN (TYPE DISTRIBUTED, FORMAT TEXT) $sql"
    python3 "$COPY/tools/collect.py" "$E/replay/samples/$g/$t" "$g" "$sql"
    cmp "$E/replay/samples/$g/$t/rows.sha256" "$COPY/runs/$RUN/data/reference-$t/rows.sha256"
  done
done
```

若需要重放已登记的单动作正例，在上段完成后从 `diag/actions.tsv` 取其 `g=dJ` 或 `g=dP`、`t=D`，沿用循环内四行命令，使用独立的 `replay/.../$g/$t` 目录。逐例复核实际动作后再收尾。

```bash
for n in "${nodes[@]}"; do
  "$LAB/$n/bin/launcher" stop
  python3 - "$LAB/$n" "$E/env/$n" <<'PY'
import gzip, os, pathlib, sys
log, = pathlib.Path(sys.argv[1]).rglob("server.log")
for part in sorted(log.parent.glob("server.log*")):
    data = part.read_bytes()
    if data.startswith(b"\x1f\x8b"):
        data = gzip.decompress(data)
    name = part.name.removesuffix(".gz") + ".gz"
    with gzip.open(pathlib.Path(sys.argv[2]) / name, "wb") as f:
        f.write(data.replace(os.environ["MYSQL_PASSWORD"].encode(), b"[redacted]"))
PY
done
docker stop "$MY"
# 将复跑结果、EVIDENCE 和逐步验收结论追加到 report.md 和 operations.md 后重新出清单。
hashes "$E" > "$E/SHA256SUMS"
git add -- docs/phase0
git commit -m "Verify replay of the native control branch"
test "$(git branch --show-current)" = "$BR"
git merge-base --is-ancestor "$BASE" HEAD
git diff --exit-code "$BASE" HEAD -- . ':(exclude)docs/phase0/**'
test -z "$(git status --porcelain)"
mkdir "$LAB/sealed"
git archive HEAD docs/phase0 | tar -x -C "$LAB/sealed"
(cd "$LAB/sealed/docs/phase0/runs/$RUN" && shasum -a 256 -c SHA256SUMS > /dev/null)
git log -1 --format='%H %P %s'
```

**从已保存分支完整复跑。** 在一个新的空目录路径上使用 `git worktree add --detach <新工作树> <交付的最终SHA>`（Codex 使用 `$HOME/.codex/worktrees/<新名>/trino`）。保持已归档的运行目录只读。在新树设 `WT` 为其绝对路径、`P="$WT/docs/phase0"`、`PHASE0_MYSQL_IMAGE` 为原 `env/mysql-image.txt` 中的 digest，并 `export PHASE0_MYSQL_IMAGE`。按 S02–S08 用新的 `RUN`、专属运行目录和 schema 从头复现，校对原始工作负载摘要、数据/统计指纹、Trino 构建输入、结果与动作，使用本轮实测波动解释耗时差异。复跑过程中若环境、制品或统计不同，记录差异并按审批流程处理。S09 的导出复跑与这项从零重建在报告中分别说明。

## 采集器及复算代码

采集器每次只提交一条语句，沿 `nextUri` 取尽结果，随后按相同身份读取该 `queryId` 的完整终态信息。原始行序、多重集摘要、初始计划查询与业务查询分别归档，采集文件不覆盖旧样本。[客户端协议](../../docs/src/main/sphinx/develop/client-protocol.md) · [终态查询资源](../../core/trino-main/src/main/java/io/trino/server/QueryResource.java) · [阶段结构](../../core/trino-main/src/main/java/io/trino/execution/StagesInfo.java)

~~~python
# collect.py
import gzip
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
from datetime import datetime, timezone
from urllib.request import Request, urlopen

out, group, sql = Path(sys.argv[1]), sys.argv[2], sys.argv[3].strip().rstrip(";").strip()
out.mkdir(parents=True, exist_ok=False)
(out / "request.sql").write_text(sql + "\n")
flags = {"B": (False, False, False), "J": (True, True, False),
         "P": (True, False, True), "A": (True, True, True)}
aqp, join, part = flags[group.removeprefix("d")]
session = {"retry_policy": "TASK",
           "fault_tolerant_execution_adaptive_query_planning_enabled": str(aqp).lower(),
           "fault_tolerant_execution_adaptive_join_reordering_enabled": str(join).lower(),
           "fault_tolerant_execution_runtime_adaptive_partitioning_enabled": str(part).lower()}
if group.startswith("d"):
    session.update({
        "mysql.join_pushdown_enabled": "false",
        "join_distribution_type": "PARTITIONED", "join_reordering_strategy": "NONE",
        "fault_tolerant_execution_min_partition_count": "4",
        "fault_tolerant_execution_max_partition_count": "4",
        "fault_tolerant_execution_runtime_adaptive_partitioning_partition_count": "16",
        "fault_tolerant_execution_runtime_adaptive_partitioning_max_task_size": "64kB",
        "fault_tolerant_execution_adaptive_join_reordering_min_size_threshold": "1kB",
        "fault_tolerant_execution_adaptive_join_reordering_size_difference_ratio": "1.5",
        "debug_adaptive_planner": "true"})
headers = {"X-Trino-User": "phase0", "X-Trino-Source": "phase0",
           "X-Trino-Catalog": "mysql", "X-Trino-Schema": "phase0",
           "X-Trino-Time-Zone": "UTC", "Content-Type": "text/plain; charset=utf-8",
           "X-Trino-Session": ",".join(f"{k}={v}" for k, v in session.items())}
url = "http://127.0.0.1:18080"

def fetch(uri, data=None):
    with urlopen(Request(uri, data=data, headers=headers), timeout=90) as response:
        return json.load(response)

def encode(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode()

def cpu_seconds():
    pid = os.environ["PHASE0_COORD_PID"]
    raw = subprocess.check_output(["ps", "-p", pid, "-o", "time="], text=True).strip()
    days, sep, clock = raw.rpartition("-")
    seconds = int(days) * 86400 if sep else 0
    return seconds + sum(float(v) * 60**n for n, v in enumerate(reversed(clock.split(":"))))

def utc():
    return datetime.now(timezone.utc).isoformat()

sample = {"group": group, "session": session, "started": utc(), "queryId": None}
rows, columns = [], []
try:
    cpu0 = cpu_seconds()
    start = time.monotonic_ns()
    page = fetch(url + "/v1/statement", sql.encode())
    sample["queryId"] = page["id"]
    while True:
        assert page["id"] == sample["queryId"]
        if "columns" in page and page["columns"] is not None:
            columns = page["columns"]
        rows.extend(page.get("data") or [])
        if not page.get("nextUri") or page.get("error"):
            break
        page = fetch(page["nextUri"])
    sample["clientMs"] = (time.monotonic_ns() - start) / 1e6
    sample["resultConsumed"] = utc()
    sample["coordinatorCpuSeconds"] = cpu_seconds() - cpu0
    (out / "rows.json").write_bytes(encode(rows) + b"\n")
    (out / "columns.json").write_bytes(encode(columns) + b"\n")
    digest = hashlib.sha256(b"\n".join(sorted(map(encode, rows)))).hexdigest()
    (out / "rows.sha256").write_text(digest + "\n")
    if page.get("error"):
        sample["statementError"] = page["error"]
    for _ in range(60):
        info = fetch(url + "/v1/query/" + sample["queryId"])
        if info.get("finalQueryInfo"):
            break
        time.sleep(1)
    payload = encode(info).replace(os.environ["MYSQL_PASSWORD"].encode(), b"[redacted]")
    with gzip.open(out / "info.json.gz", "wb") as f:
        f.write(payload)
    assert info["queryId"] == sample["queryId"] and info["finalQueryInfo"], sample["queryId"]
    assert not page.get("error") and info["state"] == "FINISHED", info["state"]
    for key, expected in session.items():
        if "." in key:
            catalog, prop = key.split(".", 1)
            actual = info["session"]["catalogProperties"][catalog][prop]
        else:
            actual = info["session"]["systemProperties"][key]
        assert actual.lower() == expected.lower(), (key, actual, expected)
    sample["status"] = "ok"
except Exception as error:
    sample["status"], sample["error"] = "failed", repr(error)
    raise
finally:
    sample["ended"] = utc()
    (out / "sample.json").write_bytes(encode(sample) + b"\n")
~~~

以下复算读取每个样本的原始文件。每模板单列计数、范围、分位数和 MAD。配对结果使用同一轮同一 SQL 的客户端耗时；等权值取各模板 20 个 `(A−B)/B` 均值后再对模板取算术平均。`batchSpanSeconds` 包含本串行实验的采集间隙，`sumClientMs` 是查询耗时之和，含义分别保留。

~~~python
# summary.py
from datetime import datetime
import gzip
import json
from math import ceil
from pathlib import Path
import re
from statistics import mean, median
import sys

root, series = Path(sys.argv[1]), sys.argv[2]
assert series in ("b", "paired")
ph = root.parent.parent
groups = ("B",) if series == "b" else ("B", "A")
time_units = {"ns": 1e-9, "us": 1e-6, "µs": 1e-6, "μs": 1e-6, "ms": .001,
              "s": 1, "m": 60, "h": 3600, "d": 86400}
byte_units = {k: 1024**n for n, k in enumerate(("b", "kb", "mb", "gb", "tb", "pb"))}

def quantity(value, units):
    m = re.fullmatch(r"([0-9.]+)\s*([a-zµμ]+)", value.strip().lower())
    if not m or m[2] not in units:
        raise ValueError(f"unknown unit in {value}")
    return float(m[1]) * units[m[2]]

def describe(values):
    ordered = sorted(values)
    med = median(ordered)
    return {"n": len(ordered), "min": ordered[0], "p50": ordered[ceil(.5*len(ordered))-1],
            "p95": ordered[ceil(.95*len(ordered))-1], "max": ordered[-1],
            "mad": median(abs(v-med) for v in ordered)}

result, relative, starts, ends = {}, [], [], []
sum_ms = sum_cpu = 0
for t in ("S", "Q"):
    times = {}
    for group in groups:
        all_metrics = []
        for r in range(1, 21):
            d = root / series / "measure" / str(r) / t
            if series == "paired":
                d /= group
            sample = json.loads((d / "sample.json").read_bytes())
            assert sample["status"] == "ok" and sample["group"] == group, str(d)
            assert (d / "request.sql").read_text().strip() == (ph / "sql/cal" / (t+".sql")).read_text().strip().rstrip(";").strip(), str(d)
            assert (d / "rows.sha256").read_bytes() == (root / "data" / ("reference-"+t) / "rows.sha256").read_bytes()
            with gzip.open(d / "info.json.gz") as f:
                info = json.load(f)
            assert info["queryId"] == sample["queryId"] and not info["pruned"]
            assert any(s.get("plan") for s in info["stages"]["stages"]), str(d)
            q = info["queryStats"]
            metrics = {"clientMs": sample["clientMs"], "coordinatorCpuS": sample["coordinatorCpuSeconds"]}
            for key in ("elapsedTime", "queuedTime", "planningTime", "executionTime",
                        "totalCpuTime", "failedCpuTime", "planningCpuTime"):
                metrics[key+"S"] = quantity(q[key], time_units)
            for key in ("peakTaskTotalMemory", "internalNetworkInputDataSize"):
                metrics[key+"Bytes"] = quantity(q[key], byte_units)
            all_metrics.append(metrics)
            sum_ms += metrics["clientMs"]
            sum_cpu += metrics["totalCpuTimeS"]
            starts.append(datetime.fromisoformat(sample["started"]))
            ends.append(datetime.fromisoformat(sample["resultConsumed"]))
        times[group] = [m["clientMs"] for m in all_metrics]
        result[t+"/"+group] = {k: describe([m[k] for m in all_metrics]) for k in all_metrics[0]}
    if series == "paired":
        pairs = list(zip(times["B"], times["A"]))
        result[t+"/A-B_ms"] = [a-b for b, a in pairs]
        relative.append(mean((a-b)/b for b, a in pairs))
if relative:
    result["templateEqualMeanRelativeChange"] = mean(relative)
result.update(sumClientMs=sum_ms, totalCpuSeconds=sum_cpu,
              batchSpanSeconds=(max(ends)-min(starts)).total_seconds())
print(json.dumps(result, sort_keys=True, indent=2))
~~~

复算器对已通过批次要求计数齐全。台账另外汇总所有受阻尝试及错误，以全部实际提交的业务查询作为失败率分母。若出现缺测或失败，先保存现场并履行偏差审批，再决定可比较的批次。
