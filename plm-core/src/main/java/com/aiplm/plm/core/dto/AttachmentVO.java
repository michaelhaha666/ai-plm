package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 附件（UC-CHG-01 AC-2 的"证据"）。
 *
 * <p><b>为什么把文件名和大小一起返回</b>：列表页要显示"8D报告.pdf 1.2MB"，
 * 若只给 fileId，前端得再请求一次文件信息接口 —— 那次请求大概率忘了带权限校验，
 * 于是"看不见附件的人拿到文件名"这件事会在第二个接口上发生。
 *
 * @param purpose 用途标签（EVIDENCE=证据 / SPEC=规格 / PHOTO=现场照片 …）
 */
public record AttachmentVO(
        Long id,
        String ownerType,
        Long ownerId,
        Long fileId,
        String fileName,
        Long fileSize,
        String purpose,
        Integer sortOrder,
        Long createdBy,
        String createdByName,
        LocalDateTime createdAt
) {
}
