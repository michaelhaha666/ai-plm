package com.aiplm.plm.core.dto;

/**
 * 变更单状态流转（可配置审批链的一次点击）。
 *
 * <p>动作名取自 {@code md_dict(CHANGE_TRANSITION)} 的 dict_code
 * （SUBMIT / START_REVIEW / APPROVE / REJECT / IMPLEMENT / VERIFY / CLOSE / CANCEL）。
 * 服务端<b>不认硬编码的动作枚举</b> —— 加一级会签只是往字典里插一行，
 * 业务代码不变（docs/12 D5：规则是数据）。
 */
public record ChangeTransitionCmd(
        String action,
        /** 意见 / 驳回理由；REJECT 与 CANCEL 必填 */
        String comment
) {
}
