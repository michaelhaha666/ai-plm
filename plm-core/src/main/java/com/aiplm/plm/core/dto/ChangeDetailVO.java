package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 变更单详情。
 *
 * <p>{@code sourceEcrNos} / {@code generatedEcoNo} 是三段式的两个接缝：
 * <ul>
 *   <li>ECO 详情里 {@code sourceEcrNos} 非空 = 这个单是从申请来的，能追溯到谁提的；</li>
 *   <li>ECR 详情里 {@code generatedEcoNo} 非空 = 这个申请已被批准并生成了执行单。</li>
 * </ul>
 * 两者都为空的 ECO 是"直接开的紧急变更" —— 这是合法状态，但必须<b>看得见</b>，
 * 否则"没有申请依据的变更"和"有依据的变更"在报表上混为一谈。
 */
public record ChangeDetailVO(
        ChangeVO header,
        /** 该 ECR 关联的问题 */
        List<ChangeIssueVO> issues,
        /** 该 ECO 落实的 ECR 编号（change_order_request） */
        List<String> sourceEcrNos,
        /** 该 ECR 批准后生成的 ECO 编号 */
        String generatedEcoNo,
        /**
         * 该 ECR 批准后生成的 ECO <b>id</b>。
         * 只有编号的话，用户批准后还得回列表按编号人肉找执行单 ——
         * 而"找不到刚生成的单子"会让人以为批准失败。★ 前端拿它直接跳详情（id 恒为字符串，docs/20 坑 11）。
         */
        Long generatedEcoId,
        List<AffectedItemVO> affected,
        List<ChangeActionLogVO> timeline,
        /** 评估期警告（如"影响项含未发布对象"） */
        List<String> warnings,
        /** 紧急快车道（UC-CHG-05 AC-5）；普通变更为 null */
        EmergencyVO emergency
) {
}
