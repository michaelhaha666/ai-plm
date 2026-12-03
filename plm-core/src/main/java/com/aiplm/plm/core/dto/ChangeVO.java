package com.aiplm.plm.core.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 变更单（ECR / ECO）的列表项。
 *
 * <p>{@code affectedCount} / {@code pendingCount} 刻意放在列表上：
 * "批准了但影响项是空的"是要被一眼看出来的异常态（UC-CHG-02 AC-1 正是拦这个），
 * 如果只有详情页才看得到，列表上它是个体面正常的已批准单。
 */
public record ChangeVO(
        Long id,
        String changeNo,
        /** ECR = 变更申请 / ECO = 变更单 */
        String changeType,
        String name,
        String description,
        String priority,
        String category,
        String stateCode,
        Long authorId,
        String authorName,
        Long assigneeId,
        String assigneeName,
        String milestoneCode,
        LocalDate targetDate,
        LocalDateTime submittedAt,
        LocalDateTime approvedAt,
        LocalDateTime closedAt,
        int affectedCount,
        /** 未处置的影响项数：>0 时"执行变更"会被拒（UC-CHG-04 AC-1） */
        int pendingCount,
        LocalDateTime createdAt,
        /**
         * ★ 由 AI 起草、人确认后建成（UC-AI-03 AC-3）。标记来源以便人工复核，不代表责任人是 AI ——
         * 确认的人才是责任人（V1_30 change_item.ai_draft_id）。
         */
        boolean aiDrafted
) {
}
