package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * BOM 展开的共用走树逻辑。
 *
 * <p><b>为什么要单独一个组件，而不是让每个服务各写一遍</b>：
 * 树编辑、闭包重建、快照生成、BOM 导出、环检测这五处都要"从某棵 BOM 出发递归下钻"。
 * 各写一遍的后果不是重复代码，而是<b>语义漂移</b> ——
 * 某处按"跟随最新大版本"解析、另一处按"锁定的大版本"解析，
 * 于是同一份 BOM 在树界面和导出文件里层级不一样。这类 bug 用户很难描述清楚。
 *
 * <p><b>关键设计：按层批量查，不是逐节点查</b>。
 * 3000 节点的树如果每个节点查一次 BOM 行，就是 3000 次往返。
 * 这里按层做 BFS：每一层用一条 {@code IN (structureIds)} 取回全部行、
 * 一条 {@code IN (revisionIds)} 取回下一层的结构头。
 * 于是往返次数 = 树深（典型 5~8 次），与节点数无关。
 */
@Component
@RequiredArgsConstructor
public class BomWalkSupport {

    /** 展开深度上限。超过就一定是有环或数据异常，宁可报错也不要跑满 CPU */
    public static final int MAX_SAFE_DEPTH = 40;

    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final PartRevisionMapper revisionMapper;
    private final PlmLookupService lookup;

    /**
     * 展开结果。
     *
     * @param nodes      扁平节点列表，已按 (depth, path) 排序，父在子之前
     * @param cycles     环描述（人话），正常时为 空
     * @param nodeCount  节点总数（不含根）
     * @param maxDepth   实际最大层级
     */
    public record WalkResult(List<WalkNode> nodes, List<String> cycles, int nodeCount, int maxDepth) {
        public boolean hasCycle() {
            return !cycles.isEmpty();
        }
    }

    /**
     * 展开后的一行。
     *
     * <p>{@code ancestors} 是从根到本节点父级的物料 id 链 —— 闭包重建与环检测都要它。
     * 不用"再查一次祖先"来实现：那样每个节点一次查询，3000 节点就是 3000 次。
     */
    public record WalkNode(
            Long lineId,
            Long structureId,
            String lineNumber,
            Long parentPartId,
            Long parentRevisionId,
            Long childPartId,
            Long childRevisionId,
            Long resolvedRevisionId,
            BigDecimal quantity,
            String unit,
            String findNumber,
            String referenceDesignatorType,
            Boolean optional,
            Boolean phantom,
            Integer sortOrder,
            String remark,
            int depth,
            String path,
            List<Long> ancestors,
            boolean cycle,
            String cycleWith
    ) {
    }

