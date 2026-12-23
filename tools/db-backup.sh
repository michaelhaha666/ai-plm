#!/usr/bin/env bash
# ============================================================================
# 备份：MySQL 逻辑备份 + 文件仓库归档 + 校验和清单
#
# 两种模式（自动识别）：
#   ① docker exec 模式（默认）：
#        MYSQL_ROOT_PASSWORD=xxx bash tools/db-backup.sh plm-mysql-dev ai_plm backup/20261022
#        MYSQL_ROOT_PASSWORD=xxx bash tools/db-backup.sh plm-mysql-dev ai_plm out /data/vault
#   ② 直连模式（设了 MYSQL_HOST 就走这条）：
#        MYSQL_HOST=mysql MYSQL_PASSWORD=xxx bash tools/db-backup.sh - ai_plm /backup /vault
#      ★ 为什么备份容器用直连而不是挂 docker.sock：
#        挂 docker.sock = 把宿主机的 docker 控制权交给了这个容器，
#        等价于给了它 root。为了跑一次 mysqldump 犯不上。
#
# 参数：<mysql容器|-> <库名> <输出目录> [vault 目录（可选）]
#
# ★ 为什么必须有 manifest：
#   只产出 db.sql.gz 的备份是**无法验收的** —— 文件存在、大小正常、解压不报错，
#   但恢复后少了几张表或几万行，谁也不会发现，直到真的要用它。
#   manifest 记录"备份那一刻"的表数与每表行数、迁移版本、文件数与字节数，
#   恢复演练（tools/verify_dr.py）拿它与恢复后的库逐项比对。
#
# ★ 为什么用 MYSQL_PWD 而不是 -p：
#   `-p密码` 会出现在进程列表里（同机任何用户 ps 就能看到），
#   而 MYSQL_PWD 只进子进程环境。两者都不完美，但后者泄漏面小得多。
#   真正的生产应该用 --defaults-extra-file 指向 600 权限的选项文件。
#
# ★ 退出码是"告警通道"的输入，不是摆设：
#   0 = 成功；非 0 = 失败。tools/backup-cron.sh 靠它决定要不要上报。
#   任何一步失败都必须**非零退出**，否则定时任务的失败会静默消失 ——
#   这正是"备份一直在跑、某天发现全是空文件"的经典事故。
# ============================================================================
set -euo pipefail

CONTAINER="${1:?用法: db-backup.sh <mysql容器|-> <库名> <输出目录> [vault目录]}"
DB="${2:?缺少库名}"
OUT="${3:-backup/$(date +%Y%m%d-%H%M%S)}"
VAULT="${4:-}"

# ---- 模式判定与凭据 ----
MODE=docker
MYSQL_HOST="${MYSQL_HOST:-}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-root}"
if [[ -n "$MYSQL_HOST" ]]; then
    MODE=direct
fi

PASS="${MYSQL_PASSWORD:-${MYSQL_ROOT_PASSWORD:-}}"
if [[ -z "$PASS" ]]; then
    echo "缺少凭据：请设置 MYSQL_PASSWORD（或 MYSQL_ROOT_PASSWORD）环境变量" >&2
    exit 1
fi

# ---- 统一的执行入口：屏蔽两种模式的差异 ----
# 后续所有调用只写 mysql_q "SQL"，不再到处 if/else。
mysql_q() {
    if [[ "$MODE" == "docker" ]]; then
        docker exec -e MYSQL_PWD="$PASS" "$CONTAINER" \
            mysql -h127.0.0.1 -uroot -N -B -e "$1"
    else
        MYSQL_PWD="$PASS" mysql -h"$MYSQL_HOST" -P"$MYSQL_PORT" -u"$MYSQL_USER" -N -B -e "$1"
    fi
}

mkdir -p "$OUT"
DB_FILE="$OUT/db.sql.gz"

echo "[1/5] 导出 $DB（--single-transaction：不锁表，业务可继续跑）"
# --single-transaction：InnoDB 一致性快照，备份期间不阻塞写入。
# --quick：逐行流式取，不把整表读进内存（15 万行的物料表会吃掉几百 MB）。
# --no-tablespaces：不需要 PROCESS 权限；缺了它在云数据库上会直接报权限不足。
# --set-gtid-purged=OFF：不带 GTID 信息，恢复到任意实例都不会污染复制拓扑。
if [[ "$MODE" == "docker" ]]; then
    docker exec -e MYSQL_PWD="$PASS" "$CONTAINER" \
        mysqldump -h127.0.0.1 -uroot \
        --single-transaction --quick --routines --triggers --events \
        --no-tablespaces --set-gtid-purged=OFF --default-character-set=utf8mb4 \
        "$DB" | gzip -6 > "$DB_FILE"
else
    MYSQL_PWD="$PASS" mysqldump -h"$MYSQL_HOST" -P"$MYSQL_PORT" -u"$MYSQL_USER" \
        --single-transaction --quick --routines --triggers --events \
        --no-tablespaces --set-gtid-purged=OFF --default-character-set=utf8mb4 \
        "$DB" | gzip -6 > "$DB_FILE"
