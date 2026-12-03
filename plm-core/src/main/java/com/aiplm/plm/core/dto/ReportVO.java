package com.aiplm.plm.core.dto;

import java.util.List;
import java.util.Map;

/**
 * 企业报表（registry report-enterprise）：一张固定口径的表。
 *
 * <p>{@code scopeNote} 必须写清"这张表的数是按什么算的"（快照 / 本期 / 归属组织）——
 * 报表最常见的事故不是算错，而是两个人拿着口径不同的同名数字吵架。
 * {@code truncated}：明细超过上限被截断时为 true，前端要明说，不能让人以为这就是全部。
 */
public record ReportVO(
        String kind,
        String title,
        String scopeNote,
        List<Column> columns,
        List<Map<String, Object>> rows,
        Map<String, Object> totals,
        boolean truncated
) {

    /** type：text / number / percent / date —— 前端与 Excel 导出按它决定格式与对齐 */
    public record Column(String key, String title, String type) {
    }
}
