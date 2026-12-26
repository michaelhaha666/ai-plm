package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Hours booked on a project task. Table {@code project_timesheet}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("project_timesheet")
public class ProjectTimesheet extends BaseAuditEntity {

    private Long projectId;

    private Long taskId;

    /** Who did the work */
    private Long userId;

    private LocalDate workDate;

    private BigDecimal hours;

    private String note;

    /** DRAFT / SUBMITTED / APPROVED / REJECTED */
    private String stateCode;

    private Long reviewedBy;

    private LocalDateTime reviewedAt;

    private String reviewComment;
}
