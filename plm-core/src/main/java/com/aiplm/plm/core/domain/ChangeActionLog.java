package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 变更操作日志（{@code change_action_log}）—— 变更域自己的审计链。
 *
 * <p><b>为什么不只用全局的 sys_audit_log</b>：全局审计回答"谁动了系统"，
 * 而变更要回答"这个变更单走到哪一步了、每一步是谁点的、前后状态是什么"。
 * 后者是一条<b>业务链</b>，它必须能被"按 change_id 排序读出来"，
 * 混在全局审计里就要靠 target_type/target_id 反查，且丢失了 from_state → to_state 的语义。
 *
 * <p>UC-CHG-04 AC-5 要的"谁在何时把谁从 A.3 升到 B.1"正是这条链上的一行。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_action_log")
public class ChangeActionLog extends BaseIdEntity {

    private Long changeId;

    private Long affectedItemId;

    /** SUBMIT / APPROVE / REJECT / REVISE / OBSOLETE / RELEASE / CLOSE */
    private String action;

    private String fromState;

    private String toState;

    private String targetType;

    private Long targetId;

    /** 明细：驳回理由、影响项清单、前后值等 */
    private String detailJson;

    private Long operatorId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime operatedAt;
}
