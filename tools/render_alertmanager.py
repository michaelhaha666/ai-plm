#!/usr/bin/env python3
# ============================================================================
# 渲染 Alertmanager 配置：按环境变量决定"哪个通道真的挂上去"
#
#   python tools/render_alertmanager.py             # 渲染到 deploy/alertmanager/alertmanager.yml
#   python tools/render_alertmanager.py --check     # 只校验，不落盘（用于自检脚本）
#   python tools/render_alertmanager.py --stdout    # 打印结果，不落盘
#
# ★ 为什么需要它（而不是把 alertmanager.yml 直接挂进去）：
#   Alertmanager 的通知渠道是**列表结构**，而"用户有没有配这个渠道"是**布尔**。
#   没配 SMTP 却写了一个 to: "" 的 email_configs，配置校验会直接失败、
#   容器起不来 —— 一个可选能力把整个监控层拖挂，不划算。
#   所以：配了才挂，没配就退化成 blackhole。
#
# ★ 它同时是"告警通道"的验收点之一：
#   --check 会通过 = 配置合法；
#   真发通知要靠 tools/alert_test.py（往 AM API 推一条测试告警）。
# ============================================================================
from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TMPL = ROOT / "deploy" / "alertmanager" / "alertmanager.yml.tmpl"
OUT = ROOT / "deploy" / "alertmanager" / "alertmanager.yml"

# 环境变量取值：空字符串一律视为"未配置"，不参与渲染
SMTP_HOST = os.getenv("PLM_SMTP_HOST", "").strip()
SMTP_FROM = os.getenv("PLM_SMTP_FROM", "").strip()
SMTP_USER = os.getenv("PLM_SMTP_USER", "").strip()
SMTP_PASSWORD = os.getenv("PLM_SMTP_PASSWORD", "").strip()
SMTP_TLS = os.getenv("PLM_SMTP_TLS", "true").strip().lower() in ("1", "true", "yes", "on")
EMAIL_TO = os.getenv("PLM_ALERT_EMAIL_TO", "").strip()
EMAIL_TO_CRITICAL = os.getenv("PLM_ALERT_EMAIL_TO_CRITICAL", "").strip() or EMAIL_TO
WEBHOOK_URL = os.getenv("PLM_ALERT_WEBHOOK_URL", "").strip()
WEBHOOK_URL_CRITICAL = os.getenv("PLM_ALERT_WEBHOOK_URL_CRITICAL", "").strip() or WEBHOOK_URL

EMAIL_ENABLED = bool(SMTP_HOST and SMTP_FROM and EMAIL_TO)


def email_block(to: str) -> str:
    """邮件通道片段。"""
    return (
        "    email_configs:\n"
        f"      - to: '{to}'\n"
        "        send_resolved: true\n"
        "        # 标题带状态与实例，方便在手机邮件列表里一眼分辨\n"
        "        headers:\n"
        "          Subject: '[AI-PLM][{{ .Status | toUpper }}] {{ .CommonLabels.alertname }} @ {{ .CommonLabels.instance }}'\n"
    )


def webhook_block(url: str) -> str:
    """通用 Webhook 通道片段（客户自有网关负责转企微/钉钉/短信）。"""
    return (
        "    webhook_configs:\n"
        f"      - url: '{url}'\n"
        "        send_resolved: true\n"
        "        # max_alerts 限制单次推送条数：避免一次抖动把网关打满\n"
        "        max_alerts: 20\n"
    )


def build_receiver(to: str, url: str) -> str:
    """拼一个 receiver 的通知渠道片段。两个都没配就返回黑洞说明（保持 yaml 合法）。"""
    parts: list[str] = []
    if EMAIL_ENABLED:
        parts.append(email_block(to))
    if url:
        parts.append(webhook_block(url))
    if not parts:
        # receiver 必须存在且合法；没有渠道就退化成黑洞，别让配置校验失败
        return "    # 未配置任何通知渠道：本 receiver 等同于 blackhole\n"
    return "".join(parts)


def render() -> str:
    if not TMPL.exists():
        raise SystemExit(f"模板不存在：{TMPL}")

    text = TMPL.read_text(encoding="utf-8")
    text = text.replace("__PLM_SMTP_HOST__", SMTP_HOST or "localhost:25")
    text = text.replace("__PLM_SMTP_FROM__", SMTP_FROM or "plm-alert@localhost")
    text = text.replace("__PLM_SMTP_USER__", SMTP_USER or "")
    text = text.replace("__PLM_SMTP_PASSWORD__", SMTP_PASSWORD or "")
    text = text.replace("__PLM_SMTP_TLS__", "true" if SMTP_TLS else "false")

    text = text.replace("__RECEIVER_CRITICAL__",
                        build_receiver(EMAIL_TO_CRITICAL, WEBHOOK_URL_CRITICAL).rstrip("\n"))
    text = text.replace("__RECEIVER_WARNING__",
                        build_receiver(EMAIL_TO, WEBHOOK_URL).rstrip("\n"))

    return text


def check(text: str) -> list[str]:
    """轻量结构校验：不引第三方依赖，只查本项目会踩的坑。"""
    errs: list[str] = []
    if "__RECEIVER_" in text or "__PLM_" in text:
        errs.append("存在未替换的占位符")
    if text.count("name: 'blackhole'") < 1:
        errs.append("缺少 blackhole receiver（未配通道时的兜底）")
    if "receiver: 'blackhole'" not in text:
        errs.append("默认路由未指向 blackhole")
    if not EMAIL_ENABLED and not WEBHOOK_URL:
        # 不是错误，但要显式提示：通道未配置 ⇒ 告警不外发
        errs.append("WARN: 未配置任何通知渠道，告警只入 AM 不外发")
    return errs


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="只校验不落盘")
    ap.add_argument("--stdout", action="store_true", help="打印结果不落盘")
    args = ap.parse_args()

    text = render()
    errs = check(text)
    hard = [e for e in errs if not e.startswith("WARN:")]

    if args.stdout:
        sys.stdout.write(text)

    if not args.check and not args.stdout:
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_text(text, encoding="utf-8")
        print(f"已渲染：{OUT.relative_to(ROOT)}")

    for e in errs:
        print(e if e.startswith("WARN:") else "FAIL " + e)

    print(f"RESULT: {'PASS' if not hard else 'FAIL'}")
    print(f"CHANNELS: email={'on' if EMAIL_ENABLED else 'off'}, "
          f"webhook={'on' if WEBHOOK_URL else 'off'}")
    return 0 if not hard else 1


if __name__ == "__main__":
    sys.exit(main())
