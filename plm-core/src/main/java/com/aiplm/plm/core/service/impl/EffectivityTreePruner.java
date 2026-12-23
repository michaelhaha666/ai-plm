package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.domain.BomSubstitute;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.EffectivityVO;
import com.aiplm.plm.core.dto.TreeSubstituteVO;
import com.aiplm.plm.core.mapper.BomSubstituteMapper;
import com.aiplm.plm.core.service.EffectivityService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 按生效性裁剪一棵<b>已展开</b>的 BOM 树（UC-EFF-02 AC-1 / AC-2 的"三重过滤"）。
 *
 * <ol>
 *   <li><b>结构行</b>：行本身的生效性判 NO ⇒ 该行连同子树不出现；</li>
 *   <li><b>子件版本</b>：该行解析到的子件大版本（精确引用 = 引用的那一版，跟随最新 = 解析出的那一版）
 *       挂的生效性判 NO ⇒ 该行连同子树不出现（这一版在这一天不能用）；</li>
 *   <li><b>替代料</b>：行级替代件逐个判，NO 的不出现在 {@code substitutes} 里，{@code substituteCount} 也随之变。</li>
 * </ol>
 *
 * <p>★ <b>为什么在"展开之后"裁剪，而不是在展开时过滤</b>：快照是发布那一刻的<b>全量</b>展开结果，
 * 生效性挂载却随时可改（挂生效性不改 BOM 内容指纹）。先拿快照（或实时展开）得到全量树，
 * 再按<b>实时</b>读出的生效性裁剪 —— 两条路径答案一致，而且带日期的查询也能走快照快路径。
 * 以前带了 asOf 就强制退回实时递归展开（3000 节点 622ms vs 快照 158ms），
 * 一旦"不传日期默认按今天"（AC-4），所有读取都会掉到慢路径。
 *
 * <p>★ 只有 NO 才裁（UNKNOWN 保留），三态语义见 {@link com.aiplm.plm.core.effectivity.EffectivityRules}。
 *
 * <p>已知边界：子件版本判 NO 时是<b>隐藏该行</b>，不会替"跟随最新"的引用改选另一个生效的旧版本 ——
 * 改选意味着下面的子树也要换成那一版的 BOM，需要在展开阶段做版本选择，见 docs/README 未收口表。
 */
@Component
@RequiredArgsConstructor
public class EffectivityTreePruner {

    static final String T_LINE = "BOM_LINE";
    static final String T_REVISION = "PART_REVISION";
    static final String T_SUBSTITUTE = "BOM_SUBSTITUTE";

    private final EffectivityService effectivityService;
    private final BomSubstituteMapper substituteMapper;
    private final PlmLookupService lookup;

