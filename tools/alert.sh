#!/usr/bin/env bash
# ============================================================================
# 通用告警上报 —— 往 Alertmanager 推一条告警，由它统一外发
#
#   bash tools/alert.sh <alertname> <summary> [description] [severity]
#
#   例：
#     bash tools/alert.sh BackupFailed "备份失败" "详见 /backup/last-status.json" critical
#
# ★ 为什么走 Alertmanager 而不是各脚本自己发邮件：
#   通知渠道只有一处配置，改收件人不用改脚本；告警是否"发出去了"可以在 AM UI 上查；
#   静默/抑制/去重全部复用。脚本自己发邮件，等于每个脚本都要配一遍 SMTP，
#   改一次收件人要改 N 处，而且没人能回答"这条告警到底发没发出去"。
#
# ★ 为什么要给 endsAt（自动过期）：
#   AM 的 API 推送不会自动恢复，不写 endsAt 这条告警会**永久 firing**。
#   一次备份失败红一辈子，运维很快就学会无视整个告警面板 ——
#   忽略告警比没有告警更危险（docs/20 坑 21 的同一条道理）。
#   默认 30 分钟过期，既能被看见，又不会赖着不走。
#
# ★ 告警推不出去时怎么办：
#   非零退出 + 写 stderr。调用方（cron）的退出码会落在系统日志里，
#   由宿主机日志侧的告警兜底。静默吞掉 = 又一处"失败消失"。
# ============================================================================
set -uo pipefail

NAME="${1:?用法: alert.sh <alertname> <summary> [description] [severity]}"
SUMMARY="${2:?缺少 summary}"
DESC="${3:-}"
SEVERITY="${4:-warning}"

AM_URL="${PLM_ALERTMANAGER_URL:-http://127.0.0.1:9093}"
SYSTEM="${PLM_ALERT_SYSTEM:-ai-plm}"
# 自动过期时长（分钟）。给 0 表示不过期（需要人工静默）
EXPIRE_MIN="${PLM_ALERT_EXPIRE_MIN:-30}"

json_escape() {
    local s=$1
    s=${s//\\/\\\\}
    s=${s//\"/\\\"}
    s=${s//$'\n'/\\n}
    s=${s//$'\r'/\\r}
    s=${s//$'\t'/\\t}
    printf '%s' "$s"
}

STARTS_AT=$(date -Iseconds)
if [[ "$EXPIRE_MIN" -gt 0 ]]; then
    # GNU date；容器与服务器均为 Linux。macOS 需改为 date -v+30M -Iseconds
    ENDS_AT=$(date -Iseconds -d "+${EXPIRE_MIN} minutes")
    END_FIELD="\"endsAt\": \"${ENDS_AT}\","
else
    END_FIELD=""
fi

PAYLOAD=$(cat <<EOF
[{
  "labels": {
    "alertname": "$(json_escape "$NAME")",
    "severity": "$(json_escape "$SEVERITY")",
    "system": "$(json_escape "$SYSTEM")",
    "source": "script"
  },
  "annotations": {
    "summary": "$(json_escape "$SUMMARY")",
    "description": "$(json_escape "$DESC")"
  },
  "startsAt": "${STARTS_AT}",
  ${END_FIELD}
  "generatorURL": "ai-plm://ops/alert"
}]
EOF
)

if ! command -v curl >/dev/null 2>&1; then
    echo "[alert] 缺少 curl，无法上报告警：$NAME / $SUMMARY" >&2
    exit 3
fi

# ★ 为什么要先写临时文件，再用 --data-binary @file 发（而不是直接传字符串）：
#   实测 Windows 自带的 curl.exe 把中文当**命令行参数**传递时会按系统
#   ANSI（GBK）编码，服务端按 UTF-8 解析就成了非法 JSON ⇒ 400。
#   写文件走的是字节流，不经命令行编码转换，Linux / Windows 行为一致。
TMPFILE=$(mktemp "${TMPDIR:-/tmp}/plm-alert-XXXXXX.json")
printf '%s' "$PAYLOAD" > "$TMPFILE"

# ★ 为什么用 -w '%{http_code}' 而不是看 curl 的退出码：
#   实测 Windows 自带的 curl.exe（8.13.0 / Schannel）在"连接被拒绝"时
#   **退出码仍然是 0**，只看 $? 会把"告警没发出去"误判成"已上报" ——
#   告警通道自己骗自己，比没有告警更危险（docs/20 坑 136）。
#   而 %{http_code} 在连不上时一定是 000，Linux / Windows 行为一致。
# --noproxy '*'：Alertmanager 在**内网**，绝不该绕代理出去。
#   不加这条，在配了 http_proxy 的机器上（Windows 常见）会被代理挡下返回 502，
#   看起来像"AM 挂了"，实际是请求根本没发出去 —— 又一处假故障。
HTTP_CODE=$(curl -sS -o /dev/null -w '%{http_code}' --noproxy '*' \
        -X POST "${AM_URL}/api/v2/alerts" \
        -H 'Content-Type: application/json' \
        --max-time 10 --data-binary "@$TMPFILE" 2>/dev/null || echo "000")

rm -f "$TMPFILE"

if [[ "$HTTP_CODE" =~ ^2[0-9][0-9]$ ]]; then
    echo "[alert] 已上报：$NAME（severity=$SEVERITY, expire=${EXPIRE_MIN}m, http=$HTTP_CODE）"
else
    echo "[alert] 上报失败：$NAME / $SUMMARY（AM=${AM_URL}, http=$HTTP_CODE）" >&2
    exit 4
fi
