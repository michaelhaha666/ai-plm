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
 * 变更影响项（{@code change_affected_item}）—— 整个变更闭环的心脏。
 *
 * <p><b>它是"变更单"与"被改的对象"之间唯一的桥</b>。没有它，ECO 只是一张审批单；
 * 有了它，"谁被这个变更影响了、改成什么样了、改完了没有"才有地方落。
 * 执行阶段（UC-CHG-04）就是遍历这张表逐项执行，验证阶段（UC-CHG-05）遍历它判断能否关闭。
 *
 * <p><b>{@code impactType} 就是处置策略</b>（UC-CHG-07 的 strategy_code）：
 * 值域由 {@code md_dict(CHANGE_IMPACT_STRATEGY)} 驱动（REVISE 升版 / REDLINE 红线 /
 * OBSOLETE 失效 / RENUMBER 变号 / NO_CHANGE 确认不影响）。
 * 所以"新增一种处置策略"= 字典加一行 + 执行器注册，<b>不改表结构</b>（AC-6）。
 *
 * <p><b>{@code source} 区分 AUTO / MANUAL</b>：系统反查出来的与人工补的是两回事 ——
 * 反查漏了要能看出"这是机器给的、人没确认过"，人工加的则是"人认为它受影响"。
 * 混在一起的结果是：反查算法改进后，你无法判断哪些行是旧算法留下的。
 *
 * <p><b>{@code targetRevision} 是快照不是外键</b>：记录"评估时它是 A 版"。
 * 执行时要拿它跟现值比对 —— 若期间有人偷偷升到了 B，"从 A 升到 B"这条记录
 * 就成了空话，必须报冲突而不是照着执行。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_affected_item")
public class ChangeAffectedItem extends BaseIdEntity {

    /** 所属 ECR 或 ECO（change_item.id） */
    private Long changeId;

    /** PART_REVISION / DOC_REVISION / BOM_LINE / BOM_STRUCTURE */
    private String targetType;

    private Long targetId;

    /** 受影响时的版本快照（如 A），执行时用于比对现值 */
    private String targetRevision;

    /** 处置策略 → md_dict(CHANGE_IMPACT_STRATEGY) */
    private String impactType;

    /** AUTO = 系统反查 / MANUAL = 人工添加 */
    private String source;

    /** 为什么会受影响（反查路径），审计要拿它回答"凭什么说它受影响" */
    private String impactReason;

    /** 执行升版后产生的新版本 id */
    private Long newRevisionId;

    /** 变号（RENUMBER）后指向的新对象 id */
    private Long newTargetId;

    /** 执行前的大版本标签（A/B/C）—— 当时的快照，不是 join 出来的现值 */
    private String oldLabel;

    /** 执行后的大版本标签 */
    private String newLabel;

    /** PENDING / DONE / SKIPPED / FAILED */
    private String execState;

    /**
     * 业务锁（UC-CHG-03）。
     *
     * <p>★ 它是<b>业务状态，不是权限</b>：AC-1 要求"锁定后任何人（含 ADMIN）都无法检出"。
     * 用 ACL 实现的话管理员天然能绕过，那就等于没锁。
     *
     * <p>锁存在本行而不是另建锁表：AC-4 要显示"正在 ECO-xxx 变更中及负责人"，
     * 读的正是这一行。另建锁表就会出现两张表说同一件事，而它们迟早会不一致。
     */
    private Boolean locked;

    private LocalDateTime lockedAt;

    private Long lockedBy;

    private String execNote;

    private LocalDateTime execAt;

    private Long execBy;

    private Integer sortOrder;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
