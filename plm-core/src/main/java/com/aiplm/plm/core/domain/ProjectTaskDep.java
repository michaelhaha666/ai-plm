package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Finish-to-start dependency between tasks. Table {@code project_task_dep}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("project_task_dep")
public class ProjectTaskDep extends BaseTimeEntity {

    private Long projectId;

    /** Has to be finished first */
    private Long predecessorId;

    private Long successorId;

    /** Days between the end of the first and the start of the second */
    private Integer lagDays;
}
