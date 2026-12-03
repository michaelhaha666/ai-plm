package com.aiplm.plm.core.dto;

/**
 * 统计重建的结果。
 *
 * <p>★ 除了"重建了多少行"，还必须有 {@code generalCount} 与 {@code threshold}：
 * 通用件数量是客户最关心的一个数（它决定了标准的推行范围），
 * 而这个数<b>完全由阈值决定</b>。只报数量不报阈值，
 * 两个月后看到"通用件从 200 变成 180"时无从判断是物料结构变了还是阈值被改了。
 */
public record UsageRebuildResultVO(
        Integer partCount,
        Integer generalCount,
        Integer threshold,
        Integer elapsedMs,
        /** 阈值来自哪里：REQUEST=调用方传的 / CAPABILITY=能力开关配置 / DEFAULT=兜底 */
        String thresholdSource
) {
}
