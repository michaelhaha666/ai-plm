package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/** Deliverable of a project and its review. Table {@code project_deliverable}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("project_deliverable")
public class ProjectDeliverable extends BaseAuditEntity {

    private Long projectId;

    /** Task that has to deliver it */
    private Long taskId;

    private String name;

    /** The task or project cannot be closed without it */
    private Boolean required;

    /** DOC or PART */
    private String targetType;

    private Long targetId;

    /** PENDING / SUBMITTED / APPROVED / REJECTED */
    private String stateCode;

    private Long submittedBy;

    private LocalDateTime submittedAt;

    private Long reviewedBy;

    private LocalDateTime reviewedAt;

    private String reviewComment;
}
