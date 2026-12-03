package com.aiplm.plm.core.dto;

/**
 * 添加一个影响项。
 *
 * <p>{@code source} 由调用方给：反查候选被勾选后落库时是 {@code AUTO}
 * （保留"这是机器算出来的"这一事实），人工补的是 {@code MANUAL}。
 * 服务层不做推断 —— 推断错了就把两种来源混在一起，之后无法区分。
 */
public record AddAffectedCmd(
        /** PART_REVISION / DOC_REVISION */
        String targetType,
        Long targetId,
        /** 处置策略 → md_dict(CHANGE_IMPACT_STRATEGY)，空 = REVISE */
        String impactType,
        /** 为什么会受影响（反查路径 / 人工说明） */
        String impactReason,
        /** AUTO / MANUAL，空 = MANUAL */
        String source
) {
}
