package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 变更通知单（UC-CHG-06）。
 *
 * <p><b>★ 它回答的问题与 ECO 完全不同</b>：ECO 回答"改了什么、谁去改、改完没有"，
 * 通知单回答"<b>从什么时候起、谁要照此执行</b>"。
 * 所以 {@code effectivityJson}（生效性摘要）是这一张纸的本质，不是附注。
 *
 * <p><b>★ 回执统计必须给两个数</b>：{@code sentCount}（真发出去了几份）
 * 与 {@code ackedCount}（签收了几份）。只给签收数的话，
 * "系统根本没发出去"与"发出去了对方没理"在台账上是一样的 ——
 * 而前者是我们的故障，后者是他的问题，要找的人完全不同。
 */
public record ChangeNoticeVO(
        String id,
        String noticeNo,
        String changeId,
        String changeNo,
        /** EXECUTED=执行通知 / PENDING=事先告知 / PLANNED=计划执行 */
        String noticeType,
        String title,
        String content,
        /** 生效性摘要：何时起生效、从哪个序列号/批次开始 */
        String effectivityJson,
        /**
         * 附件清单（图号 + 版本）。不填时由 ECO 的受影响项自动带出，
         * 所以签发人必须能在响应里看到它 —— 否则"系统替他抄了一份清单"是不可核对的黑箱。
         */
        String attachmentJson,
        /** DRAFT / ISSUED / PARTIAL / CLOSED */
        String state,
        String channels,
        LocalDateTime issuedAt,
        String issuedByName,
        Integer recipientCount,
        /** ★ 真发出去了几份（SENT 及之后） */
        Integer sentCount,
        Integer ackedCount,
        /** ★ 发送失败几份 —— 这是我们的故障，不能混进"对方没看" */
        Integer failedCount,
        List<RecipientVO> recipients,
        LocalDateTime createdAt,
        /**
         * 本次请求产生的提示（不落库）：如"邮件通道未启用，已仅走站内"。
         * ★ 降级必须说出来 —— 静默降级的结果是签发人以为发了邮件。审计里同样留一条。
         */
        List<String> warnings
) {

    /**
     * 收件人与回执。
     *
     * <p>{@code groupName} 记的是"为什么通知了他" —— 收件人通常不是一个个挑的，
     * 而是从通知组展开来的。三个月后有人问"我为什么要收到这张单"，
     * 没有它只能回答"名单上有你"。
     */
    public record RecipientVO(
            String id,
            String recipientType,
            String recipientId,
            String recipientName,
            String groupName,
            String channelCode,
            /** PENDING / SENT / READ / ACKED / FAILED */
            String ackState,
            LocalDateTime sentAt,
            LocalDateTime readAt,
            LocalDateTime ackAt,
            String failReason,
            /** 本次附带的受控文件清单（AC-8） */
            String attachmentJson
    ) {
    }
}
