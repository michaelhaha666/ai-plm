package com.aiplm.plm.core.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * 创建变更申请 ECR（UC-CHG-02）。
 *
 * <p>{@code issueIds} 可空 —— 允许"没有对应问题"的申请（内部主动优化），
 * 但那样的问题在报表上要能被单独统计出来，所以本命令不为它兜底造 issue。
 *
 * <p>{@code seedPartIds} 是"我要改哪些物料"，只用于生成影响项<b>候选</b>
 * （见 {@code ChangeService#suggestAffected}），创建时不自动写影响项 ——
 * 机器给的清单必须经人确认才落库，这是起草-确认在变更域的形态。
 */
public record CreateEcrCmd(
        String name,
        String description,
        /** 设计变更/工艺变更/物料替代/供应商变更 */
        String category,
        String priority,
        List<Long> issueIds,
        String milestoneCode,
        LocalDate targetDate,
        /** 种子物料（part.id），用于反查影响项候选 */
        List<Long> seedPartIds
) {
}
