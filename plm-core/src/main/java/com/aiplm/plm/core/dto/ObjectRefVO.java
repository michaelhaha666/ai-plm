package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 一条跨域引用实例。
 *
 * <p>★ {@code refCode} 存的是<b>业务编码</b>而不是外部主键 —— 外部主键会变
 * （ERP 换库、MES 重装），业务编码是跨系统稳定键。
 *
 * <p>{@code refName} / {@code refPayload} 是本地快照，作用是"外部系统不可达时列表仍可读"。
 * 没有它的话，CAPP 一停，PLM 里所有工艺引用都变成一堆编码。
 * 但要注意快照会过期，所以有 {@code syncState}：STALE 时前端标灰并提示回源。
 */
public record ObjectRefVO(
        Long id,
        String ownerType,
        Long ownerId,
        String domainCode,
        String domainName,
        String refType,
        String refCode,
        String refName,
        String refRevision,
        String refUrl,
        /** MANUAL / SYNCED / STALE */
        String syncState,
        LocalDateTime syncedAt,
        Boolean isPrimary,
        Integer sortOrder,
        String remark
) {
}
