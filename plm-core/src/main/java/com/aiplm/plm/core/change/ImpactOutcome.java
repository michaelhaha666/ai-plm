package com.aiplm.plm.core.change;

import com.aiplm.plm.core.domain.ChangeAffectedItem;

/**
 * 一条影响项执行完的结果（UC-CHG-04）。
 *
 * @param newLabel    新大版本标签（B）；升版才有，其余为 {@code null}
 * @param newRevisionId 升版产生的新版本 id → 回填 {@code new_revision_id}
 * @param newTargetId   变号产生的新对象 id → 回填 {@code new_target_id}
 * @param execState   DONE / SKIPPED；决定这一行算不算"已处置"
 * @param note        给人看的一句话（"A → B" / "红线标记，不改版本"）
 */
public record ImpactOutcome(String newLabel, Long newRevisionId, Long newTargetId,
                            String execState, String note) {

    /** 把结果回填到影响项上，并回答"这一项的原版本标签是什么"。 */
    public String applyTo(ChangeAffectedItem item, String oldLabel) {
        item.setOldLabel(oldLabel);
        item.setNewLabel(newLabel);
        item.setNewRevisionId(newRevisionId);
        item.setNewTargetId(newTargetId);
        item.setExecState(execState);
        item.setExecNote(note);
        return oldLabel + " → " + (newLabel == null ? "（不变）" : newLabel);
    }
}
