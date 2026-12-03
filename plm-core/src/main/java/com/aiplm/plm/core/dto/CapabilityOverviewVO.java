package com.aiplm.plm.core.dto;

import java.util.List;
import java.util.Map;

/**
 * 能力总览（给 AI 助手与管理页共用）。
 *
 * <p>★ 这个结构的存在理由是"必须有总量工具"：
 * 模型在被问"系统支持工艺吗"时，如果只拿到一条空结果，会<b>谎报"不支持"</b>——
 * 而实际答案可能是"能力已登记但本租户未启用"。把三态（登记/启用/生效）一次给全，
 * 模型才能答对。这与 PLM-MCP 的 {@code plm_overview} 是同一个道理。
 */
public record CapabilityOverviewVO(
        /** 登记的能力总数（不含"明确不做"，那些根本没登记） */
        Integer registeredCount,
        /** 已实现（GA）数量 */
        Integer gaCount,
        Integer betaCount,
        /** 预留（结构在位、代码未启用）数量 —— 这是"预留"与"不做"的分界 */
        Integer reservedCount,
        /** 本租户此刻真正生效的数量 */
        Integer effectiveCount,
        /** 按分组统计：{EXT: 6, DOC: 4, ...} */
        Map<String, Integer> byCategory,
        /** 预留清单（name + blockedBy），供"我们预留了什么"这个问题直接回答 */
        List<CapabilityVO> reserved
) {
}
