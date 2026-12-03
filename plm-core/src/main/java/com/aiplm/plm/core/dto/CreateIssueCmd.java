package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 提交变更问题（UC-CHG-01）。
 *
 * <p>{@code title} 是唯一必填：问题可以没有来源单号、没有外部提出人，
 * 但"到底哪里不对"一句话都说不清的问题，不进系统 —— 它只会在列表里变成噪音。
 */
public record CreateIssueCmd(
        String title,
        String description,
        /** CUSTOMER/INTERNAL/SUPPLIER/QUALITY/PRODUCTION */
        String sourceType,
        String sourceRef,
        /** 外部提出人（客户名 / 供应商名） */
        String initiator,
        /** LOW/MEDIUM/HIGH/URGENT，空 = MEDIUM */
        String severity,
        /**
         * AC-2 的证据附件：已上传文件的 {@code vault_file.id} 列表。
         *
         * <p>先上传再提交（而不是 multipart 直接建问题）是有意的：
         * 上传与建单是两个不同步的操作，合成一个接口后，
         * "文件上传成功但建单失败"的状态就没人负责清理了。
         */
        List<Long> fileIds,
        /** 附件用途标签，空 = EVIDENCE */
        String evidencePurpose
) {
}
