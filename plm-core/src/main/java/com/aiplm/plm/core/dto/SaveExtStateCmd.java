package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;

/**
 * 写一条外部状态投影。
 *
 * <p>{@code (ownerType, ownerId, domainCode)} 唯一 —— 同一对象在同一外部域只有一个当前状态。
 * 状态是"当前值"而不是"流水"：要看历史请查外部系统或审计表，
 * 在本地堆状态流水会与外部系统的真相产生分歧。
 */
public record SaveExtStateCmd(

        @NotBlank(message = "挂载方类型不能为空")
        String ownerType,

        @NotNull(message = "挂载方 id 不能为空")
        Long ownerId,

        @NotBlank(message = "外部域不能为空")
        String domainCode,

        @NotBlank(message = "外部状态不能为空")
        String stateCode,

        String stateLabel,
        Boolean isBlocking,
        LocalDateTime validFrom,
        LocalDateTime validTo,
        String remark
) {
}
