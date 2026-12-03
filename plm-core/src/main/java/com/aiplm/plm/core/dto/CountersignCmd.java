package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 紧急变更的事后补签。
 *
 * <p><b>★ 补签刻意<b>不改变更状态</b></b>：变更已经执行完了，
 * 把它推回任何中间态都等于宣布"这件事还没做完"，而它已经做完了。
 * 状态机里因此没有 COUNTERSIGN 这条边，它登记在
 * {@code md_dict(CHANGE_SPECIAL_ACTION)} —— 是"不迁移状态的动作"。
 *
 * <p><b>★ 否决（pass=false）不是撤销</b>：执行已经发生，改变不了。
 * 否决记下来的是"有人事后复核认为这次不该这么走"，
 * 那本身就是审计要的证据 —— 所以必须填理由（needComment=true）。
 */
public record CountersignCmd(
        Boolean pass,
        @NotBlank(message = "补签必须填写意见 —— 没理由的补签在台账上无法解释")
        String comment
) {
}
