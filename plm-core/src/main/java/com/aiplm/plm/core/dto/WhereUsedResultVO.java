package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 「这个零件被哪些父件用到」的完整回答（P2 验收第 3 条）。
 *
 * <p>★ 为什么不是一个裸的 {@code List<UsedByVO>}：
 * 反查走的是 {@code bom_closure}，而闭包<b>只在 BOM 发布时重建</b>
 * （见 docs/12 决策 8：增量维护要求每个改动入口都记得同步，漏一个就是"反查少一批父件"，
 * 而这种错不报错只答错）。于是存在一个必须显式告诉用户的中间态：
 * <b>有 BOM 但还没发布</b>——此时闭包里没有它的行，反查结果会偏少。
 *
 * <p>只回一个空列表，用户会认为"这个件没有被任何父件使用"，
 * 而真相是"有 3 棵草稿 BOM 用了它，只是还没发布"。这两件事必须分开。
 * {@code pendingStructures} 就是在说这件事。
 */
public record WhereUsedResultVO(
        Long partId,
        String partNumber,
        String partName,
        String partCategory,
        List<UsedByVO> usedBy,
        /** 直接父件数（depth=1） */
        Integer directParentCount,
        /** 命中总数（可能被 limit 截断） */
        Integer total,
        /** 是否被 limit 截断 */
        Boolean truncated,
        /** 闭包表里有多少条以该件为后代的记录 —— 0 且下面清单非空 = 闭包没建 */
        Integer closureRows,
        /** 用了该件、但所属结构尚未发布（因此闭包里还没有它们的行）的结构清单 */
        List<String> pendingStructures,
        List<String> notes,
        /**
         * 同 {@link #pendingStructures}，但结构化（父件编码 / 名称 / 大版本 / 视图 / 状态）。
         *
         * <p>★ 为什么两份都要：字符串版给页面直接显示；结构化版给 AI —— 引用校验（CitationGuard）
         * 只认 {@code *PartNumber} 字段里出现过的编码。只有字符串时，"未发布 BOM 里的父件"在模型看来
         * 读得到、在校验看来却"不在计算结果里"，模型答对了反而被当幻觉拦掉（评测 2026-10-20 唯一失分题）。
         */
        List<PendingParent> pendingParents,
        /**
         * 这些父件里，哪些**正被未关闭的变更单改着**（UC-MD-06 / UC-CHG 的衔接）。
         *
         * <p>★ 为什么反查必须带它：反查的典型用途是"这个件能不能改 / 改了影响谁"。
         * 只给父件清单时，用户看到三个父件，改完发起变更单才发现其中一个已被别的 ECO
         * 占着、正在评审 —— 那时影响面要重算、单要重发。这句话**在反查这一刻就已经是事实**，
         * 只是没人说出来。把它带上，用户点开反查的那一刻就知道"还牵着一次没完的变更"。
         *
         * <p>刻意只列**未关闭**的单：一张三个月前就关闭的 ECO 不构成任何约束，
         * 混进来只会让用户以为"这地方碰不得"（与 {@code ChangeLockGuard} 的判定同源、同一套真相）。
         */
        List<EcoHint> ecoHints
) {

    /**
     * 一条正在进行的变更提示。
     *
     * <p>{@code parentPartNumber} 必须带：CitationGuard 只认 {@code *PartNumber} 字段里
     * 出现过的编码 —— 只说"某个父件"会让 AI 答对了却被判成幻觉（评测 2026-10-20 失分题的教训）。
     */
    public record EcoHint(String parentPartNumber, Long changeId, String changeNo,
                          String changeType, String stateCode, Boolean locked) {
    }

    public record PendingParent(String parentPartNumber, String parentPartName, String revision,
                                String viewCode, String stateCode) {
    }
}
