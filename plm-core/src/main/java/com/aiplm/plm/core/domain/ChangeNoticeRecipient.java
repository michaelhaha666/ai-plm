package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 变更通知的收件人与回执（{@code change_notice_recipient}）。
 *
 * <p><b>★ 回执状态为什么要五个而不是"已读/未读"两个</b>：
 * PENDING（还没发）→ SENT（发出去了）→ READ（看过了）→ ACKED（签收了），
 * 外加 FAILED（发送失败）。
 * 只用"已读/未读"的话，"系统根本没发出去"与"发出去了但他没看"
 * 在台账上长得一模一样 —— 而前者是我们的故障，后者是他的问题，
 * 两者要找的人完全不同。
 *
 * <p><b>★ {@code groupId} 记的是"为什么通知了他"</b>：
 * 收件人往往不是一个个挑的，而是从通知组展开来的。
 * 三个月后有人问"我为什么要收到这张单"，没有 groupId 只能回答"名单上有你"。
 *
 * <p>表在 V1_2 就建好了；本轮是第一次有代码读写它。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_notice_recipient")
public class ChangeNoticeRecipient extends BaseIdEntity {

    private Long noticeId;

    /** 由通知组展开而来时记录来源，便于解释"为什么通知了他" */
    private Long groupId;

    /** USER / ROLE / ORG / EXTERNAL */
    private String recipientType;

    private Long recipientId;

    /** 外部收件人（recipient_type=EXTERNAL 时用） */
    private String recipientName;

    private String channelCode;

    /** PENDING / SENT / READ / ACKED / FAILED */
    private String ackState;

    private LocalDateTime sentAt;

    private LocalDateTime readAt;

    private LocalDateTime ackAt;

    private String failReason;

    /** 本次通知附带的受控文件清单 */
    private String attachmentJson;

    private LocalDateTime createdAt;
}
