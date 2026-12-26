package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/** Process card with its frozen content. Table {@code process_card}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_card")
public class ProcessCard extends BaseAuditEntity {

    private String cardNo;

    /** process_card_template.id */
    private Long templateId;

    private String cardType;

    /** process_route.id */
    private Long routeId;

    /** Set on operation cards */
    private Long operationId;

    private String title;

    /** Counts the cards made for the same route, operation and template */
    private Integer revisionNo;

    /** DRAFT / REVIEWING / RELEASED / OBSOLETE */
    private String stateCode;

    /** Copy of the route when the card was made; a card never changes with the route */
    private String contentJson;

    /** Digest of the copied content, shows whether the route has moved on */
    private String routeHash;

    private Long submittedBy;

    private LocalDateTime submittedAt;

    private Long approvedBy;

    private LocalDateTime approvedAt;

    private String reviewComment;
}
