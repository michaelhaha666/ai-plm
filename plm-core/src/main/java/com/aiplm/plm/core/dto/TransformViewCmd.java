package com.aiplm.plm.core.dto;

/**
 * 视图转换请求（设计 BOM → 制造 BOM）。
 *
 * <p>{@code transformPolicy} 不在这里传 —— 它由 {@code md_view_transition} 决定。
 * 允许调用方指定策略会绕过"剔除虚拟件"这类已固化的派生规则，
 * 而那正是多视图能成立的关键（同一父件下两份 BOM 各自成立又不互相污染）。
 *
 * <p>{@code overwrite} 默认 false：目标视图已有结构时，直接覆盖会静默丢掉人工改过的内容。
 * 需要覆盖必须显式说。
 */
public record TransformViewCmd(
        Long fromStructureId,
        String toViewCode,
        Boolean overwrite,
        /** 是否只预览（不落库），用于前端"转换前看差异" */
        Boolean dryRun
) {
}
