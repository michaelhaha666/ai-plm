package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 把一张变更单切到紧急快车道。
 *
 * <p><b>★ 理由必填</b>：{@code priority=URGENT} 只表达"很急"，
 * 而快车道是一把<b>绕过审批</b>的刀。允许无需解释地走快车道，
 * 等于给了一条"悄悄绕开 CCB"的通道 —— 事后查得出是谁点的，查不出为什么。
 */
public record EmergencyCmd(
        @NotBlank(message = "走紧急快车道必须填理由 —— 「紧急」不能是一个无需解释的状态")
        String reason
) {
}