    /**
     * 展开一棵 BOM。
     *
     * @param structureId 起始结构头
     * @param maxDepth    展开深度上限（调用方可传更小的值，比如树界面只展开 3 层）
     */
    public WalkResult walk(Long structureId, int maxDepth) {
        long tenantId = TenantContext.get();
        BomStructure root = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getId, structureId)
                .eq(BomStructure::getTenantId, tenantId)
                .eq(BomStructure::getDeletedAt, 0L));
        if (root == null) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_NOT_FOUND, "BOM 结构不存在：" + structureId);
        }
        PartRevision rootRev = revisionMapper.selectById(root.getParentPartRevisionId());
        if (rootRev == null) {
            throw BizException.of(ErrorCode.NOT_FOUND,
                    "BOM 结构 " + structureId + " 挂的父件大版本不存在：" + root.getParentPartRevisionId());
        }
        Long rootPartId = rootRev.getPartId();
        String viewCode = root.getViewCode();
        int effectiveMax = Math.min(maxDepth <= 0 ? MAX_SAFE_DEPTH : maxDepth, MAX_SAFE_DEPTH);

        List<WalkNode> nodes = new ArrayList<>();
        List<String> cycles = new ArrayList<>();

        // 当前层：每项是"待展开的结构" —— 结构头 + 它在我们视野里的父节点信息
        List<Frontier> frontier = List.of(new Frontier(root.getId(), rootPartId, root.getParentPartRevisionId(),
                List.of(rootPartId), "", 0));

        int depth = 0;
        while (!frontier.isEmpty() && depth < effectiveMax) {
            depth++;

            // ---- 一次取回本层所有结构的行 ----
            List<Long> structureIds = frontier.stream().map(Frontier::structureId).distinct().toList();
            List<BomLine> lines = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                    .eq(BomLine::getTenantId, tenantId)
                    .eq(BomLine::getDeletedAt, 0L)
                    .in(BomLine::getStructureId, structureIds)
                    .orderByAsc(BomLine::getStructureId)
                    .orderByAsc(BomLine::getSortOrder)
                    .orderByAsc(BomLine::getLineNumber));
            if (lines.isEmpty()) {
                break;
            }
            Map<Long, List<BomLine>> byStructure = new LinkedHashMap<>();
            for (BomLine l : lines) {
                byStructure.computeIfAbsent(l.getStructureId(), k -> new ArrayList<>()).add(l);
            }

            // ---- 算本层每个子件的"解析后大版本"，为下一层查结构头做准备 ----
            Set<Long> needLatest = new LinkedHashSet<>();
            for (BomLine l : lines) {
                if (l.getChildRevisionId() == null) {
                    needLatest.add(l.getChildPartId());
                }
            }
            Map<Long, Long> latestRevisionByPart = resolveLatestRevisionIds(needLatest);

            List<WalkNode> levelNodes = new ArrayList<>();
            List<Frontier> next = new ArrayList<>();

            for (Frontier f : frontier) {
                List<BomLine> own = byStructure.getOrDefault(f.structureId(), List.of());
                for (BomLine l : own) {
                    Long resolved = l.getChildRevisionId() != null
                            ? l.getChildRevisionId()
                            : latestRevisionByPart.get(l.getChildPartId());
                    String path = f.path().isEmpty()
                            ? l.getLineNumber()
                            : f.path() + "/" + l.getLineNumber();

                    // 环检测：子件已在"根→我"的路径上 → 这一枝成环。
                    // 注意**不能抛异常**：抛异常会让整棵 BOM 打不开，
                    // 而用户真正需要的是"看见哪一行挂错了"。这里标记后跳过下钻。
                    boolean isCycle = f.ancestors().contains(l.getChildPartId());
                    String cycleWith = isCycle ? describePath(f, l) : null;
                    if (isCycle) {
                        cycles.add("环：" + cycleWith + "（行号 " + path + " 的子件 " + numberOf(l.getChildPartId())
                                + " 是该行自己的祖先，请先解除那条引用）");
                    }

                    List<Long> ancestors = new ArrayList<>(f.ancestors());
                    List<Long> childAncestors = new ArrayList<>(ancestors);
                    childAncestors.add(l.getChildPartId());

                    levelNodes.add(new WalkNode(
                            l.getId(), l.getStructureId(), l.getLineNumber(),
                            f.partId(), f.revisionId(),
                            l.getChildPartId(), l.getChildRevisionId(), resolved,
                            l.getQuantity(), l.getUnit(), l.getFindNumber(),
                            l.getReferenceDesignatorType(), l.getOptional(), l.getPhantom(),
                            l.getSortOrder(), l.getRemark(),
                            depth, path, ancestors, isCycle, cycleWith));

                    if (!isCycle && resolved != null) {
                        next.add(new Frontier(null, l.getChildPartId(), resolved, childAncestors, path, depth));
                    }
                }
            }

            // 下一层的结构头：一次查回来。同一 (revision, view) 只建一棵，用 Map 去重
            if (!next.isEmpty()) {
                List<Long> revisionIds = next.stream().map(Frontier::revisionId).distinct().toList();
                Map<Long, Long> structureByRevision = findStructureIds(revisionIds, viewCode, tenantId);
                List<Frontier> resolved = new ArrayList<>();
                for (Frontier f : next) {
                    Long sid = structureByRevision.get(f.revisionId());
                    if (sid != null) {
                        resolved.add(new Frontier(sid, f.partId(), f.revisionId(), f.ancestors(), f.path(), f.depth()));
                    }
                    // 子件自己没有 BOM → 它是叶子，正常情况，不报错也不记 warning
                }
                next = resolved;
            }

            nodes.addAll(levelNodes);
            frontier = next;
        }

        if (!frontier.isEmpty() && depth >= effectiveMax) {
            cycles.add("展开达到深度上限 " + effectiveMax + " 层后停止 —— 若这不是预期，"
                    + "多半是存在环，请检查闭包与环检测结果");
        }

        int maxDepthReached = nodes.stream().mapToInt(WalkNode::depth).max().orElse(0);
        return new WalkResult(nodes, cycles, nodes.size(), maxDepthReached);
    }

    /**
     * 解析"跟随最新"引用。
     *
     * <p>用一条 {@code IN} + 内存映射，而不是 N 次单查。也刻意<b>不</b>使用
     * {@code resolveLatestRevisionId} 逐个调用 —— 那个方法每次都是一次查询，
     * 300 行 BOM 就是 300 次。
     */
    private Map<Long, Long> resolveLatestRevisionIds(Set<Long> partIds) {
        Map<Long, Long> out = new LinkedHashMap<>();
        if (partIds.isEmpty()) {
            return out;
        }
        // 一个物料可能同时有 DESIGN 与别的视图的大版本，这里只要原生视图的当前版本
        List<PartRevision> revs = revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, TenantContext.get())
                .eq(PartRevision::getViewCode, PlmLookupService.NATIVE_VIEW)
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .eq(PartRevision::getDeletedAt, 0L)
                .in(PartRevision::getPartId, partIds));
        for (PartRevision r : revs) {
            out.putIfAbsent(r.getPartId(), r.getId());
        }
        return out;
    }

    /** (父件大版本, 视图) → 结构头 id。BOM 展开的"下一层"就是靠这个跳的 */
    Map<Long, Long> findStructureIds(List<Long> revisionIds, String viewCode, long tenantId) {
        Map<Long, Long> out = new LinkedHashMap<>();
        if (revisionIds.isEmpty()) {
            return out;
        }
        List<BomStructure> structures = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, tenantId)
                .eq(BomStructure::getDeletedAt, 0L)
                .eq(BomStructure::getViewCode, viewCode)
                .in(BomStructure::getParentPartRevisionId, revisionIds));
        for (BomStructure s : structures) {
            // 同一大版本同视图只会有一棵（uk_bom_struct 保证），putIfAbsent 只是防御
            out.putIfAbsent(s.getParentPartRevisionId(), s.getId());
        }
        return out;
    }

    /**
     * 环的<b>物料编码链</b>：{@code P001→P002→P003→P002}。
     *
     * <p>此前这里给的是"行号串 + 物料 id"，用户拿到 "行号 10/20 上已出现过物料 123"
     * 也不知道该去改哪一行 —— 他要去把 id 换成编码、再自己拼出这条链。
     * 环一旦出现在深一点的层级，靠 id 是认不出来的，所以这里直接给编码链。
     */
    private String describePath(Frontier f, BomLine l) {
        StringBuilder sb = new StringBuilder();
        for (Long a : f.ancestors()) {
            sb.append(numberOf(a)).append("→");
        }
        return sb.append(numberOf(l.getChildPartId())).toString();
    }

    /**
     * 物料 id → 编码。查不到（已删除 / 脏数据）时退回 id：
     * 环提示本身不能因为一个查不到的物料而抛异常，那样用户连提示都看不到。
     */
    public String numberOf(Long partId) {
        if (partId == null) {
            return "-";
        }
        try {
            return lookup.requirePart(partId).getPartNumber();
        } catch (RuntimeException e) {
            return String.valueOf(partId);
        }
    }

    private record Frontier(Long structureId, Long partId, Long revisionId,
                           List<Long> ancestors, String path, int depth) {
    }
}
