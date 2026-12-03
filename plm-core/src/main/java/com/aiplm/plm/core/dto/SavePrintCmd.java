package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 提交打印申请。
 *
 * <p>★ <b>{@code purpose} 不做必填</b>：强制必填的结果是所有人填"生产需要"，
 * 得到一份看起来完整、实际零信息的台账。
 * 用途字段的价值在于有人愿意写清楚，而不是在于每行都有字。
 */
public record SavePrintCmd(
        @NotNull(message = "必须指定要打印的文档版本")
        String docRevisionId,
        @Min(value = 1, message = "申请份数至少为 1")
        Integer requestedCopies,
        String purpose
) {
}
