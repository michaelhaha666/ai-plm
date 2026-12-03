package com.aiplm.plm.core.dto;

/**
 * 视图定义（含能力开关状态）。
 *
 * <p>★ 这是"视图集合不写死在代码里"的对外体现：
 * {@code viewCode} / {@code viewRole} / {@code capabilityCode} 全部来自 {@code md_view} 表的一行。
 * 插一行就多一个视图，不需要改代码、不需要重启。
 *
 * <p>{@code capabilityEnabled} 是<b>推定</b>出来的，不是表里的列：
 * 若视图绑了能力（{@code capabilityCode} 非空），则该能力未启用时视图不可用。
 * 由服务端在返回前算好并给出 {@code disabledReason}，
 * 避免每个前端页面各写一遍"这个视图为什么是灰的"。
 */
public record ViewVO(
        Long id,
        String viewCode,
        String name,
        /** NATIVE=可独立建结构 / TRANSFORM=转换得到 / REFERENCE=只读参考 */
        String viewRole,
        /** 是否发布基准视图（全租户应恰有一个） */
        Boolean isPrimary,
        String codePrefix,
        String capabilityCode,
        /** 表里的 enabled */
        Boolean enabled,
        /** 综合 enabled + 能力开关后的最终可用性 */
        Boolean available,
        /** 不可用的人话原因；可用时为 null */
        String disabledReason,
        String configJson,
        String description,
        Integer sortOrder
) {
}
