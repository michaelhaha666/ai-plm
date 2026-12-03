package com.aiplm.plm.core.dto;

/**
 * 变更影响项的一行（UC-CHG-02 的评估产出）。
 *
 * <p><b>{@code released} 与 {@code warning} 为什么必须在读侧一起给出</b>：
 * UC-CHG-02 AC-4 要求"影响项包含未发布对象时给出警告"。
 * 这条警告有用的前提是它出现在<em>评估时</em>，而不是执行失败后 ——
 * 改一个从未发布过的对象通常意味着流程倒置（东西还没定就开始改），
 * 评估阶段看到警告可以退回，执行阶段才发现就已经产生了一堆无用版本。
 */
public record AffectedItemVO(
        Long id,
        /** PART_REVISION / DOC_REVISION / BOM_LINE / BOM_STRUCTURE */
        String targetType,
        Long targetId,
        /** 对象编码（物料编码 / 文档编号），列表上唯一能认出它是谁的东西 */
        String targetCode,
        String targetName,
        /** 评估时的版本快照 */
        String targetRevision,
        /** 处置策略 → md_dict(CHANGE_IMPACT_STRATEGY) */
        String impactType,
        /** AUTO = 系统反查 / MANUAL = 人工添加 */
        String source,
        String impactReason,
        String execState,
        /** 该对象当前是否已发布；null = 该类型无从判断是否发布 */
        Boolean released,
        /** 评估期警告，如"对象尚未发布"；null = 无 */
        String warning,
        /** 业务锁：被本变更单独占，任何人（含 ADMIN）不可检出 */
        Boolean locked,
        /** 执行后回填的"原版本 → 新版本"两侧；未执行则为 null */
        String oldLabel,
        String newLabel,
        /** 变号产生的新编码；只有 RENUMBER 才有 */
        String newNumber
) {
}
