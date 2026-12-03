package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 变更影响分析（一张"改这个会牵动多少东西"的聚合视图）。
 *
 * <p><b>★★ 这一页最要紧的字段是 {@code unevaluated}</b> ——
 * 机器反查出来、但人还没勾进影响项的那些对象。
 *
 * <p>为什么必须单独列出来：一个标准件被几百个父件引用时，
 * "影响项清单"里如果只有人勾过的那几条，看的人会以为评估做完了。
 * 而没勾的那些只有两种可能：评估过认为不影响，或者根本没看。
 * <b>这两种在台账上长得一模一样，但法律含义相反</b> ——
 * "清单上写着"在追责时等于"人确认过"。
 *
 * <p>所以：{@code evaluated}（已评估）与 {@code unevaluated}（算出来但没勾）
 * 必须是两个清单，绝不能合并成一个"影响面"。
 */
public record ImpactAnalysisVO(
        String changeId,
        String changeNo,
        String stateCode,
        /** 已入影响项的条目（人勾过或人工加的） */
        List<ImpactItem> evaluated,
        /** ★ 机器反查出来但还没入影响项的 —— 这是"还没评估"的证据，不是噪音 */
        List<Candidate> unevaluated,
        /** 风险提示：通用件、已发布的父件、跨机型数高的件 */
        List<Risk> risks,
        /** 汇总 */
        Integer evaluatedCount,
        Integer unevaluatedCount,
        Integer parentCount,
        Integer docCount,
        Integer generalPartCount,
        /** 反查是否被截断（父件太多只取了一部分） */
        Boolean truncated,
        Integer maxDepth
) {

    /** 一个已评估的影响项 + 它在图上牵动的父件与文档 */
    public record ImpactItem(
            String affectedItemId,
            String targetType,
            String targetId,
            String targetCode,
            String targetName,
            /** 受影响时的大版本快照 */
            String targetRevision,
            String impactType,
            String impactReason,
            /** AUTO = 系统反查 / MANUAL = 人工添加 */
            String source,
            String execState,
            /** 这个对象牵动的父件（一层） */
            List<ParentRef> parents,
            /** 描述它的文档数 */
            Integer docCount,
            /** 使用统计（可能为 null：还没重建统计） */
            PartUsageStatVO usage
    ) {
    }

    /** 机器算出来、等待人勾选的候选 */
    public record Candidate(
            String targetType,
            String targetId,
            String targetCode,
            String targetName,
            /** 为什么会受影响（反查路径） */
            String reason,
            Integer depth
    ) {
    }

    /**
     * 一条风险提示。
     *
     * <p>{@code kind} 是机器能判的几类：
     * GENERAL_PART（通用件，一改牵动很多机型）、
     * RELEASED_PARENT（父件已发布，改它必须走变更单）、
     * WIDE_USAGE（跨机型数高）、
     * STALE_STAT（统计已过期，这个判断本身可能不准）。
     */
    public record Risk(String kind, String targetCode, String message) {
    }

    public record ParentRef(String partId, String partNumber, String partName,
                            Integer depth, String revision, String stateCode) {
    }
}
