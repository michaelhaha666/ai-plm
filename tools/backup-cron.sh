#!/usr/bin/env bash
# ============================================================================
# 定时备份入口（**在宿主机上跑**，由 crontab / systemd timer 调用）
#
#   0 3 * * * cd /opt/ai-plm && bash tools/backup-cron.sh >> /var/log/plm-backup.log 2>&1
#
# 它做三件事：
#   ① 拉起 backup 容器（或本机直跑），把备份做出来
#   ② 读退出码，把结果写到 $PLM_BACKUP_DIR/last-status.json
#   ③ 失败 → 调 tools/alert.sh 上报 critical 告警
#
# 环境变量：
#   PLM_BACKUP_USE_COMPOSE  1=走容器（默认）, 0=本机直跑
#   PLM_BACKUP_COMPOSE_FILES  叠加的 compose 文件（默认见下）
#   PLM_BACKUP_ENV_FILE     compose 的 --env-file（默认 .env.production）
#   其余（库名 / 目录 / 保留天数 / 凭据）透传给 backup-job.sh，见该文件头
#
# ★ 为什么告警放在这里而不放在容器里：
#   上报告警要 curl、要走网络、要读 AM 地址，这些在容器里都可能失败且难排查。
#   放宿主机：网络可达性一眼能验（curl 一下就知道），
#   而且容器挂了/镜像没构建出来时，cron 依然能把"备份没做成"报出来。
#   —— 告警的意义就在于"出事时它还在工作"，把它塞进最容易出事的那一环是错的。
# ============================================================================
set -uo pipefail

USE_COMPOSE="${PLM_BACKUP_USE_COMPOSE:-1}"
COMPOSE_FILES="${PLM_BACKUP_COMPOSE_FILES:--f docker-compose.prod.yml -f docker-compose.backup.yml}"
ENV_FILE="${PLM_BACKUP_ENV_FILE:-.env.production}"
BASE="${PLM_BACKUP_DIR:-./backup}"

DRY_RUN=0
for a in "$@"; do
    case "$a" in
        --dry-run) DRY_RUN=1 ;;
        -h|--help) sed -n '2,24p' "$0"; exit 0 ;;
        *) echo "未知参数：$a" >&2; exit 1 ;;
    esac
done

TOOLS_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(cd "$TOOLS_DIR/.." && pwd)"
cd "$PROJECT_DIR"

mkdir -p "$BASE"

echo "[backup-cron] $(date -Iseconds) 触发定时备份（compose=$USE_COMPOSE）"

RC=0
# ★ 为什么用数组而不是 ${DRY_RUN:+--dry-run}：
#   ${VAR:+word} 只判断"变量是否为空"，**不看真假** ——
#   DRY_RUN=0 是非空字符串，照样展开成 --dry-run。
#   于是"明明要真备份"却只跑了演练，还不报错 —— 静默跳过备份，最危险的一种绿。
#   （docs/20 坑 137）
DRY_ARGS=()
(( DRY_RUN )) && DRY_ARGS=(--dry-run)

if [[ "$USE_COMPOSE" == "1" ]]; then
    # shellcheck disable=SC2086
    docker compose $COMPOSE_FILES --env-file "$ENV_FILE" \
        run --rm -T backup "${DRY_ARGS[@]}" || RC=$?
else
    # 不传 --direct：让 backup-job.sh 自己判模式
    # （设了 MYSQL_HOST 走直连，否则走 docker exec 容器模式）。
    # 硬编码 --direct 会让"没装 mysql 客户端的机器"直接 127 退出，
    # 表现得像备份坏了其实是环境缺件 —— 又一处假故障。
    bash "$TOOLS_DIR/backup-job.sh" "${DRY_ARGS[@]}" || RC=$?
fi

if (( RC != 0 )); then
    echo "[backup-cron] 备份失败（rc=$RC），上报告警" >&2
    bash "$TOOLS_DIR/alert.sh" BackupFailed "数据库备份失败（${PLM_BACKUP_DB:-ai_plm}）" \
        "backup-job 退出码 $RC；状态文件 $BASE/last-status.json" critical || true
    exit "$RC"
fi

echo "[backup-cron] 备份完成，状态文件 $BASE/last-status.json"
exit 0
