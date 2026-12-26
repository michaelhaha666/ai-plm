package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/** Card handed out to the shop floor. Table {@code process_card_issue}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_card_issue")
public class ProcessCardIssue extends BaseAuditEntity {

    /** process_card.id */
    private Long cardId;

    /** Workshop, line or station that receives the card */
    private String station;

    /** sys_user.id that has to confirm the card */
    private Long receiverId;

    /** ISSUED / ACKED / RECALLED */
    private String stateCode;

    private LocalDateTime ackedAt;

    private LocalDateTime recalledAt;
}
