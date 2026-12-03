package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 临时任务（{@code work_task}，V1_44）—— 不属于任何项目的评审 / 调研 / 支援。
 *
 * <p>人分派、人执行、人填结果；AI 只读（工作台简报里由代码算出"派给我 / 超期 / 即将到期"）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("work_task")
public class WorkTask extends BaseAuditEntity {

    private String taskNo;

    private String title;

    private String description;

    /** md_dict(TASK_CATEGORY) */
    private String category;

    /** md_dict(CHANGE_PRIORITY) */
    private String priority;

    /** OPEN / IN_PROGRESS / DONE / CANCELLED */
    private String stateCode;

    /** 为空 = 待认领 */
    private Long assigneeId;

    /** 截止日，含当天 */
    private LocalDate dueDate;

    /** PART / DOC / CHANGE，可空 */
    private String refType;

    private Long refId;

    private String resultNote;

    private LocalDateTime startedAt;

    private LocalDateTime doneAt;
}
