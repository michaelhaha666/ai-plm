package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 新建 / 修改通知组。
 *
 * <p><b>★ {@code groupCode} 只在新建时生效</b>：改它会被 80042 拒掉。
 * 编码是规则（{@code rule_json} 里的 roles）、默认组匹配（前端按
 * {@code NG_CHANGE_DEFAULT} 找默认组）和运维脚本共同引用的东西，
 * 改一次编码，引用的地方不会报错 —— 只会静默地不再命中。
 *
 * <p><b>★ {@code members} 是<b>整份替换</b></b>：提交什么就是什么，没有"只加不删"的语义。
 * 增量接口在并发下会出现"两个人各删各的、结果都还在"。
 */
public record SaveNotifyGroupCmd(
        /** null = 新建 */
        String id,
        String groupCode,
        String name,
        /** STATIC / DYNAMIC */
        String groupType,
        /** DYNAMIC 的解析规则（JSON 字符串）。STATIC 组忽略 */
        String ruleJson,
        String channelCode,
        String description,
        Boolean enabled,
        /** STATIC 的成员（整份替换） */
        List<Member> members
) {

    public record Member(
            /** USER / ROLE / ORG */
            String memberType,
            String memberId,
            String channelCode
    ) {
    }
}