    /**
     * 补全节点上的生效性与替代件，并在给了上下文时裁剪。根节点写入 {@link BomTreeNodeVO.EffectivitySummary}。
     *
     * @param q    生效性上下文；null / 全空 = 不裁剪（只补展示信息）
     * @param mode 写进摘要的口径（CONTEXT / DEFAULT_TODAY / ALL）；null = 不写摘要（内部调用，如导出）
     * @param note 人话口径
     */
    public void apply(BomTreeNodeVO root, EffectivityQuery q, String mode, String note) {
        if (root == null) {
            return;
        }
        List<BomTreeNodeVO> all = new ArrayList<>();
        Deque<BomTreeNodeVO> stack = new ArrayDeque<>(root.getChildren());
        while (!stack.isEmpty()) {
            BomTreeNodeVO n = stack.pop();
            all.add(n);
            stack.addAll(n.getChildren());
        }
        List<Long> lineIds = all.stream().map(BomTreeNodeVO::getLineId).filter(Objects::nonNull).distinct().toList();
        List<Long> revIds = all.stream().map(EffectivityTreePruner::revisionOf).filter(Objects::nonNull).distinct().toList();

        // 1) 展示信息：行生效性（快照路径原来不带）+ 行级替代件
        Map<Long, List<EffectivityVO>> effByLine = effectivityService.mapByTargets(T_LINE, lineIds);
        Map<Long, List<BomSubstitute>> subsByLine = new LinkedHashMap<>();
        if (!lineIds.isEmpty()) {
            for (BomSubstitute s : substituteMapper.selectList(Wrappers.<BomSubstitute>lambdaQuery()
                    .eq(BomSubstitute::getTenantId, TenantContext.get())
                    .eq(BomSubstitute::getDeletedAt, 0L)
                    .in(BomSubstitute::getBomLineId, lineIds)
                    .orderByAsc(BomSubstitute::getPriority)
                    .orderByAsc(BomSubstitute::getId))) {
                subsByLine.computeIfAbsent(s.getBomLineId(), k -> new ArrayList<>()).add(s);
            }
        }
        List<Long> subIds = subsByLine.values().stream().flatMap(List::stream).map(BomSubstitute::getId).toList();
        Map<Long, List<EffectivityVO>> effBySub = effectivityService.mapByTargets(T_SUBSTITUTE, subIds);
        Map<Long, Part> subParts = lookup.partsByIds(subsByLine.values().stream().flatMap(List::stream)
                .map(BomSubstitute::getSubstitutePartId).distinct().toList());

        boolean filter = q != null && !q.isEmpty();
        Set<Long> okLines = filter ? effectivityService.filterVisible(T_LINE, lineIds, q) : null;
        Set<Long> okRevs = filter ? effectivityService.filterVisible(T_REVISION, revIds, q) : null;
        Set<Long> okSubs = filter ? effectivityService.filterVisible(T_SUBSTITUTE, subIds, q) : null;

        int[] hidden = new int[3];
        for (BomTreeNodeVO n : all) {
            n.setEffectivity(effByLine.getOrDefault(n.getLineId(), List.of()));
            List<TreeSubstituteVO> subs = new ArrayList<>();
            for (BomSubstitute s : subsByLine.getOrDefault(n.getLineId(), List.of())) {
                if (Boolean.FALSE.equals(s.getEnabled())) {
                    continue;
                }
                if (filter && !okSubs.contains(s.getId())) {
                    hidden[2]++;
                    continue;
                }
                Part p = subParts.get(s.getSubstitutePartId());
                subs.add(new TreeSubstituteVO(s.getId(), s.getSubstitutePartId(),
                        p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                        s.getSubstituteType(), s.getQuantity(), s.getUnit(), s.getPriority(),
                        effBySub.getOrDefault(s.getId(), List.of())));
            }
            n.setSubstitutes(subs);
            n.setSubstituteCount(subs.size());
        }

        // 2) 裁剪：自顶向下，父被裁则整枝不出现（只计被裁的那一行）
        if (filter) {
            prune(root, okLines, okRevs, hidden);
        }

        if (mode != null) {
            BomTreeNodeVO.EffectivitySummary sum = new BomTreeNodeVO.EffectivitySummary();
            sum.setMode(mode);
            sum.setNote(note);
            sum.setHiddenByLine(hidden[0]);
            sum.setHiddenByRevision(hidden[1]);
            sum.setHiddenSubstitutes(hidden[2]);
            root.setEffectivitySummary(sum);
        }
    }

    /**
     * Removes nodes whose line or revision is not effective, together with their subtrees, and
     * counts them.
     */
    private static void prune(BomTreeNodeVO node, Set<Long> okLines, Set<Long> okRevs, int[] hidden) {
        Iterator<BomTreeNodeVO> it = node.getChildren().iterator();
        while (it.hasNext()) {
            BomTreeNodeVO c = it.next();
            if (c.getLineId() != null && !okLines.contains(c.getLineId())) {
                hidden[0]++;
                it.remove();
                continue;
            }
            Long rev = revisionOf(c);
            if (rev != null && !okRevs.contains(rev)) {
                hidden[1]++;
                it.remove();
                continue;
            }
            prune(c, okLines, okRevs, hidden);
        }
    }

    private static Long revisionOf(BomTreeNodeVO n) {
        return n.getResolvedRevisionId() != null ? n.getResolvedRevisionId() : n.getChildRevisionId();
    }
}
