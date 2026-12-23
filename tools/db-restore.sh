#!/usr/bin/env bash
# ============================================================================
# 恢复：把一个备份目录恢复到指定库（可以是新库，用于演练；也可以是原库，用于真灾备）
#
#   MYSQL_ROOT_PASSWORD=xxx bash tools/db-restore.sh backup/20261022 plm_restore_drill
#   MYSQL_ROOT_PASSWORD=xxx bash tools/db-restore.sh backup/20261022 ai_plm --force
#
# 参数：<备份目录> <目标库> [--force]
#
# ★ 默认拒绝覆盖已存在的库：
#   恢复演练最危险的失误是"本来要恢复到 plm_drill，手滑写成了 ai_plm"。
#   一次 mysqldump 恢复会把生产库**整库覆盖**，且不可撤销。
#   所以目标库存在时必须显式加 --force；演练脚本永远用新的临时库名。
# ============================================================================
set -euo pipefail

BACKUP="${1:?用法: db-restore.sh <备份目录> <目标库> [--force]}"
TARGET="${2:?缺少目标库名}"
FORCE="${3:-}"
CONTAINER="${PLM_MYSQL_CONTAINER:-plm-mysql-dev}"
PASS="${MYSQL_ROOT_PASSWORD:-}"

[[ -f "$BACKUP/db.sql.gz" ]] || { echo "备份不完整：缺 db.sql.gz" >&2; exit 1; }
[[ -n "$PASS" ]] || { echo "缺少 MYSQL_ROOT_PASSWORD 环境变量" >&2; exit 1; }

exists=$(docker exec -e MYSQL_PWD="$PASS" "$CONTAINER" mysql -h127.0.0.1 -uroot -N -B -e \
    "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='$TARGET'")

if [[ "$exists" != "0" && "$FORCE" != "--force" ]]; then
    echo "目标库 $TARGET 已存在。这会**整库覆盖**，不可撤销。" >&2
    echo "确认要覆盖请加 --force；做演练请换一个不存在的库名。" >&2
    exit 2
fi

echo "[1/3] 校验备份完整性"
want=$(grep '^db_sha256=' "$BACKUP/manifest.txt" | cut -d= -f2)
got=$(sha256sum "$BACKUP/db.sql.gz" | cut -d' ' -f1)
if [[ -n "$want" && "$want" != "$got" ]]; then
    echo "校验和不一致：清单 $want / 实际 $got —— 备份文件已损坏，拒绝恢复" >&2
    exit 3
fi

echo "[2/3] 建库并导入 $TARGET"
docker exec -e MYSQL_PWD="$PASS" "$CONTAINER" mysql -h127.0.0.1 -uroot -e \
    "DROP DATABASE IF EXISTS \`$TARGET\`; CREATE DATABASE \`$TARGET\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
gunzip -c "$BACKUP/db.sql.gz" | docker exec -i -e MYSQL_PWD="$PASS" "$CONTAINER" \
    mysql -h127.0.0.1 -uroot --default-character-set=utf8mb4 "$TARGET"

echo "[3/3] 恢复完成：$TARGET"
docker exec -e MYSQL_PWD="$PASS" "$CONTAINER" mysql -h127.0.0.1 -uroot -N -B -e \
    "SELECT CONCAT('表数 = ', COUNT(*)) FROM information_schema.tables WHERE table_schema='$TARGET'"

if [[ -f "$BACKUP/vault.tar.gz" && "${PLM_RESTORE_VAULT:-}" == "1" ]]; then
    dest="${PLM_VAULT_ROOT:?恢复文件仓库需要 PLM_VAULT_ROOT}"
    mkdir -p "$dest"
    tar -xzf "$BACKUP/vault.tar.gz" -C "$dest"
    echo "文件仓库已解压到 $dest"
fi
