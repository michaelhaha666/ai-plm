package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 变更基表（{@code change_item}）：ECR 与 ECO 共用一张表，靠 {@code changeType} 判别。
 *
 * <p><b>为什么单表 + 判别列，不做成 change_request / change_order 两张子表</b>：
 * ECR 与 ECO 的字段 90% 相同（编号、名称、优先级、发起人、受理人、状态、时间轴），
 * 差异只在"ECO 多一个执行阶段"。拆成两表的代价是：查"我参与的变更"要 UNION，
 * 状态机要写两份，"ECR 批准后生成 ECO"要跨表复制 15 个字段 ——
 * 复制过程中漏一个字段就是"ECO 上看到的优先级和 ECR 上不一致"，而这种错不报错。
 *
 * <p>判别列方案把差异收敛到：ECO 才有 {@code IMPLEMENTING/VERIFYING/CLOSED} 的后半段状态，
 * 而这个约束写在 {@code md_dict(CHANGE_TRANSITION)} 的 {@code from/to} 里 ——
 * 是数据，不是表结构。
 *
 * <p>{@code processInstanceId} 留着给复杂审批挂工作流实例（docs/13 待办：无工作流引擎，
 * 但复杂流程仍可外挂）。本轮为 NULL 表示"走内置的可配置审批链"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_item")
public class ChangeItem extends BaseAuditEntity {

    /** 变更编号，由编码规则生成（IS/ECR/ECO 三个号段） */
    private String changeNo;

    /** ECR = 变更申请 / ECO = 变更单 */
    private String changeType;

    private String name;

    private String description;

    /** LOW/MEDIUM/HIGH/URGENT → md_dict(CHANGE_PRIORITY) */
    private String priority;

    /** 设计变更/工艺变更/物料替代/供应商变更 → md_dict(CHANGE_CATEGORY) */
    private String category;

    /** 见 md_dict(CHANGE_STATE) */
    private String stateCode;

    /** 发起人。问题来源、签字人、执行人是三个不同的"谁"，不能合成一个字段 */
    private Long authorId;

    /** 当前受理人（CCB 评审时指到自己头上） */
    private Long assigneeId;

    private Long ownerOrgId;

    private Long containerId;

    /** 里程碑门槛：这个变更必须在哪个节点前关闭 */
    private String milestoneCode;

    /** 要求完成日期 */
    private LocalDate targetDate;

    private LocalDateTime submittedAt;

    private LocalDateTime approvedAt;

    private Long approvedBy;

    private LocalDateTime closedAt;

    /** 外挂工作流实例 id；NULL = 走内置可配置审批链 */
    private String processInstanceId;

    // ==================== UC-CHG-05 AC-5 紧急快车道（先执行后补签） ====================

    /**
     * 紧急变更：1 = 走快车道（允许在审批完成前执行）。
     *
     * <p><b>★ 这不是一个"加急标记"，是一组三个事实</b>：
     * 谁批准走快车道（{@code emergencyBy}）、是不是真的先执行了（{@code executedBeforeSign}）、
     * 事后补签做了没有（{@code countersignState}）。
     * 只留一个布尔的话，"已执行待补签"与"已执行已补签"长得一模一样 ——
     * 而审计要问的恰恰是前者。
     */
    private Boolean emergency;

    /** 走快车道的理由（必填 —— "紧急"不能是一个无需解释的状态） */
    private String emergencyReason;

    private Long emergencyBy;

    private LocalDateTime emergencyAt;

    /**
     * 是否在审批完成前就执行了。
     *
     * <p><b>★ 这是事实记录，不是开关</b>：它记的是"这件事已经发生了"，
     * 不能事后把它改回 0 —— 改回 0 等于把"先斩后奏"这件事从台账上抹掉。
     */
    private Boolean executedBeforeSign;

    /**
     * 补签状态：NONE / PENDING / DONE / REJECTED。
     *
     * <p><b>★ PENDING 是一次显性欠账</b>：它必须能被单独筛出来
     * （索引 {@code idx_ci_countersign}）。
     * 补签不是装饰 —— 它是"有人事后复核过"的证据，
     * 缺了它，快车道就是一条绕过审批的合法通道。
     */
    private String countersignState;

    private Long countersignedBy;

    private LocalDateTime countersignedAt;

    private String countersignComment;

    /**
     * 由哪份 AI 草稿确认后建成（V1_30，UC-AI-03 AC-3）；null = 人手建。
     * 标记的是来源，不是责任 —— 确认人才是责任人。
     */
    private Long aiDraftId;
}
