package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 紧急快车道的三组事实（UC-CHG-05 AC-5）。普通变更为 null —— 不是一个全 false 的对象：
 * 详情页靠"有没有这一块"判断要不要显示快车道面板，全 false 的对象会让每张单都长出一块空面板。
 *
 * <p>{@code countersignState}：NONE / PENDING / DONE / REJECTED。
 * ★ PENDING = 已先执行、还没补签 —— 这是一笔显性欠账，此时 ECO 不能关闭。
 */
public record EmergencyVO(
        String reason,
        Long approvedBy,
        String approvedByName,
        LocalDateTime approvedAt,
        /** ★ 事实记录：是否在审批完成前就执行了 */
        boolean executedBeforeSign,
        String countersignState,
        Long countersignedBy,
        String countersignedByName,
        LocalDateTime countersignedAt,
        String countersignComment
) {
}
