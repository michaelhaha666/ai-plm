package com.aiplm.plm.core.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * BOM 基线。
 *
 * <p><b>★★ 基线 ≠ 快照</b>：快照是发布动作的产物（每发布一次多一行），
 * 基线是一次<b>决定</b>（有编码、有名字、有冻结人，冻结后不再随任何发布变化）。
 *
 * <p>★ {@code snapshotId} 一旦写入不再变 —— 要换就新建一条基线。
 * 允许"改基线指向的快照"等于允许悄悄改写历史，而基线存在的全部意义就是历史不被改写。
 *
 * <p>★ {@code revisionLabel} 是顶层物料的<b>版本标签</b>：
 * 只写 part_id 的话，"这棵树的基线"指的会是一个会升版的东西，那就不叫基线了。
 */
public record BaselineVO(
        String id,
        String baselineCode,
        String name,
        String partId,
        String partNumber,
        String partRevisionId,
        String revisionLabel,
        String structureId,
        String snapshotId,
        /** 冻结时的内容指纹（前 16 位）；草稿为 null */
        String frozenHash,
        /** DRAFT / FROZEN / RELEASED / OBSOLETE */
        String state,
        String description,
        LocalDate baselineDate,
        LocalDateTime frozenAt,
        String frozenByName,
        LocalDateTime releasedAt,
        String changeId,
        String changeNo,
        /** 这份基线定格了多少个节点（快照行数） */
        Integer nodeCount,
        /** 被哪些变更单引用（追溯：改了它会影响谁的判断） */
        List<String> referencedByChanges,
        /**
         * ★ 这条基线与"当前"的关系：定格的快照还在不在、当前发布内容是否已偏离基线。
         * 偏离不是错误（BOM 本来就会继续演进），但必须说出来 ——
         * 不说的话，看基线的人会以为"基线 = 现在这棵树"。
         */
        List<String> notes,
        LocalDateTime createdAt
) {
}
