package com.aiplm.plm.core.dto;

/**
 * 一次密级判定的结果（P1.5 密级与水印）。
 *
 * <p>★ 这个值是**每次算出来的**，不是从某一列读出来的。密级有四个来源，优先级：
 * <ol>
 *   <li>{@code doc_revision.security_level_code} —— 版本级覆盖</li>
 *   <li>{@code doc.security_level_code} —— 文档主数据</li>
 *   <li>{@code md_access_policy}(DOC_SEC_*) —— 按分类/类型推导</li>
 *   <li>字典里 rank 最低的那一级</li>
 * </ol>
 * 若把它也存成一列，就出现了"两个列说同一件事"，而且其中一个永远是旧的 ——
 * 所以 {@code source} 字段必须回给调用方：**让人看见这个密级是哪来的**，
 * 否则用户会在界面上看到密级与自己设的不一样，而没有任何线索。
 *
 * @param source                来源标记：REVISION / DOC / POLICY / DEFAULT
 * @param callerRank            调用者的密级上限 rank
 * @param permitted             调用者是否可读
 * @param watermarkRequired     预览/打印是否必须带水印
 * @param printApprovalRequired 打印是否需要先审批
 */
public record DocSecurityVO(
        Long docId,
        String docNumber,
        String docName,
        String levelCode,
        String levelName,
        int rank,
        String source,
        String callerLevelCode,
        int callerRank,
        boolean permitted,
        boolean watermarkRequired,
        boolean printApprovalRequired
) {
}
