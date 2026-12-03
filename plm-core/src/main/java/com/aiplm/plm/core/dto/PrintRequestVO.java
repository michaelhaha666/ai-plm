package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 打印申请单。
 *
 * <p>★ <b>{@code maxCopies} / {@code needApproval} / {@code policyCode} 都是申请时刻的快照</b>：
 * 它们回答的是"当初凭什么批的"。策略后来被改了，审批记录仍然要能自证。
 * 这与 {@code doc_distribution.security_level_code} 是同一条纪律 ——
 * <b>凡是要拿去审计的判定，都必须把判据一起存下来</b>。
 *
 * <p>{@code remainingCopies} 为 null 表示策略未设上限（{@code maxCopies} 为 null）。
 * 用 null 而不是 0 或 -1 表达"不限"，是因为 0 会被误读成"一份都不许打"，
 * 而 -1 这种哨兵值一旦进入 JSON 就会被前端渲染成"-1 份"。
 */
public record PrintRequestVO(
        String id,
        String reqNo,
        String docRevisionId,
        String policyId,
        String policyCode,
        Integer requestedCopies,
        Integer printedCopies,
        /** 策略允许的上限快照；null = 不限 */
        Integer maxCopies,
        /** 还可打印的份数；null = 不限 */
        Integer remainingCopies,
        String state,
        Boolean watermarkApplied,
        Boolean needApproval,
        String applyUserId,
        String applyUserName,
        String approvedBy,
        LocalDateTime approvedAt,
        String purpose,
        // ---- 展示用冗余 ----
        String docNumber,
        String docTitle,
        String revisionLabel,
        LocalDateTime createdAt,
        /**
         * 已生成的打印件文件 id（未生成时为 null）。
         *
         * <p>放在列表 VO 里而不是让前端先调一次"查打印件"接口：
         * 打印列表最常用的动作就是"取件"，多一次往返就会有人在列表里
         * 点两次生成 —— 而每生成一次就多一份带水印的副本在库里。
         */
        String printFileId
) {
}
