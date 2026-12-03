package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 物料列表项。展平了"当前大版本/当前小版本/当前状态"，因为列表页要一眼看出
 * "这个件是 A.2 还是 B.1、发布没发布、在谁手上"。
 */
public record PartVO(
        Long id,
        String partNumber,
        String name,
        Long typeId,
        String typeCode,
        String typeName,
        String unit,
        String sourceType,
        String stageCode,
        /** 当前大版本 A/B/C */
        String currentRevision,
        /** 当前展示版本 A.1 / A.2 / B.1 */
        String currentVersion,
        String lifecycleState,
        Boolean checkedOut,
        LocalDateTime createdAt,
        /** 被替代物料编号（变号产生）；NULL = 未变号。列表页据此把"这个号已经不用了"直接摆出来 */
        String supersededByPartNumber,
        Long supersededByPartId
) {
}
