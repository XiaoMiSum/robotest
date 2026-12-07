#!/usr/bin/env bash
# AI UI 双路径迁移验证（WP-1.1）
#
# 覆盖三条路径：
#   1. 新库：从全量基线 db/schema.sql 初始化；
#   2. 回退：按迁移脚本「回滚说明」降级到上一版结构；
#   3. 存量库升级：在降级后的结构上按版本升序执行增量迁移，回到当前结构。
#
# 依赖本地 Docker PostgreSQL（默认容器 pgvector / 用户 postgres）。
# 全部操作在临时库 aiui_mig_verify 中完成，结束后删除，不触碰业务库。
#
# 用法：
#   bash scripts/db/verify-ai-ui-migration.sh
#   CONTAINER=my-pg PGUSER=postgres bash scripts/db/verify-ai-ui-migration.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
CONTAINER="${CONTAINER:-pgvector}"
PGUSER="${PGUSER:-postgres}"
DB="${DB:-aiui_mig_verify}"
SCHEMA="$ROOT/server/src/main/resources/db/schema.sql"
MIGRATION_DIR="$ROOT/server/src/main/resources/db/migration"
MIGRATIONS=(
  "$MIGRATION_DIR/V20261127000000__ai_ui_testing.sql"
  "$MIGRATION_DIR/V20261129000000__ui_verdict_writeback.sql"
  "$MIGRATION_DIR/V20261204000000__ui_screenshot_cleanup.sql"
  "$MIGRATION_DIR/V20261206000000__ui_verdict_review.sql"
)

psql_admin() {
  docker exec -i "$CONTAINER" psql -U "$PGUSER" -d postgres -v ON_ERROR_STOP=1 -q "$@"
}

psql_db() {
  docker exec -i "$CONTAINER" psql -U "$PGUSER" -d "$DB" -v ON_ERROR_STOP=1 -q "$@"
}

assert_count() {
  local sql="$1" expected="$2" label="$3" got
  got="$(psql_db -Atc "$sql")"
  if [[ "$got" != "$expected" ]]; then
    echo "FAIL: ${label}（期望 $expected，实际 ${got:-<空>}）" >&2
    exit 1
  fi
  echo "  ok: $label"
}

CURRENT_TABLES_SQL="'ft_environment','ft_preset_actions','ui_action_log','ui_screenshot_cleanup','ui_verdict_review','ai_runner_instance'"
CURRENT_COLUMNS_SQL="VALUES ('ai_task','abort_meta'),('ft_plan','environment_id'),('ft_plan_execution_record','source'),('ft_plan_execution_record','execution_id')"
CURRENT_INDEXES_SQL="'uk_ai_task_ui_running_plan','idx_ft_plan_environment_id','uk_ft_plan_execution_record_node_execution','uk_ui_screenshot_cleanup_ref','uk_ui_verdict_review_record'"

count_tables() {
  psql_db -Atc "SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name IN ($CURRENT_TABLES_SQL)"
}
count_columns() {
  psql_db -Atc "SELECT count(*) FROM ($CURRENT_COLUMNS_SQL) AS c(t, col) JOIN information_schema.columns ic ON ic.table_schema='public' AND ic.table_name=c.t AND ic.column_name=c.col"
}
count_indexes() {
  psql_db -Atc "SELECT count(*) FROM pg_indexes WHERE schemaname='public' AND indexname IN ($CURRENT_INDEXES_SQL)"
}

assert_current() {
  local label="$1"
  [[ "$(count_tables)" == "6" ]] || { echo "FAIL: $label 缺少新表" >&2; exit 1; }
  [[ "$(count_columns)" == "4" ]] || { echo "FAIL: $label 缺少扩展列" >&2; exit 1; }
  [[ "$(count_indexes)" == "5" ]] || { echo "FAIL: $label 缺少索引" >&2; exit 1; }
  echo "  ok: ${label}（6 表 / 4 扩展列 / 5 索引）"
}

assert_baseline() {
  local label="$1"
  [[ "$(count_tables)" == "0" ]] || { echo "FAIL: $label 仍有新表" >&2; exit 1; }
  [[ "$(count_columns)" == "0" ]] || { echo "FAIL: $label 仍有扩展列" >&2; exit 1; }
  [[ "$(count_indexes)" == "0" ]] || { echo "FAIL: $label 仍有索引" >&2; exit 1; }
  echo "  ok: ${label}（新表 / 扩展列 / 索引均已回退）"
}

rollback_sql() {
  # 仅取脚本中显式注释掉的回滚语句，去掉行首 "-- " 后执行。
  sed -nE 's/^-- ((DROP|ALTER|COMMENT) .*)$/\1/p' "$1"
}

cleanup() {
  psql_admin -c "DROP DATABASE IF EXISTS $DB WITH (FORCE);" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "[0/4] 准备临时库 $DB"
cleanup
psql_admin -c "CREATE DATABASE $DB"

echo "[1/4] 新库：执行全量基线 schema.sql"
psql_db -f - < "$SCHEMA"
assert_count "SELECT count(*) FROM pg_extension WHERE extname='vector'" "1" "pgvector 扩展已安装"
assert_current "全量基线结构"

echo "[2/4] 回退：按版本逆序执行回滚语句"
for ((i=${#MIGRATIONS[@]}-1; i>=0; i--)); do
  echo "  rollback $(basename "${MIGRATIONS[$i]}")"
  rollback_sql "${MIGRATIONS[$i]}" | psql_db -f -
done
assert_baseline "降级后结构"

echo "[3/4] 存量库升级：按版本升序执行增量迁移"
for migration in "${MIGRATIONS[@]}"; do
  echo "  apply $(basename "$migration")"
  psql_db -f - < "$migration"
done
assert_current "增量迁移后结构"

echo "[4/4] 通过：全量基线初始化、回退、增量升级三路径均成功"
