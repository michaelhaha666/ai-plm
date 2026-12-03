package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 通知组（{@code sys_notify_group}）—— 把"该通知谁"变成数据。
 *
 * <p><b>★ DYNAMIC 组没有名单，只有规则</b>（{@code ruleJson}）：
 * {@code {"roles":["CCB"],"orgs":["DESIGN_DEPT"],"includeAuthor":true,"includeOwner":true,"includeAffectedOwner":true}}。
 * 收件人在<b>签发那一刻</b>才解析 —— 半年后 CCB 换了人，通知自动跟着换，
 * 不需要有人记得去改一份名单（而这件事一定没人记得）。
 *
 * <p>表在 V1_2 就建好了；本轮是第一次有代码读它。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_notify_group")
public class SysNotifyGroup extends BaseAuditEntity {

    private String groupCode;

    private String name;

    /** STATIC=固定名单 / DYNAMIC=规则解析 */
    private String groupType;

    private String ruleJson;

    /** 默认通道，成员可覆写 */
    private String channelCode;

    private String description;

    private Boolean enabled;
}
