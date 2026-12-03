package com.aiplm.plm.core.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * PBOM 与源 EBOM 的反向 diff。
 *
 * <p><b>为什么按"物料"聚合而不是严格按行号逐行比</b>：
 * PBOM 行挂工序，一行 EBOM 很可能被拆到两道工序各投一次（总装 + 调试）。
 * 严格按行号比会把"一拆二"报成"删一行 + 加两行"，
 * 于是每次转换都有一屏红色差异，人就再也不看它了 —— 这比没有 diff 更糟。
 * 行号作为线索返回，只在"量变了"时用作定位提示。
 */
public record PbomDiffVO(
        Long routeId,
        String routeCode,
        Long structureId,
        int ebomLineCount,
        int pbomLineCount,
        int missingCount,
        int extraCount,
        int qtyChangedCount,
        List<RowDiffVO> rows
) {

    /** @param kind MISSING=EBOM 有 PBOM 没有 / EXTRA=PBOM 多出来 / QTY_CHANGED=量或损耗变了 */
    public record RowDiffVO(
            String kind,
            String partNumber,
            String partName,
            String ebomLineNumbers,
            String pbomLineNumbers,
            BigDecimal ebomQty,
            BigDecimal pbomQty,
            BigDecimal ebomScrapRate,
            BigDecimal pbomScrapRate,
            String note
    ) {
    }
}
