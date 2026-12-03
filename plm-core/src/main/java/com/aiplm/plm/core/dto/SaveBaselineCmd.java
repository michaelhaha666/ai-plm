package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 建一条 BOM 基线。
 *
 * <p>★ {@code snapshotId} 可空（起草时可以先不定格），
 * 但<b>冻结时必须已经定格</b> —— 没有快照的"冻结基线"是一个空承诺：
 * 它说"以这一版为准"，却拿不出这一版到底有什么。
 *
 * <p>★ {@code partRevisionId} 必填：基线锁的是<b>版本</b>。
 */
public record SaveBaselineCmd(
        String id,
        @NotBlank(message = "基线编码不能为空")
        String baselineCode,
        @NotBlank(message = "基线名称不能为空")
        String name,
        String partId,
        String partRevisionId,
        String structureId,
        String snapshotId,
        String description,
        String baselineDate,
        String changeId
) {
}
