package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomClosure;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.ChangeLockVO;
import com.aiplm.plm.core.dto.UsedByVO;
import com.aiplm.plm.core.dto.WhereUsedResultVO;
import com.aiplm.plm.core.mapper.BomClosureMapper;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.ChangeLockGuard;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maintains the closure table used for where-used queries, and checks for cycles. The table is
 * rebuilt on publish, so cycle checks walk the live tree instead.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomClosureServiceImpl implements BomClosureService {

    /** 一次批量插入的行数。太大会撞 max_allowed_packet，太小则往返太多 */
    private static final int BATCH = 1000;

    private final BomClosureMapper closureMapper;
    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final BomWalkSupport walkSupport;
    private final PlmLookupService lookup;
    /** 变更业务锁（UC-CHG-03）。反查的 ECO 提示与检出用的判定必须是同一套 */
    private final ChangeLockGuard changeLockGuard;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int rebuild(Long structureId) {
        long tenantId = TenantContext.get();
        BomStructure structure = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getId, structureId)
                .eq(BomStructure::getTenantId, tenantId)
                .eq(BomStructure::getDeletedAt, 0L));
        if (structure == null) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_NOT_FOUND, "BOM 结构不存在：" + structureId);
        }

        BomWalkSupport.WalkResult result = walkSupport.walk(structureId, BomWalkSupport.MAX_SAFE_DEPTH);

        // 全删全建。用 DELETE + 批量 INSERT 而不是"比对后只改差异"：
        // 差异比对本身要先把旧闭包读出来，行数（上万）比要改的行数大得多，
        // 省下的写入远不够抵掉读取与比对的开销，还多了一处可能算错的逻辑。
        closureMapper.deleteByStructure(structureId);

        List<BomClosure> rows = new ArrayList<>();
        for (BomWalkSupport.WalkNode n : result.nodes()) {
            if (n.cycle()) {
                // 成环的那一枝不入闭包：写进去会让反查把"环"当成正常父子关系答出去
                continue;
            }
            // 本节点到**每一个**祖先都要有一行，不只是到根 ——
            // 这样"这个件被哪些父件用到"才能同时答出直接父件（depth=1）与隔代祖先。
            for (int i = 0; i < n.ancestors().size(); i++) {
                BomClosure c = new BomClosure();
                c.setId(IdWorker.getId());
                c.setTenantId(tenantId);
                c.setStructureId(structureId);
                c.setAncestorPartId(n.ancestors().get(i));
                c.setDescendantPartId(n.childPartId());
                c.setDepth(n.depth() - i);
                c.setPathLine(n.path());
                rows.add(c);
            }
        }

        // (structure_id, ancestor_part_id, descendant_part_id) 唯一。
        // 重复的来源很实际：同一个子件在父件下挂了两行（不同位号、不同行号），
        // 于是一个三元组出现两次。闭包表存的是"装配关系"，
        // "挂了几行"是 bom_line 的事 —— 这里必须去重，否则撞 uk_bom_closure。
        Map<String, BomClosure> dedup = new LinkedHashMap<>();
        for (BomClosure c : rows) {
            dedup.putIfAbsent(c.getAncestorPartId() + "-" + c.getDescendantPartId(), c);
        }
        List<BomClosure> unique = new ArrayList<>(dedup.values());

        for (int i = 0; i < unique.size(); i += BATCH) {
            List<BomClosure> slice = unique.subList(i, Math.min(i + BATCH, unique.size()));
            closureMapper.batchInsert(slice);
        }
        log.debug("结构 {} 闭包重建：展开 {} 节点，写入 {} 行（去重前 {}）",
                structureId, result.nodeCount(), unique.size(), rows.size());

        if (result.hasCycle()) {
            log.warn("结构 {} 展开时发现环：{}", structureId, result.cycles());
        }
        return unique.size();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int rebuildAll() {
        List<BomStructure> all = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getDeletedAt, 0L));
        int total = 0;
        for (BomStructure s : all) {
            total += rebuild(s.getId());
        }
        return total;
    }

    @Override
    public WhereUsedResultVO whereUsed(Long partId, int limit) {
        long tenantId = TenantContext.get();
        Part part = lookup.requirePart(partId);
        int effLimit = limit <= 0 ? 500 : Math.min(limit, 5000);

        // 多取一条用来判断是否被截断 —— 只回 limit 条的话，"刚好 limit 条"与"被截断"分不清
        List<UsedByVO> rows = closureMapper.reverseLookup(tenantId, partId, effLimit + 1);
        boolean truncated = rows.size() > effLimit;
        if (truncated) {
            rows = rows.subList(0, effLimit);
        }
        int direct = 0;
        for (UsedByVO r : rows) {
            if (r.getDepth() != null && r.getDepth() == 1) {
                direct++;
            }
        }

        List<WhereUsedResultVO.PendingParent> pendingParents = findUnpublishedStructuresUsing(partId);
        List<String> pending = pendingParents.stream()
                .map(p -> p.parentPartNumber() + " " + (p.revision() == null ? "" : p.revision()) + " / " + p.viewCode())
                .toList();

        List<String> notes = new ArrayList<>();
        if (rows.isEmpty() && !pending.isEmpty()) {
            notes.add("闭包表里暂无记录：有 " + pending.size()
                    + " 棵 BOM 用到了该件，但它们尚未发布。闭包只在发布时重建（见 docs/12 决策 8），"
                    + "因此这里查不到 —— 这不等于「没被使用」");
        }
        if (truncated) {
            notes.add("结果超过上限 " + effLimit + " 条，已截断。请提高 limit 或按视图/父件筛选");
        }

        return new WhereUsedResultVO(
                part.getId(), part.getPartNumber(), part.getName(), part.getPartCategory(),
                rows, direct, rows.size(), truncated,
                closureMapper.countByDescendant(tenantId, partId),
                pending, notes, pendingParents, ecoHintsOf(rows, pendingParents));
    }

    /**
     * 父件里有哪些正被未关闭的变更单改动。
     *
     * <p><b>为什么说变了提供顶点的 Mapper 注入会引入循环依赖 </b>：
     * 这里复用 {@link ChangeLockGuard#locksOf} —— 它已经是"哪些未关闭单据锁着某对象"的
     * 唯一真相（单据状态的"已结束"判定在那里就一处）。在这里重写一遍 likewise 能编译，
     * 但半年后两处判定不一致时，用户会看到"反查说没单、检出却被拦"这种没法解释的组合。
     *
     * <p>只取前 {@code MAX} 个去重父件：反查的上限是 5000，逐个查锁会把一次反查
     * 变成几千次遍历。持有未关闭变更的父件通常是个位数，这里宁可少查也不要拖垮热路径。
     */
    private static final int ECO_SCAN_LIMIT = 200;

    /**
     * Finds open ECOs on the parents found by a where-used query, limited to {@code ECO_SCAN_LIMIT}
     * parents.
     */
    private List<WhereUsedResultVO.EcoHint> ecoHintsOf(List<UsedByVO> rows,
                                                       List<WhereUsedResultVO.PendingParent> pending) {
        long tenantId = TenantContext.get();
        Map<Long, String> partNumbers = new LinkedHashMap<>();
        for (UsedByVO r : rows) {
            if (r.getAncestorPartId() != null && r.getAncestorPartNumber() != null) {
                partNumbers.putIfAbsent(r.getAncestorPartId(), r.getAncestorPartNumber());
            }
        }
        if (partNumbers.size() > ECO_SCAN_LIMIT) {
            log.warn("反查命中父件 {} 个，超过 {} —— ECO 提示只扫前 {} 个（全量扫描会把反查变成几千次查库）",
                    partNumbers.size(), ECO_SCAN_LIMIT, ECO_SCAN_LIMIT);
            partNumbers = new LinkedHashMap<>(partNumbers.entrySet().stream().limit(ECO_SCAN_LIMIT)
                    .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                            (a, b) -> a, LinkedHashMap::new)));
        }

        List<WhereUsedResultVO.EcoHint> out = new ArrayList<>();
        for (Map.Entry<Long, String> e : partNumbers.entrySet()) {
            // 变更单的影响项挂在"版本"上，所以要先把物料换成它当前的大版本
            Long revId = lookup.resolveLatestRevisionId(e.getKey());
            if (revId == null) {
                continue;
            }
            for (ChangeLockVO lock : changeLockGuard.locksOf("PART_REVISION", revId)) {
                out.add(new WhereUsedResultVO.EcoHint(e.getValue(), lock.changeId(), lock.changeNo(),
                        lock.changeType(), lock.stateCode(), lock.locked()));
            }
        }
        return out;
    }

    /**
     * 找出"直接引用了该件、但所属结构尚未发布"的结构。
     *
     * <p>查的是 {@code bom_line}（编辑态真相）而不是闭包（派生数据）——
     * 这正是要回答"为什么闭包里没有"这个问题的唯一办法。
     */
    private List<WhereUsedResultVO.PendingParent> findUnpublishedStructuresUsing(Long partId) {
        long tenantId = TenantContext.get();
        List<BomLine> lines = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getTenantId, tenantId)
                .eq(BomLine::getDeletedAt, 0L)
                .eq(BomLine::getChildPartId, partId));
        if (lines.isEmpty()) {
            return List.of();
        }
        Set<Long> structureIds = new LinkedHashSet<>();
        for (BomLine l : lines) {
            structureIds.add(l.getStructureId());
        }
        List<BomStructure> structures = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, tenantId)
                .eq(BomStructure::getDeletedAt, 0L)
                .ne(BomStructure::getStateCode, "RELEASED")
                .in(BomStructure::getId, structureIds));
        if (structures.isEmpty()) {
            return List.of();
        }
        return structureParents(structures);
    }

    /** Resolves structures to their parent parts with batch lookups. */
    private List<WhereUsedResultVO.PendingParent> structureParents(List<BomStructure> structures) {
        List<Long> revisionIds = structures.stream().map(BomStructure::getParentPartRevisionId).toList();
        Map<Long, com.aiplm.plm.core.domain.PartRevision> revs = lookup.revisionsByIds(revisionIds);
        Set<Long> partIds = new LinkedHashSet<>();
        for (var r : revs.values()) {
            partIds.add(r.getPartId());
        }
        Map<Long, Part> parts = lookup.partsByIds(partIds);
        List<WhereUsedResultVO.PendingParent> out = new ArrayList<>(structures.size());
        for (BomStructure s : structures) {
            var rev = revs.get(s.getParentPartRevisionId());
            Part p = rev == null ? null : parts.get(rev.getPartId());
            String pn = p == null ? ("rev#" + s.getParentPartRevisionId()) : p.getPartNumber();
            out.add(new WhereUsedResultVO.PendingParent(pn, p == null ? null : p.getName(),
                    rev == null ? null : rev.getRevision(), s.getViewCode(), s.getStateCode()));
        }
        return out;
    }

    @Override
    public List<String> detectCycles(Long structureId) {
        return walkSupport.walk(structureId, BomWalkSupport.MAX_SAFE_DEPTH).cycles();
    }

    @Override
    public void assertNoCycle(String viewCode, Long parentPartId, Long childPartId) {
        if (parentPartId == null || childPartId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "父件与子件均不能为空");
        }
        // 自己挂自己：最常见的一处笔误，单独拦，提示比走完整下钻更清楚
        if (parentPartId.equals(childPartId)) {
            throw BizException.of(ErrorCode.BOM_CHILD_SELF, "父件不能把自己作为子件");
        }
        // 成环 ⟺ 父件已经在子件的子树里。
        // 做法：从子件的当前结构出发下钻，看能否碰到父件。
        // 不用闭包表来判断：闭包只在发布时重建，编辑态下是**滞后**的，
        // 拿滞后的数据做正确性校验会漏放（该拒的没拒）。
        Long childRev = lookup.resolveLatestRevisionId(childPartId);
        if (childRev == null) {
            return; // 子件还没有任何大版本 → 不可能是父件的祖先
        }
        Long childStructureId = walkSupport
                .findStructureIds(List.of(childRev), viewCode, TenantContext.get())
                .get(childRev);
        if (childStructureId == null) {
            return; // 子件没有 BOM → 没有后代 → 不成环
        }
        BomWalkSupport.WalkResult sub = walkSupport.walk(childStructureId, BomWalkSupport.MAX_SAFE_DEPTH);
        for (BomWalkSupport.WalkNode n : sub.nodes()) {
            if (parentPartId.equals(n.childPartId())) {
                // 给物料编码链而不是"行号 + id"：环通常藏在三层以下，
                // 只报 "行号 10/20 上已出现过物料 123" 时，用户得先自己把 id 翻成编码
                // 再拼出这条链，翻不出来就只能整棵树逐行找（docs/29 半成品清单 BOM 域）
                StringBuilder chain = new StringBuilder(walkSupport.numberOf(parentPartId)).append("→");
                for (Long a : n.ancestors()) {
                    chain.append(walkSupport.numberOf(a)).append("→");
                }
                chain.append(walkSupport.numberOf(parentPartId));
                throw BizException.of(ErrorCode.BOM_CYCLE_DETECTED,
                        "会形成环：" + chain + "（行号 " + n.path()
                                + "）。把父件 " + walkSupport.numberOf(parentPartId) + " 挂到子件 "
                                + walkSupport.numberOf(childPartId) + " 之下，而子件的下级里已经有它了");
            }
        }
    }
}
