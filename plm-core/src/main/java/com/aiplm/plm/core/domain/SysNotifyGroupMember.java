package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 通知组成员（{@code sys_notify_group_member}，STATIC 组用）。
 *
 * <p>★ 这张表<b>没有 deleted_at</b>（V1_10 只补了审计列）—— 继承 {@link BaseTimeEntity}
 * 而不是 {@code BaseAuditEntity}，否则实体列对齐闸门会红，且第一次查询就 Unknown column。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_notify_group_member")
public class SysNotifyGroupMember extends BaseTimeEntity {

    private Long groupId;

    /** USER / ROLE / ORG */
    private String memberType;

    private Long memberId;

    /** 覆写默认通道 */
    private String channelCode;
}
