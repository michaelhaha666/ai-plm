package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 通知组 + （可选）针对某张变更单的解析结果。
 *
 * <p>{@code resolved} 只在带了 changeId 预览时给出：DYNAMIC 组的成员
 * <b>依赖上下文</b>（发起人、受影响对象的负责人随单据而变），脱离单据谈"组里有谁"没有意义。
 */
public record NotifyGroupVO(
        String id,
        String groupCode,
        String name,
        /** STATIC / DYNAMIC */
        String groupType,
        String ruleJson,
        String channelCode,
        String description,
        Boolean enabled,
        List<Member> resolved,
        /** 按适用范围（rule_json.scope：always / categories / clsPrefixes）是否建议签发时选中；不带 changeId 时为 null */
        Boolean suggested,
        /** 建议的原因（给签发人看"为什么帮你选了它"） */
        String suggestReason
) {

    /** 解析出的一个收件人，{@code reason} 回答"为什么是他" */
    public record Member(String userId, String userName, String reason) {
    }
}
