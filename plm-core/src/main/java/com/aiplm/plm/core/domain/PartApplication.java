package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Request for new parts. Table {@code part_application}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_application")
public class PartApplication extends BaseAuditEntity {

    private String appNo;

    /** BASIC = standard part, ADVANCE = part needed before the design is finished */
    private String appType;

    private String title;

    /** Why the existing parts do not fit */
    private String reason;

    /** Required for ADVANCE */
    private LocalDate needDate;

    /** project.id, optional */
    private Long projectId;

    /** DRAFT / SUBMITTED / APPROVED / REJECTED / CANCELLED */
    private String stateCode;

    private LocalDateTime submittedAt;

    private Long decidedBy;

    private LocalDateTime decidedAt;

    private String decisionComment;
}
