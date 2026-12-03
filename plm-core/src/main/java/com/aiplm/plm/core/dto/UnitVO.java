package com.aiplm.plm.core.dto;

import java.math.BigDecimal;

/**
 * 计量单位视图（前端下拉用）。
 *
 * <p>返回 {@code factor / unitShift / isSi} 是刻意的：前端现在用不上，
 * 但将来 BOM 用量在"米 vs 毫米"之间换算时，界面需要显示"1 M = 1000 MM"这类提示。
 * 若接口一开始只回编码和名字，那天就得改接口版本。
 */
public record UnitVO(
        Long id,
        String unitCode,
        String name,
        String quantityType,
        boolean isSi,
        String baseUnitCode,
        BigDecimal factor,
        BigDecimal unitShift,
        int sortOrder
) {
}
