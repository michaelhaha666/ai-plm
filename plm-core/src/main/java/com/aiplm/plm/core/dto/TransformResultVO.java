package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 视图转换的结果（也用于 dryRun 预览）。
 *
 * <p>{@code excluded} 必须逐条给出<b>为什么被剔除</b>。
 * "复制了 288 行、剔除了 12 行"这种回答没用 —— 用户会问"那 12 行是哪些、凭什么"。
 * 制造 BOM 与设计 BOM 行数不一致时，这份清单是唯一的解释依据。
 *
 * <p>{@code dryRun=true} 时 {@code toStructureId} 为 null 且库中无任何写入 ——
 * "转换前先看差异"是刚需：直接覆盖目标视图（可能有人工改过的内容）是不可逆的。
 */
public record TransformResultVO(
        Long fromStructureId,
        String fromViewCode,
        String toViewCode,
        /** COPY_BOM / DERIVE_BOM / MANUAL */
        String transformPolicy,
        Long toStructureId,
        Boolean targetCreated,
        Boolean overwritten,
        Integer copiedLines,
        Integer excludedLines,
        /** 人话：第 30 行（子件 P-2001）被剔除 —— 因为它是虚拟件 */
        List<String> excluded,
        List<String> warnings,
        Boolean dryRun
) {
}
