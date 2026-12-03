package com.aiplm.plm.core.dto;

/**
 * 系统反查给出的影响项<b>候选</b>（未落库）。
 *
 * <p>★ <b>只给候选、不直接写库</b>，这是 AI 原生定位（docs/21）在变更域的落点：
 * 反查是确定性图算法（BOM 闭包 + 文档引用），它算得快但<b>算得宽</b> ——
 * 一个标准件被几百个父件引用时，全量纳入会让影响项清单长到没有人真看。
 * 所以它给出候选 + 反查路径（{@code reason}），由人来勾。
 *
 * <p>{@code reason} 必须带上路径而不是只说"受影响"：
 * 评估者要据此判断"这条引用要不要一起改"，没有路径就只能凭感觉取舍。
 */
public record AffectedSuggestVO(
        String targetType,
        Long targetId,
        String targetCode,
        String targetName,
        String targetRevision,
        /** 1 = 直接父件；>1 = 隔代祖先；0 = 就是种子本身 */
        int depth,
        /** 为什么受影响（含反查路径），直接写进 change_affected_item.impact_reason */
        String reason,
        Boolean released
) {
}
