package com.aiplm.plm.core.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * BOM 行（平铺视角，用于表格模式与导出）。
 *
 * <p>与 {@link BomTreeNodeVO} 的区别：树节点回答"装配关系"，行加上下文回答"这一行本身"。
 * 编辑界面的右侧属性面板用的是这个。
 */
public record BomLineVO(
        Long id,
        Long structureId,
        String lineNumber,
        Long childPartId,
        String childPartNumber,
        String childPartName,
        String childPartCategory,
        String childSourceType,
        String childUnit,
        Long childRevisionId,
        String childRevision,
        Long resolvedRevisionId,
        Integer childCurrentIteration,
        BigDecimal quantity,
        String unit,
        String findNumber,
        String referenceDesignatorType,
        Boolean optional,
        Boolean phantom,
        Integer sortOrder,
        String remark,
        LocalDateTime createdAt
) {
}
