package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.AddBomLineCmd;
import com.aiplm.plm.core.dto.BomLineVO;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.ReorderLinesCmd;
import com.aiplm.plm.core.dto.UpdateBomLineCmd;

import java.util.List;

/**
 * BOM 树编辑与读取。
 *
 * <p><b>层级是怎么表达的（容易看错的一处）</b>：{@code bom_line} 里<b>没有</b> parent_line_id ——
 * 一个结构头下的行全是"同一个父件的直接子件"，是<b>平表</b>。
 * 多级 BOM 靠的是"子件自己也有一个结构头"（{@code bom_structure} 按 (父件大版本, 视图) 唯一定位），
 * 展开时按层跳过去。所以：
 * <ul>
 *   <li>排序（拖拉）是<b>同一结构内兄弟之间</b>的事，不跨层</li>
 *   <li>"把某行挂到另一个父件下"不是移动，是"在 A 里删掉、在 B 里加上"</li>
 *   <li>行号的唯一性是<b>结构内</b>的（{@code uk_bom_line_no (structure_id, line_number, deleted_at)}）</li>
 * </ul>
 * 若按"parent_line_id"的心智模型来写，会写出永远查不到子级的代码。
 */
public interface BomTreeService {

    /**
     * 读取整棵树（编辑态，实时递归，不走快照）。
     *
     * @param maxDepth 展开层数上限
     * @param effectivity 生效性上下文；为 null 或不含任何维度时不做过滤
     */
    BomTreeNodeVO tree(Long structureId, int maxDepth, EffectivityQuery effectivity);

    /**
     * 同 {@link #tree(Long, int, EffectivityQuery)}，并在根节点写生效性摘要（口径 + 隐藏了几行，UC-EFF-02 AC-4）。
     *
     * @param effectivityMode CONTEXT / DEFAULT_TODAY / ALL；null = 不写摘要
     */
    BomTreeNodeVO tree(Long structureId, int maxDepth, EffectivityQuery effectivity,
                       String effectivityMode, String effectivityNote);

    /** 某结构头下的直接行（平铺），用于表格模式 */
    List<BomLineVO> lines(Long structureId);

    BomLineVO getLine(Long lineId);

    /**
     * 加一行。
     *
     * <p>三件必须做的事，缺一个都会留下难查的坏数据：
     * <ol>
     *   <li><b>环检测</b>（{@link BomClosureService#assertNoCycle}）—— 落库后再发现，
     *       整棵树就打不开了</li>
     *   <li><b>行号维护</b> —— 结构内唯一；夹在中间插行且没有间隔时，要重排本结构的行号</li>
     *   <li><b>解析缓存</b>（{@code resolved_revision_id}）—— 非精确引用时立刻算出来，
     *       否则每次展开都要现算"最新大版本"</li>
     * </ol>
     */
    BomLineVO addLine(AddBomLineCmd cmd);

    /**
     * 批量加行，供导入通道使用（返回与入参**同序**的新行 id）。
     *
     * <p>存在的理由只有一个：{@link #addLine} 每加一行都会全量刷新计数器并做一次环检测，
     * 单行编辑下这是对的，批量导入下就是 O(n²) —— 实测 3000 行要 284 秒，
     * 长事务还会把导入任务行锁几分钟，重试直接 Lock wait timeout。
     *
     * <p>批量路径把聚合动作提到末尾各做一次；校验一个都不少
     * （子件存在、子件归属该大版本、已发布不可改），
     * 环由调用方在提交前对整棵树做一次检测（导入器已有这最后一道闸）。
     */
    java.util.List<Long> addLinesBulk(Long structureId, java.util.List<AddBomLineCmd> cmds);

    BomLineVO updateLine(Long lineId, UpdateBomLineCmd cmd);

    /** 删行（软删）。它下面的整棵子树不会跟着删 —— 子级属于另一个结构头，与这一行无关 */
    void deleteLine(Long lineId);

    /** 拖拉排序：按给出的顺序重排这些行，并维护行号为 10/20/30… */
    void reorder(Long structureId, ReorderLinesCmd cmd);

    /**
     * 重算结构头的 node_count / max_depth 冗余列。
     *
     * <p>这两个列是给列表页与"发布是否值得"做快速判断用的，允许滞后；
     * 发布时一定会重算。
     */
    int refreshCounters(Long structureId);
}
