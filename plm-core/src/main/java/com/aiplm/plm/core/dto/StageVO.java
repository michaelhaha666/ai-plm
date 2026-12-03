package com.aiplm.plm.core.dto;

/**
 * 研发阶段视图（前端下拉用）。
 */
public record StageVO(
        Long id,
        String stageCode,
        String name,
        Long ownerId,
        String ownerType,
        String icon,
        String color,
        int sortOrder
) {
}
