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
 * 变更问题（{@code change_issue}）—— 变更闭环的入口：有人发现"这里不对"。
 *
 * <p><b>为什么要单独一张表，而不是"变更单上写一段描述"</b>：
 * 一个 ECO 常常合并解决多个问题（客户投诉 + 供应商断货 + 质量问题），
 * 而问题与 ECO 之间是多对多。把问题塞进变更单的备注里，半年后就只剩
 * "不知道当初为什么改" —— 而变更审计要回答的正是这个问题。
 *
 * <p>{@code initiator} 是<b>文本</b>不是用户 id：提出问题的常常是客户或供应商的
 * 具体的人，他不在本系统里。强行建个外部账号等于给每个客诉建一个僵尸用户。
 *
 * <p>本表<b>没有 updated_by</b>（V1.0 建表时如此），所以不能继承 {@link BaseAuditEntity} ——
 * 继承会让 MyBatis-Plus 生成带 {@code updated_by} 的 UPDATE 语句而直接报错。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_issue")
public class ChangeIssue extends BaseEntity {

    private String issueNo;

    private String title;

    private String description;

    /** CUSTOMER/INTERNAL/SUPPLIER/QUALITY/PRODUCTION → md_dict(CHANGE_ISSUE_SOURCE) */
    private String sourceType;

    /** 来源单号（客诉单 / 8D / 质量问题单） */
    private String sourceRef;

    /** 外部提出人（客户名 / 供应商名），非系统用户 */
    private String initiator;

    private String severity;

    /** OPEN/ANALYZING/PLANNED/RESOLVED/CLOSED → md_dict(CHANGE_ISSUE_STATE) */
    private String stateCode;

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
