package com.aiplm.plm.core.dto;

/**
 * 视图转换规则（{@code md_view_transition}）。
 *
 * <p>★ 「设计 BOM → 制造 BOM 要剔除虚拟件」这句话，在这里是 <b>{@code copyRulesJson}
 * 里的一条数据</b>，不是代码里的一个 {@code if}。改规则 = 改一行 JSON。
 *
 * <p>这类"业务约定"最容易被写成 if（因为写 if 最快），代价是：客户说
 * "制造视图还要剔除客户指定的不采购件"时，你只能改代码发版。
 */
public record ViewTransitionVO(
        Long id,
        String fromViewCode,
        String fromViewName,
        String toViewCode,
        String toViewName,
        /** 要求源结构处于哪个状态才允许转换；null = 不限 */
        String conditionStatus,
        Boolean conditionViewLatest,
        /** COPY_BOM=复制结构 / DERIVE_BOM=按规则派生 / MANUAL=人工搭建 */
        String transformPolicy,
        /** 目标视图无结构时是否自动创建 */
        Boolean autoCreate,
        String copyRulesJson,
        /** 人话解释这条规则会剔除什么，界面直接显示，避免用户去读 JSON */
        String ruleSummary,
        Boolean enabled,
        Integer sortOrder
) {
}
