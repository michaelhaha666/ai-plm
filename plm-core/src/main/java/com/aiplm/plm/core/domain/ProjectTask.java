package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Work breakdown of a project. Table {@code project_task}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("project_task")
public class ProjectTask extends BaseAuditEntity {

    private Long projectId;

    /** NULL = top level of the breakdown */
    private Long parentId;

    private String name;

    /** PHASE / TASK / MILESTONE */
    private String taskType;

    /** TODO / DOING / DONE / CANCELLED; phases follow their children */
    private String stateCode;

    private Long assigneeId;

    private LocalDate planStart;

    /** Last working day, inclusive */
    private LocalDate planEnd;

    private LocalDate actualStart;

    private LocalDate actualEnd;

    private BigDecimal planHours;

    /** Percent, 0 to 100 */
    private Integer progress;

    private Integer sortOrder;

    private String description;
}
