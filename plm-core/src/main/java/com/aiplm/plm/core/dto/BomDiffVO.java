package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 两棵 BOM 的差异结果（验收第 6 条）。
 *
 * <p>按"哪个版本 vs 哪个版本"给，而不是"结构 id 1 vs 结构 id 2"：
 * 用户在界面上选的是 A 版和 B 版，让他自己去找两个结构 id 是没道理的。
 */
public record BomDiffVO(
        /** 左（旧）侧：父件编码 + 大版本 */
        String fromLabel,
        String toLabel,
        Long fromStructureId,
        Long toStructureId,

        List<DiffEntry> added,
        List<DiffEntry> removed,
        List<DiffEntry> changed,

        /**
         * 第四类差异：替代变更（UC-BOM-06 AC-1）。
         *
         * <p>单独成列而不是并进 {@code changed}：这一类的"变更字段"是替代件属性
         * （substitute / substituteType / substituteQuantity …），与前三类语义不同。
         * 混在一张列表里，用户要按"替代件变了"筛一遍就筛不出来 —— 而那恰恰是
         * 采购与成本最关心的一类（行没动、料换了）。
         */
        List<DiffEntry> substitutions,

        Integer addedCount,
        Integer removedCount,
        Integer changedCount,
        Integer substituteCount,

        /** 是否走了预计算的 bom_diff 缓存 */
        Boolean fromCache,

        /**
         * 提示信息。例如两侧视图不同、或一侧无快照只能实时算 ——
         * 这类信息必须回给前端：不然用户会疑惑"为什么同一对版本两次打开数字不一样"。
         */
        List<String> notes
) {
}
