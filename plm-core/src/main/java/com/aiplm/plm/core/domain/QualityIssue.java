package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Quality issue of a part. Table {@code quality_issue}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("quality_issue")
public class QualityIssue extends BaseAuditEntity {

    private String issueNo;

    private String title;

    /** CUSTOMER / SUPPLIER / INCOMING / PROCESS / INTERNAL */
    private String sourceType;

    /** LOW / MEDIUM / HIGH / CRITICAL */
    private String severity;

    /** OPEN / ANALYZING / ACTION / VERIFYING / CLOSED / CANCELLED */
    private String stateCode;

    private String description;

    private Long partId;

    /** Revision that was current when the issue was found */
    private Long partRevisionId;

    /** Lot or serial numbers concerned */
    private String batchNo;

    private BigDecimal defectQty;

    private LocalDate foundDate;

    private Long assigneeId;

    private LocalDate dueDate;

    /** Root cause */
    private String cause;

    /** Corrective action */
    private String action;

    /** How the action was checked */
    private String verification;

    private Long projectId;

    /** change_issue.id when a design change was requested */
    private Long changeIssueId;

    /** Number in the external quality system */
    private String externalRef;

    private String externalUrl;

    private LocalDateTime closedAt;
}
