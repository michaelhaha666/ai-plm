package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * BOM 基线（{@code bom_baseline}）—— 给"某时点的正式配置"起个名字并宣布冻结。
 *
 * <p><b>★★ 它与 {@code bom_snapshot} 不是一回事，不能互相替代</b>：
 * 快照是<b>发布动作的产物</b>（每发布一次多一行，是展开结果）；
 * 基线是<b>一次决定</b>（有编码、有名字、有冻结人，且冻结后不再随任何发布变化）。
 *
 * <p>混用的后果很具体：变更单上写"按 2026-03 基线执行"，
 * 若基线指向的是"最新那次发布"，这句话三个月后指的已经是另一个东西 ——
 * 而它<b>不会报错</b>，只是悄悄变成了另一份配置。追溯审计要的正是"当时定的那一份"。
 *
 * <p><b>★ {@code snapshotId} 写入后不再变</b>：要换就新建一条基线。
 * 允许"改基线指向的快照"等于允许悄悄改写历史 ——
 * 而基线存在的全部意义就是历史不被改写。
 *
 * <p><b>★ {@code partRevisionId}（顶层物料的具体版本）必须锁</b>：
 * 只记 part_id 的话，"这棵树的基线"指的会是一个会升版的东西，
 * 那就不叫基线了。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("bom_baseline")
public class BomBaseline extends BaseAuditEntity {

    /** 基线编码（人可读，如 BASE-2026-DVT1） */
    private String baselineCode;

    private String name;

    /** 顶层物料（这棵树是谁的） */
    private Long partId;

    /** ★ 顶层物料的具体版本：基线必须锁版本 */
    private Long partRevisionId;

    /** 来源 BOM 结构 */
    private Long structureId;

    /** ★ 定格的那一份快照；写入后不再变 */
    private Long snapshotId;

    /**
     * ★ 冻结时的内容指纹（V1_29）。快照会被重发布覆盖（id 换掉）或被撤销删除，
     * 只记 snapshotId 兑现不了"冻结后不再变"，所以冻结那一刻把内容抄进基线自己。
     */
    private String frozenHash;

    private Integer frozenNodeCount;

    /** ★ 冻结时的整棵展开树副本（与 bom_snapshot.snapshot_json 同构）；基线间对比只读它 */
    private String frozenJson;

    /** DRAFT / FROZEN / RELEASED / OBSOLETE */
    private String state;

    private String description;

    /** 基线日期（业务口径，可早于建单时间） */
    private LocalDate baselineDate;

    private LocalDateTime frozenAt;

    private Long frozenBy;

    private LocalDateTime releasedAt;

    /** 由哪张变更单建立（可空：也能手工基线化） */
    private Long changeId;
}
