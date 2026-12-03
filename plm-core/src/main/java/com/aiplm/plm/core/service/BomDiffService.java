package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.BomDiffVO;

/**
 * BOM 差异对比（P2 验收第 6 条）。
 *
 * <p><b>这是读侧能力，不落业务表</b>（docs/12 决策 10，照 odooplm 的 {@code plm_compare_bom}：
 * 30 个文件、0 个模型）。道理是：差异是两棵树的函数，不是独立实体 ——
 * 给它建表就要处理"树的任何一次改动都要让哪些 diff 失效"，
 * 而那是一整类缓存一致性问题，换来的只是省一次比对。
 *
 * <p>{@code bom_diff} 表仍然存在，但它只做一件事：<b>把已发布的两个版本之间的差异
 * 作为"发布产物"存下来</b>，供"B 版相对 A 版改了什么"这种高频问题免算。
 * 它是可选缓存，不是真相来源。
 *
 * <p><b>两种匹配口径都要给</b>（见 {@code DiffEntry.matchKey}）：
 * 按行号认（看图纸的人的直觉）与按子件认（采购/成本口径）。
 * 只给一种，另一拨人会认为系统算错了。
 */
public interface BomDiffService {

    /**
     * 对比两棵结构。
     *
     * @param refreshCache true 时把结果写入 {@code bom_diff} 缓存
     */
    BomDiffVO diffStructures(Long fromStructureId, Long toStructureId);

    /**
     * 按"同一物料的两个大版本"对比（界面上的常见入口：选 A 版和 B 版）。
     *
     * @param viewCode 视图，默认 DESIGN
     */
    BomDiffVO diffRevisions(Long partId, String fromRevision, String toRevision, String viewCode);
}
