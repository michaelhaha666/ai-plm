package com.aiplm.plm.core.dto;

import com.aiplm.plm.core.domain.MdNumberSegment;

import java.util.List;

/**
 * 编码规则的完整形态（规则 + 段），配置页一次取全。
 *
 * @param segments   该规则的段，按 sort_order
 * @param preview    按当前时间试算出来的编码样例，如 {@code PART-2026-0001}。
 *                   ★ 不是装饰：配置页上最常犯的错就是段顺序拼错、分隔符多一个少一个，
 *                   靠肉眼读段列表看不出来，看一眼样例立刻就发现了。
 * @param usageCount 正引用该规则的对象数（来自 md_type_policy），决定能不能删
 */
public record NumberRuleVO(
        Long id,
        String ruleCode,
        String name,
        String applicableType,
        Boolean enabled,
        List<MdNumberSegment> segments,
        String preview,
        long usageCount
) {
}
