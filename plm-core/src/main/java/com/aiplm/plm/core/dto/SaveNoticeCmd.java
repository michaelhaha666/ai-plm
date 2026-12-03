package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 建一张变更通知单。
 *
 * <p><b>★ {@code effectivityJson} 必填</b>：通知单的全部意义就是"从什么时候起照新版本做"。
 * 允许它为空，等于允许发出一张"反正改了你自己看着办"的纸 ——
 * 而"该换而没换"的争议，争的正是这一句话。
 *
 * <p>{@code groupIds} 与 {@code recipients} 是两条并存的来源：
 * 前者从通知组展开（为什么通知他 → group_id 记在回执行上），
 * 后者是点名的人。两者可以一起给。
 */
public record SaveNoticeCmd(
        @NotBlank(message = "必须指定所属的 ECO")
        String changeId,
        String noticeType,
        @NotBlank(message = "通知单标题不能为空")
        String title,
        String content,
        @NotBlank(message = "★ 生效性摘要必填：通知单回答的就是「从什么时候起生效」")
        String effectivityJson,
        /** 从通知组展开 */
        List<String> groupIds,
        /** 点名的收件人 */
        List<Recipient> recipients,
        /** 渠道：SYSTEM / EMAIL / OA / PRINT */
        String channelCode,
        /**
         * 本次附带的受控文件清单（UC-CHG-06 AC-8），JSON 数组，
         * 如 {@code [{"docNo":"D-1001","revision":"B"}]}。可空 —— 不是每张通知都带新图纸。
         */
        String attachmentJson
) {

    public record Recipient(String recipientType, String recipientId, String recipientName) {
    }
}
