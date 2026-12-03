package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 外部状态投影（本地状态与外部状态分离）。
 *
 * <p>★ 这张 VO 直接对应签字单 S2 里最容易签错的一条：
 * 「设计停用」与「采购停用」是<b>两个不同事实</b>。
 * 本地生命周期状态在 {@code part_revision.state_code}，
 * 外部域的状态（ERP 的采购停用、MES 的已停线）投影到 {@code sys_object_ext_state}，
 * 两者并存、互不覆盖。所以这条 VO 里<b>没有</b> {@code status} 这种字段，
 * 只有 {@code (domainCode, stateCode)} 组合。
 *
 * <p>{@code isBlocking} 让下游闸门可以直接判"能不能采购"，不必知道 ERP 的状态机。
 */
public record ExtStateVO(
        Long id,
        String ownerType,
        Long ownerId,
        String domainCode,
        String domainName,
        String stateCode,
        String stateLabel,
        Boolean isBlocking,
        LocalDateTime validFrom,
        LocalDateTime validTo,
        LocalDateTime syncedAt,
        String remark
) {
}
