package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 一个对象正被哪张变更单动（UC-CHG-03 AC-4 的"正在 ECO-xxx 变更中"）。
 *
 * @param locked true = 业务锁已上（任何人不可检出）；false = 仅在影响清单里、还没上锁
 *               这两个必须分开：<b>"被纳入评估"不等于"被锁住"</b>。
 *               混成一个标志的结果是：评估阶段所有人就不能改对象了，
 *               而评估恰恰是最需要改的时候。
 */
public record ChangeLockVO(
        String targetType,
        Long targetId,
        Long changeId,
        String changeNo,
        String changeType,
        String stateCode,
        Boolean locked,
        Long lockedBy,
        String lockedByName,
        LocalDateTime lockedAt
) {
}