fi

echo "[2/5] 统计备份内容（表数 / 每表行数 / 迁移版本）"
mysql_q \
    "SELECT table_name FROM information_schema.tables WHERE table_schema='$DB' AND table_type='BASE TABLE' ORDER BY table_name" \
    > "$OUT/tables.txt"

: > "$OUT/rowcounts.tsv"
while IFS= read -r t; do
    n=$(mysql_q "SELECT COUNT(*) FROM \`$DB\`.\`$t\`")
    printf "%s\t%s\n" "$t" "$n" >> "$OUT/rowcounts.tsv"
done < "$OUT/tables.txt"

FLYWAY_VER=$(mysql_q \
    "SELECT version FROM \`$DB\`.flyway_schema_history WHERE success=1 ORDER BY installed_rank DESC LIMIT 1" 2>/dev/null || echo "unknown")

echo "[3/5] 归档文件仓库"
VAULT_META="vault_files=0"
if [[ -n "$VAULT" && -d "$VAULT" ]]; then
    tar -czf "$OUT/vault.tar.gz" -C "$VAULT" .
    vf=$(find "$VAULT" -type f | wc -l | tr -d ' ')
    vb=$(du -sb "$VAULT" | cut -f1 | tr -d ' ')
    VAULT_META="vault_files=$vf
vault_bytes=$vb"
    echo "      文件 $vf 个，共 $vb 字节"
else
    echo "      未指定 vault 目录，跳过（纯数据库备份）"
fi

echo "[4/5] 自查：备份文件必须真的可用"
# ★ 这一步是"备份定时 + 失败告警"整件事的核心。
#   gzip -t 只能证明压缩流没坏，证明不了内容对；所以还要：
#     ① 文件非空（0 字节的备份在磁盘上看起来完全正常）
#     ② manifest 里的表数 = 实际清单行数 = 库里的表数（三方一致）
#     ③ 行数清单的总行数 > 0（空库 = 备份脚本连错了库/连错了实例）
TABLE_COUNT=$(wc -l < "$OUT/tables.txt" | tr -d ' ')
RC_COUNT=$(wc -l < "$OUT/rowcounts.tsv" | tr -d ' ')
DB_BYTES=$(stat -c%s "$DB_FILE" 2>/dev/null || wc -c < "$DB_FILE" | tr -d ' ')
TOTAL_ROWS=$(awk '{s+=$2} END {print s+0}' "$OUT/rowcounts.tsv")

SELFCHECK_ERR=""
[[ "$DB_BYTES" -gt 0 ]] || SELFCHECK_ERR="db.sql.gz 为 0 字节"
gzip -t "$DB_FILE" 2>/dev/null || SELFCHECK_ERR="${SELFCHECK_ERR:+$SELFCHECK_ERR; }gzip 完整性校验失败"
[[ "$TABLE_COUNT" -eq "$RC_COUNT" ]] || SELFCHECK_ERR="${SELFCHECK_ERR:+$SELFCHECK_ERR; }表数($TABLE_COUNT)与行数清单($RC_COUNT)不一致"
[[ "$TABLE_COUNT" -gt 0 ]] || SELFCHECK_ERR="${SELFCHECK_ERR:+$SELFCHECK_ERR; }未取到任何表"
[[ "$TOTAL_ROWS" -gt 0 ]] || SELFCHECK_ERR="${SELFCHECK_ERR:+$SELFCHECK_ERR; }所有表行数合计为 0"

if [[ -n "$SELFCHECK_ERR" ]]; then
    echo "      自查失败：$SELFCHECK_ERR" >&2
    # 失败也写 manifest，但把状态标 FAILED —— 让巡检能看到"哪次坏了"，
    # 而不是只留一个不完整的目录让人猜。
    {
        echo "backup_at=$(date -Iseconds)"
        echo "container=$CONTAINER"
        echo "database=$DB"
        echo "mode=$MODE"
        echo "status=FAILED"
        echo "error=$SELFCHECK_ERR"
    } > "$OUT/manifest.txt"
    exit 2
fi
echo "      表 $TABLE_COUNT 张，行数合计 $TOTAL_ROWS，压缩后 $DB_BYTES 字节"

echo "[5/5] 写清单"
{
    echo "backup_at=$(date -Iseconds)"
    echo "container=$CONTAINER"
    echo "database=$DB"
    echo "mode=$MODE"
    echo "status=OK"
    echo "table_count=$TABLE_COUNT"
    echo "total_rows=$TOTAL_ROWS"
    echo "flyway_version=$FLYWAY_VER"
    echo "$VAULT_META"
    echo "db_sha256=$(sha256sum "$DB_FILE" | cut -d' ' -f1)"
    echo "db_bytes=$DB_BYTES"
} > "$OUT/manifest.txt"

echo
echo "备份完成：$OUT"
sed 's/^/  /' "$OUT/manifest.txt"
