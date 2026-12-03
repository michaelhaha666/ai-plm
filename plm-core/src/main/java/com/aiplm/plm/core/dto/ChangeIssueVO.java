package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 变更问题（UC-CHG-01）的一行结果。
 *
 * <p>{@code createdByName} 是列表页必需的：问题的提出人是"谁发现的"，
 * 而变更单上的 author 是"谁申请改的" —— 两回事，分开展示才能一眼看出
 * "客户提的、内部工程师代提的"。
 */
public record ChangeIssueVO(
        Long id,
        String issueNo,
        String title,
        String description,
        String sourceType,
        String sourceRef,
        /** 外部提出人（客户名 / 供应商名），非系统用户 */
        String initiator,
        String severity,
        String stateCode,
        Long createdBy,
        String createdByName,
        /** 被哪些 ECR 纳入（编号列表），用来回答"这个问题有没有人管" */
        java.util.List<String> ecrNos,
        LocalDateTime createdAt
) {
}
