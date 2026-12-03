package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 文档发放单（受控副本的分发批次）。
 *
 * <p>★ <b>为什么"发放"要独立成一张单据，而不是"给某人加个查看权限"</b>：
 * 受控副本的本质是<b>一份带编号的实物/电子拷贝</b>，它有生命周期
 * （发出 → 签收 → 作废回收）。权限模型回答不了两个问题：
 * <ol>
 *   <li>"第 3 号副本在谁手上" —— 权限只有"有/没有"，没有副本编号；</li>
 *   <li>"旧版本收回了没有" —— 权限改了之后旧版本是否还在别人手里，无从追溯。</li>
 * </ol>
 * 而这两个问题正是质量体系外审必查项。所以发放必须是单据，且<b>锁死具体版本</b>
 * （见 {@code DocDistributionTarget.docRevisionId}）。
 *
 * <p>★ <b>{@code securityLevelCode} 是发放时刻的密级快照</b>：
 * 发放之后文档被降密，不应该影响已经发出去的那些副本的定级 ——
 * 那些副本上盖的就是当时的密级章。跟着主数据变会让"回收范围"算不出来。
 *
 * <p>状态机：DRAFT → ISSUED →（PARTIAL）→ CLOSED，或任意阶段 CANCELLED。
 * 状态转换的合法性校验在 Service 层集中做，不靠数据库约束 ——
 * 因为"为什么不能这么转"要能说清楚（例如已签收的副本不许直接取消，必须先回收）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_distribution")
public class DocDistribution extends BaseEntity {

    /** 发放单号，来自 md_number_rule(DIST_NUMBER) */
    private String distNo;

    /** 命中的发放策略（md_access_policy）；人工发起时为 null */
    private Long policyId;

    /** AUTO=发布触发 / MANUAL=人工发起 */
    private String triggerType;

    /** DRAFT / ISSUED / PARTIAL / CLOSED / CANCELLED */
    private String state;

    /** 发放渠道，字典 DIST_CHANNEL（SYSTEM/EMAIL/OA/PRINT） */
    private String channelCode;

    /** 发放时的密级快照；跟随主数据变化会让回收范围算不出来 */
    private String securityLevelCode;

    /** 因哪个变更单触发的发放（可空：并非所有发放都由变更驱动） */
    private Long changeId;

    private LocalDateTime issuedAt;

    private Long issuedBy;

    private LocalDateTime closedAt;

    private String remark;

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
