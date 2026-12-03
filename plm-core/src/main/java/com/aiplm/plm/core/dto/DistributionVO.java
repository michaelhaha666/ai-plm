package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 发放单（含副本清单）。
 *
 * <p>★ <b>{@code ackProgress} 为什么单独返回而不是让前端除一下</b>：
 * "发了 10 份、签收 7 份、回收 1 份"里，分母到底算不算已回收的那份，
 * 是有业务约定的（回收后的副本不再计入待签收基数）。
 * 让前端自己算，这个约定就散落在 UI 与各个统计口径里，
 * 而发放台账是要给外审看的 —— 同样的数字两处算法不同是最难解释的问题。
 */
public record DistributionVO(
        String id,
        String distNo,
        String policyId,
        String policyCode,
        String triggerType,
        String state,
        String channelCode,
        String securityLevelCode,
        String changeId,
        LocalDateTime issuedAt,
        String issuedBy,
        LocalDateTime closedAt,
        String remark,
        Integer targetCount,
        Integer ackedCount,
        Integer recalledCount,
        /** 分母 = 未回收的副本数；已回收的不再计入待签收基数 */
        Integer pendingCount,
        List<DistTargetVO> targets,
        LocalDateTime createdAt
) {
}
