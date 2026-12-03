package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/** 临时任务流转记录（{@code work_task_log}）：任务详情的时间线。只追加，不改不删 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("work_task_log")
public class WorkTaskLog extends BaseIdEntity {

    private Long taskId;

    /** CREATE / START / TRANSFER / DONE / CANCEL / REOPEN */
    private String action;

    private String fromState;

    private String toState;

    private Long fromAssignee;

    private Long toAssignee;

    private String comment;

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    private Long updatedBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
