package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 变更时间轴上的一步（{@code change_action_log}）。
 *
 * <p>{@code operatorName} 而不是只给 id：时间轴是给人看"谁批的"，
 * 给 id 等于让人再去查一次用户表 —— 而变更审计最常见的场景就是
 * 半年后有人问"这个 B 版是谁批的"。
 */
public record ChangeActionLogVO(
        Long id,
        String action,
        String fromState,
        String toState,
        String targetType,
        Long targetId,
        String detail,
        Long operatorId,
        String operatorName,
        LocalDateTime operatedAt
) {
}
