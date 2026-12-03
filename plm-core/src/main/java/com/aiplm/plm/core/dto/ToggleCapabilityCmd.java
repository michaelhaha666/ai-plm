package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 启用/停用一个能力。
 *
 * <p>只传目标状态而不是"切换"：切换操作在网络重试下会来回翻转，
 * 而"启用"是幂等的。运维点两次「启用」不该变成"启用又停用"。
 */
public record ToggleCapabilityCmd(
        @NotNull(message = "enabled 不能为空")
        Boolean enabled
) {
}
