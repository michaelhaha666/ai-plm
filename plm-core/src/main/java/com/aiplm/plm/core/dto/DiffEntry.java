package com.aiplm.plm.core.dto;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * BOM 差异的一条记录。
 *
 * <p>{@code changeKind} 取 <b>ADDED / REMOVED / CHANGED / SUBSTITUTE</b> 四值之一 ——
 * 这正是 PRD UC-BOM-06 AC-1 要求的四类差异（新增 / 删除 / 数量变更 / 替代变更）。
 * 前三类是"这一行本身变了没有"，第四类 {@code SUBSTITUTE} 是"这一行没变，
 * 但它的替代件变了" —— 后者在采购眼里是实打实的变更（备料清单换了一个件），
 * 而按行比字段的任何一种算法都看不见它，所以必须单列，不能并进 CHANGED。
 *
 * <p>{@code matchKey} 说明这条差异是"怎么认出来的"：
 * 看同一行号（LINE_NO）还是看同一个子件（PART）。
 * 这个字段不是装饰 —— BOM 比对有两种语义，答错会被用户当成 bug：
 * <ul>
 *   <li><b>按行号认</b>：行号 20 的子件从 A 换成了 B → 报"20 行变更"。
 *       与看图纸的人的直觉一致（"第 20 项改件了"）。</li>
 *   <li><b>按子件认</b>：件 X 原来在 20 行、现在在 30 行且用量从 2 变 4 →
 *       报"件 X 变更"。与采购/成本口径一致。</li>
 * </ul>
 * 两种都要给，用 {@code matchKey} 标明当前这条是按哪种口径算出来的。
 * 只给一种，另一拨人就会认为系统算错了。
 */
public record DiffEntry(
        String changeKind,
        String matchKey,
        String lineNumber,
        String path,
        Long partId,
        String partNumber,
        String partName,
        /** 变更的字段名（quantity / unit / findNumber / childRevision …）；新增/删除时为 null */
        String field,
        String oldValue,
        String newValue,
        BigDecimal oldQuantity,
        BigDecimal newQuantity,
        String note
) implements Serializable {
}
