package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 通知组维护端的一行（含<b>静态成员明细</b>）。
 *
 * <p><b>★ 为什么不用 {@link NotifyGroupVO}</b>：那个 VO 的 {@code resolved} 是
 * "针对某张变更单解析出来的收件人"，随单据而变；维护页要看的是
 * "这个组<b>配了谁</b>"（静态名单的原始行），两者混在一个字段里，
 * 编辑时回填就会把"解析结果"当成"配置"再存回去 —— 存一次，规则就固化成名单了。
 *
 * <p>{@code preview} 才是解析结果，且只在传了 {@code previewChangeId} 时给出。
 */
public record NotifyGroupAdminVO(
        String id,
        String groupCode,
        String name,
        /** STATIC / DYNAMIC */
        String groupType,
        String ruleJson,
        String channelCode,
        String description,
        Boolean enabled,
        /** 静态成员行数（DYNAMIC 组恒为 0） */
        int memberCount,
        /** 静态成员明细 */
        List<Member> members,
        /** 试解析结果：带 previewChangeId 才有值，DYNAMIC 组据此回答"这个组现在会通知谁、为什么" */
        List<Preview> preview
) {

    public record Member(
            String id,
            /** USER / ROLE / ORG */
            String memberType,
            String memberId,
            /** 显示名（用户显示名 / 角色名 / 组织名）；对象已删时为「已删除#id」 */
            String memberName,
            String channelCode
    ) {
    }

    public record Preview(String userId, String userName, String reason) {
    }
}
