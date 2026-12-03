#!/usr/bin/env bash
# ============================================================================
# 执行一次备份：保留清理 → 备份 → 自查 → 状态落盘
#
#   bash tools/backup-job.sh                # 本机执行（须有 mysql/mysqldump 客户端）
#   bash tools/backup-job.sh --direct       # 同上，显式指定
#   bash tools/backup-job.sh --dry-run      # 只演练保留策略，不备份不删除
#
# 环境变量：
#   MYSQL_HOST         设置了就走直连模式（容器里就是这么用的）
#   MYSQL_PORT / MYSQL_USER / MYSQL_PASSWORD（或 MYSQL_ROOT_PASSWORD）
#   PLM_BACKUP_DB      库名（默认 ai_plm）
#   PLM_BACKUP_DIR     备份根目录（默认 ./backup）
#   PLM_BACKUP_RETAIN_DAYS  保留天数（默认 14）
#   PLM_BACKUP_VAULT_SRC   文件仓库源目录（可选）
#
# ★ 与 backup-cron.sh 的分工：
#   本脚本**只负责把备份做对并把结果落到 last-status.json**，
#   不负责通知（通知要 curl/网络，放在容器外更可靠）。
#   cron 那个脚本读退出码，决定要不要上报。
#   分开之后两件事都能单独验：跑一次 job 看文件对不对，
#   跑一次 cron 看告警发没发出去。
#
# ★ 为什么删除前要"双重确认"：
#   rm -rf 作用在备份目录上，删错了就是删掉唯一的救命稻草。
#   只认**两个特征同时成立**的目录：名为 YYYYmmdd-HHMMSS 且有 manifest.txt。
#   其他任何目录一律跳过 —— 宁可漏删，绝不误删。
# ============================================================================
set -uo pipefail

DB="${PLM_BACKUP_DB:-ai_plm}"
BASE="${PLM_BACKUP_DIR:-/backup}"
RETAIN="${PLM_BACKUP_RETAIN_DAYS:-14}"
VAULT_SRC="${PLM_BACKUP_VAULT_SRC:-}"
CONTAINER="${PLM_BACKUP_CONTAINER:-plm-mysql}"

DRY_RUN=0
DIRECT=0
for a in "$@"; do
    case "$a" in
        --dry-run) DRY_RUN=1 ;;
        --direct)  DIRECT=1 ;;
        -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
        *) echo "未知参数：$a" >&2; exit 1 ;;
    esac
done

TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
STATUS_FILE="$BASE/last-status.json"

# ★ 为什么必须转义：
#   Windows 上 BASE 是形如 `D:\backup` 的路径，直接拼进 JSON 会产生
#   `\b` `\t` 这类非法转义，状态文件变成非法 JSON ——
#   于是"备份失败要被发现"这件事，被一个转义问题二次掩盖了。
json_escape() {
    local s=$1
    s=${s//\\/\\\\}
    s=${s//\"/\\\"}
    s=${s//$'\n'/\\n}
    printf '%s' "$s"
}

mkdir -p "$BASE"

# ---------------- 1) 保留策略清理 ----------------
# 放在备份**之前**跑：先腾空间再写，避免磁盘满导致备份写到一半。
# 清理依据目录名时间戳，不依赖文件 mtime（mtime 会被复制/打包改掉）。
prune() {
    local now ts age removed=0 kept=0
    now=$(date +%s)
    [[ -d "$BASE" ]] || return 0
    for d in "$BASE"/*; do
        [[ -d "$d" ]] || continue
        local n
        n=$(basename "$d")
        # 护栏①：只认我们自己的命名格式
        [[ "$n" =~ ^[0-9]{8}-[0-9]{6}$ ]] || continue
        # 护栏②：必须有 manifest，证明这是一次完整备份的产出
        [[ -f "$d/manifest.txt" ]] || continue
        ts=$(date -d "${n:0:8} ${n:9:2}:${n:11:2}:${n:13:2}" +%s 2>/dev/null) || continue
        age=$(( (now - ts) / 86400 ))
        if (( age > RETAIN )); then
            if (( DRY_RUN )); then
                echo "  [dry-run] 将删除 $n（age=${age}d > ${RETAIN}d）"
            else
                rm -rf "$d"
                echo "  已清理 $n（age=${age}d > ${RETAIN}d）"
            fi
            removed=$((removed + 1))
        else
            kept=$((kept + 1))
        fi
    done
    echo "  保留策略：${RETAIN} 天 → 删除 $removed 份，保留 $kept 份"
}

echo "[backup-job] 开始 $(date -Iseconds)（db=$DB, dir=$BASE, retain=${RETAIN}d, dry-run=$DRY_RUN）"
echo "[1/2] 执行保留策略"
prune

if (( DRY_RUN )); then
    echo "[2/2] dry-run：跳过实际备份"
    echo "RESULT: PASS"
    exit 0
fi

STAMP=$(date +%Y%m%d-%H%M%S)
OUT="$BASE/$STAMP"

echo "[2/2] 备份 $DB → $OUT"
RC=0
if [[ "$DIRECT" == "1" || -n "${MYSQL_HOST:-}" ]]; then
    MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}" MYSQL_PORT="${MYSQL_PORT:-3306}" \
        MYSQL_USER="${MYSQL_USER:-root}" \
        MYSQL_PASSWORD="${MYSQL_PASSWORD:-${MYSQL_ROOT_PASSWORD:-}}" \
        bash "$TOOLS_DIR/db-backup.sh" - "$DB" "$OUT" "$VAULT_SRC" || RC=$?
else
    MYSQL_ROOT_PASSWORD="${MYSQL_PASSWORD:-${MYSQL_ROOT_PASSWORD:-}}" \
        bash "$TOOLS_DIR/db-backup.sh" "$CONTAINER" "$DB" "$OUT" "$VAULT_SRC" || RC=$?
fi

ERR=""
(( RC != 0 )) && ERR="db-backup.sh 退出码 $RC"

{
    echo "{"
    echo "  \"finished_at\": \"$(date -Iseconds)\","
    echo "  \"database\": \"$(json_escape "$DB")\","
    echo "  \"dir\": \"$(json_escape "$OUT")\","
    echo "  \"exit_code\": $RC,"
    echo "  \"status\": \"$([ "$RC" -eq 0 ] && echo OK || echo FAILED)\","
    echo "  \"retain_days\": $RETAIN,"
    echo "  \"error\": \"$(json_escape "$ERR")\""
    echo "}"
} > "$STATUS_FILE"

if (( RC != 0 )); then
    echo "[backup-job] 失败：$ERR" >&2
    exit "$RC"
fi

echo "[backup-job] 成功：$OUT"
exit 0
