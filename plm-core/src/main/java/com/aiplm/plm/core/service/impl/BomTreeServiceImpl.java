package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.BomSubstitute;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartIteration;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.dto.AddBomLineCmd;
import com.aiplm.plm.core.dto.BomLineVO;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.EffectivityVO;
import com.aiplm.plm.core.dto.LineNumberPair;
import com.aiplm.plm.core.dto.ReorderLinesCmd;
import com.aiplm.plm.core.dto.UpdateBomLineCmd;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.BomSubstituteMapper;
import com.aiplm.plm.core.mapper.PartIterationMapper;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.BomFingerprintService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.EffectivityService;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Edits BOM lines and expands the tree. Every edit marks the content fingerprint as outdated. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomTreeServiceImpl implements BomTreeService {

    /** 行号间隔。留间隔是为了插行时不用重排全表 */
    private static final int LINE_STEP = 10;

    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final BomSubstituteMapper substituteMapper;
    private final PartIterationMapper iterationMapper;
    private final BomWalkSupport walkSupport;
    private final BomStructureService structureService;
    private final BomClosureService closureService;
    private final BomFingerprintService fingerprintService;
    private final EffectivityService effectivityService;
    private final PlmLookupService lookup;
    private final AclService aclService;
    private final AuditService auditService;
    private final EffectivityTreePruner effectivityTreePruner;

    // ------------------------------------------------------------------
    // 读
    // ------------------------------------------------------------------

    @Override
    public BomTreeNodeVO tree(Long structureId, int maxDepth, EffectivityQuery effectivity) {
        return tree(structureId, maxDepth, effectivity, null, null);
    }

    @Override
    public BomTreeNodeVO tree(Long structureId, int maxDepth, EffectivityQuery effectivity,
                              String effectivityMode, String effectivityNote) {
        BomStructure structure = structureService.require(structureId);
        PartRevision rootRev = lookup.requireRevision(structure.getParentPartRevisionId());
        Part rootPart = lookup.requirePart(rootRev.getPartId());

        BomWalkSupport.WalkResult walk = walkSupport.walk(structureId, maxDepth);
        List<BomWalkSupport.WalkNode> nodes = walk.nodes();

        // 批量补子件主数据与版本号（逐个查是 3000 次往返）
        Map<Long, Part> parts = lookup.partsByIds(nodes.stream().map(BomWalkSupport.WalkNode::childPartId).toList());
        Map<Long, PartRevision> revisions = lookup.revisionsByIds(
                nodes.stream().map(BomWalkSupport.WalkNode::resolvedRevisionId).filter(Objects::nonNull).toList());

        BomTreeNodeVO root = new BomTreeNodeVO();
        root.setPartId(rootPart.getId());
        root.setPartNumber(rootPart.getPartNumber());
        root.setPartName(rootPart.getName());
        root.setPartCategory(rootPart.getPartCategory());
        root.setSourceType(rootPart.getSourceType());
        root.setChildRevision(rootRev.getRevision());
        root.setChildRevisionId(rootRev.getId());
        root.setResolvedRevisionId(rootRev.getId());
        root.setResolvedRevision(rootRev.getRevision());
        root.setDepth(0);
        root.setPath("");
        root.setLineNumber(null);

        // 按 path 建索引，再逐层挂。因为 WalkNode 已按 depth 升序（BFS 天然有序），
        // 处理父节点时它一定已经建好了。
        Map<String, BomTreeNodeVO> byPath = new LinkedHashMap<>();
        for (BomWalkSupport.WalkNode n : nodes) {
            Part child = parts.get(n.childPartId());
            PartRevision resolvedRev = n.resolvedRevisionId() == null
                    ? null : revisions.get(n.resolvedRevisionId());
            BomTreeNodeVO vo = toTreeNode(n, child, resolvedRev);
            byPath.put(n.path(), vo);
        }

        for (BomWalkSupport.WalkNode n : nodes) {
            BomTreeNodeVO vo = byPath.get(n.path());
            if (vo == null) {
                continue;
            }
            if (n.depth() == 1) {
                root.getChildren().add(vo);
            } else {
                String parentPath = parentPathOf(n.path());
                BomTreeNodeVO parent = byPath.get(parentPath);
                if (parent == null) {
                    continue;
                }
                parent.getChildren().add(vo);
            }
        }

        // 生效性三重过滤（结构行 + 子件版本 + 替代料）统一在展开之后裁剪，快照路径同一个裁剪器，
        // 两条路径的答案因此一致（UC-EFF-02，见 EffectivityTreePruner）。
        // "父件在这段时间不装"意味着整枝都不在这台机器上 —— 裁剪器按父子关系整枝去掉。
        effectivityTreePruner.apply(root, effectivity, effectivityMode, effectivityNote);

        // 环提示挂到根上，让前端能一眼看到"这棵树有问题"
        if (walk.hasCycle()) {
            log.warn("结构 {} 展开发现环：{}", structureId, walk.cycles());
        }
        return root;
    }

    /** path 形如 10/20/30，取其父 path（10/20）。depth=1 时没有父，调用方已排除 */
    private String parentPathOf(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? null : path.substring(0, idx);
    }

    @Override
    public List<BomLineVO> lines(Long structureId) {
        structureService.require(structureId);
        List<BomLine> rows = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getSortOrder)
                .orderByAsc(BomLine::getLineNumber));
        return toLineVOs(rows);
    }

    @Override
    public BomLineVO getLine(Long lineId) {
        BomLine l = requireLine(lineId);
        List<BomLineVO> vos = toLineVOs(List.of(l));
        return vos.get(0);
    }

    // ------------------------------------------------------------------
    // 写
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BomLineVO addLine(AddBomLineCmd cmd) {
        try (var scope = auditService.scope()) {
            BomLineVO r = doAddLine(cmd);
            auditService.human("ADD_LINE", AclTargets.BOM, r.structureId(), null,
                    kv("lineId", r.id(), "lineNumber", r.lineNumber(), "child", r.childPartNumber()));
            return r;
        }
    }

    /**
     * Adds one line after checking the editable state, child state and cycles, and assigns a line
     * number.
     */
    private BomLineVO doAddLine(AddBomLineCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        if (cmd.structureId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定 BOM 结构（structureId）");
        }
        BomStructure structure = structureService.require(cmd.structureId());
        structureService.assertEditable(structure.getId());

        Part child = lookup.requirePart(cmd.childPartId());
        PartRevision parentRev = lookup.requireRevision(structure.getParentPartRevisionId());
        Long parentPartId = parentRev.getPartId();

        // 1) 闸门表「可进 BOM」列：子件必须已发布。
        //    此前这一格完全没有实现 —— 草稿件、审核中件、废弃件都能挂进 BOM，
        //    于是"这个 BOM 能不能照着生产"变成了一个没人回答得了的问题：
        //    制造拿到的结构里混着还没定稿的零件。
        //    ★ OBSOLETE 是「仅存量引用」= 已经挂在里面的不动，**新增一律拒绝**：
        //      这里正是新增路径，所以废弃件同样拒收。
        Long resolvedChildRevisionId = cmd.childRevisionId() != null
                ? cmd.childRevisionId()
                : lookup.resolveLatestRevisionId(child.getId());
        if (resolvedChildRevisionId != null) {
            PartRevision childRev = lookup.requireRevision(resolvedChildRevisionId);
            if (!LifecycleState.RELEASED.equalsIgnoreCase(childRev.getStateCode())) {
                throw BizException.of(ErrorCode.BOM_CHILD_NOT_RELEASED,
                        "子件 " + child.getPartNumber() + " 当前状态为 " + childRev.getStateCode()
                                + "，只有已发布（RELEASED）的物料能作为新子件加入 BOM"
                                + "（闸门表 docs/09 S5）");
            }
        }

        // 2) 环检测必须在落库前 —— 落库后再发现，整棵树就打不开了，
        //    而用户看到的是"打开 BOM 报 500"，找不到是哪一行造成的
        closureService.assertNoCycle(structure.getViewCode(), parentPartId, cmd.childPartId());

        // 2) 精确引用要校验子件确实属于该物料：传错一个 id 会造出
        //    "轴承6205 挂到了 主轴箱体 的 A 版"这种看不出来的错配
        Long childRevisionId = cmd.childRevisionId();
        if (childRevisionId != null) {
            PartRevision cr = lookup.requireRevision(childRevisionId);
            if (!Objects.equals(cr.getPartId(), child.getId())) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "锁定的大版本 " + childRevisionId + " 不属于子件 " + child.getPartNumber());
            }
        }

        BomLine line = new BomLine();
        line.setTenantId(tenantId);
        line.setStructureId(structure.getId());
        line.setLineNumber(allocateLineNumber(structure.getId(), cmd.lineNumber(), cmd.afterLineId()));
        line.setChildPartId(child.getId());
        line.setChildRevisionId(childRevisionId);
        line.setResolvedRevisionId(childRevisionId != null
                ? childRevisionId : lookup.resolveLatestRevisionId(child.getId()));
        line.setQuantity(cmd.quantity() == null ? BigDecimal.ONE : cmd.quantity());
        line.setUnit(StringUtils.hasText(cmd.unit()) ? cmd.unit() : child.getUnit());
        line.setFindNumber(cmd.findNumber());
        line.setReferenceDesignatorType(cmd.referenceDesignatorType());
        line.setOptional(Boolean.TRUE.equals(cmd.optional()));
        // 虚拟件的默认值跟随子件主数据的 source_type：主数据说是虚拟件，这里就默认虚拟。
        // 允许显式覆盖（cmd.phantom 非空时以调用方为准），因为同一物料在不同装配里
        // 可能一个当虚拟件（不采购）一个当实体
        line.setPhantom(cmd.phantom() != null ? cmd.phantom() : "PHANTOM".equalsIgnoreCase(child.getSourceType()));
        // 插到某行之后时，次序也必须紧跟那一行 —— 只分配了中间行号、sort_order 却追加到末尾的话，
        // 列表（按 sort_order）会把"在 10 后插入的 15"显示在最底部（docs/20 坑 49）
        line.setSortOrder(cmd.afterLineId() == null
                ? nextSortOrder(structure.getId())
                : sortOrderAfter(structure.getId(), cmd.afterLineId()));
        line.setRemark(cmd.remark());
        line.setDeletedAt(0L);
        line.setCreatedBy(UserContext.get());
        line.setUpdatedBy(UserContext.get());
        lineMapper.insert(line);

        // ★ 内容变了 → 指纹作废（自己是 NULL，祖先也一起 NULL），随后的
        //   refreshCounters 会把自己的重新算出来。祖先留在 NULL 是刻意的：
        //   它们的快照确实失真了，下次读取该退回实时展开而不是答旧的。
        fingerprintService.markDirty(structure.getId());
        refreshCounters(structure.getId());
        return getLine(line.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Long> addLinesBulk(Long structureId, List<AddBomLineCmd> cmds) {
        try (var scope = auditService.scope()) {
            List<Long> r = doAddLinesBulk(structureId, cmds);
            auditService.human("ADD_LINES", AclTargets.BOM, structureId, null, kv("count", r.size()));
            return r;
        }
    }

    /**
     * Adds many lines with batch lookups and a single counter refresh. There is no cycle check here:
     * the importer checks the whole tree before calling it.
     */
    private List<Long> doAddLinesBulk(Long structureId, List<AddBomLineCmd> cmds) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        List<Long> out = new ArrayList<>();
        if (cmds == null || cmds.isEmpty()) {
            return out;
        }
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        BomStructure structure = structureService.require(structureId);
        structureService.assertEditable(structure.getId());

        // ---- 批量取子件与大版本：一次 IN，不在循环里逐个查 ----
        Set<Long> partIds = new LinkedHashSet<>();
        Set<Long> revIds = new LinkedHashSet<>();
        for (AddBomLineCmd c : cmds) {
            if (c.childPartId() != null) {
                partIds.add(c.childPartId());
            }
            if (c.childRevisionId() != null) {
                revIds.add(c.childRevisionId());
            }
        }
        Map<Long, Part> parts = partIds.isEmpty() ? Map.of() : lookup.partsByIds(partIds);
        Map<Long, PartRevision> revs = revIds.isEmpty() ? Map.of() : lookup.revisionsByIds(revIds);

        // 已有行号：一次性取回来做冲突判断，避免每行 count 一次
        Set<String> usedLineNumbers = new HashSet<>();
        for (BomLine l : lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .select(BomLine::getLineNumber)
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getDeletedAt, 0L))) {
            if (l.getLineNumber() != null) {
                usedLineNumbers.add(l.getLineNumber());
            }
        }
        int nextLineNo = lineMapper.maxLineNumber(structureId) + LINE_STEP;
        int nextSort = nextSortOrder(structureId);

        List<BomLine> batch = new ArrayList<>(cmds.size());
        for (AddBomLineCmd c : cmds) {
            Part child = parts.get(c.childPartId());
            if (child == null) {
                throw BizException.of(ErrorCode.PART_NOT_FOUND,
                        "BOM 行引用的子件不存在：" + c.childPartId());
            }
            // 精确引用必须校验"该大版本确实属于该子件"：传错一个 id 会造出
            // "轴承6205 挂到了 主轴箱体 的 A 版"这种看不出来的错配
            Long childRevisionId = c.childRevisionId();
            if (childRevisionId != null) {
                PartRevision cr = revs.get(childRevisionId);
                if (cr == null) {
                    throw BizException.of(ErrorCode.PART_NOT_FOUND,
                            "BOM 行引用的大版本不存在：" + childRevisionId);
                }
                if (!Objects.equals(cr.getPartId(), child.getId())) {
                    throw BizException.of(ErrorCode.PARAM_INVALID,
                            "锁定的大版本 " + childRevisionId + " 不属于子件 " + child.getPartNumber());
                }
            }

            String lineNumber;
            if (StringUtils.hasText(c.lineNumber())) {
                lineNumber = c.lineNumber();
                if (!usedLineNumbers.add(lineNumber)) {
                    throw BizException.of(ErrorCode.BOM_LINE_CONFLICT,
                            "结构内行号重复：" + lineNumber
                                    + "（同一结构内行号唯一，见 uk_bom_line_no）");
                }
            } else {
                lineNumber = String.valueOf(nextLineNo);
                nextLineNo += LINE_STEP;
                usedLineNumbers.add(lineNumber);
            }

            BomLine line = new BomLine();
            line.setTenantId(tenantId);
            line.setStructureId(structureId);
            line.setLineNumber(lineNumber);
            line.setChildPartId(child.getId());
            line.setChildRevisionId(childRevisionId);
            line.setResolvedRevisionId(childRevisionId != null
                    ? childRevisionId : lookup.resolveLatestRevisionId(child.getId()));
            line.setQuantity(c.quantity() == null ? BigDecimal.ONE : c.quantity());
            line.setUnit(StringUtils.hasText(c.unit()) ? c.unit() : child.getUnit());
            line.setFindNumber(c.findNumber());
            line.setReferenceDesignatorType(c.referenceDesignatorType());
            line.setOptional(Boolean.TRUE.equals(c.optional()));
            line.setPhantom(c.phantom() != null
                    ? c.phantom() : "PHANTOM".equalsIgnoreCase(child.getSourceType()));
            line.setSortOrder(nextSort);
            nextSort += LINE_STEP;
            line.setRemark(c.remark());
            line.setDeletedAt(0L);
            line.setCreatedBy(userId);
            line.setUpdatedBy(userId);

            lineMapper.insert(line);
            batch.add(line);
            out.add(line.getId());
        }

        // 计数器与深度：全部插完后刷新一次（单行模式下这是每行都做的动作）
        fingerprintService.markDirty(structureId);
        refreshCounters(structureId);
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BomLineVO updateLine(Long lineId, UpdateBomLineCmd cmd) {
        try (var scope = auditService.scope()) {
            BomLineVO r = doUpdateLine(lineId, cmd);
            auditService.human("UPDATE_LINE", AclTargets.BOM, r.structureId(), null,
                    kv("lineId", lineId, "lineNumber", r.lineNumber(), "child", r.childPartNumber(), "change", cmd));
            return r;
        }
    }

    /** Updates the given fields of a line. A {@code childRevisionId} of 0 removes the revision lock. */
    private BomLineVO doUpdateLine(Long lineId, UpdateBomLineCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        BomLine line = requireLine(lineId);
        BomStructure structure = structureService.require(line.getStructureId());
        structureService.assertEditable(structure.getId());

        BomLine patch = new BomLine();
        patch.setId(line.getId());
        if (cmd.quantity() != null) {
            patch.setQuantity(cmd.quantity());
        }
        if (cmd.unit() != null) {
            patch.setUnit(cmd.unit());
        }
        if (cmd.findNumber() != null) {
            patch.setFindNumber(cmd.findNumber());
        }
        if (cmd.referenceDesignatorType() != null) {
            patch.setReferenceDesignatorType(cmd.referenceDesignatorType());
        }
        if (cmd.optional() != null) {
            patch.setOptional(cmd.optional());
        }
        if (cmd.phantom() != null) {
            patch.setPhantom(cmd.phantom());
        }
        if (cmd.remark() != null) {
            patch.setRemark(cmd.remark());
        }
        if (cmd.childRevisionId() != null) {
            if (cmd.childRevisionId() == 0L) {
                // 解除锁定 → 回到"跟随最新"，解析缓存要同步重置
                // updateById skips null fields, so clearing the lock needs an explicit SET ... = NULL.
                lineMapper.update(null, Wrappers.<BomLine>lambdaUpdate()
                        .eq(BomLine::getId, line.getId())
                        .set(BomLine::getChildRevisionId, null));
                patch.setResolvedRevisionId(lookup.resolveLatestRevisionId(line.getChildPartId()));
            } else {
                PartRevision cr = lookup.requireRevision(cmd.childRevisionId());
                if (!Objects.equals(cr.getPartId(), line.getChildPartId())) {
                    throw BizException.of(ErrorCode.PARAM_INVALID,
                            "锁定的大版本 " + cmd.childRevisionId() + " 不属于该行的子件");
                }
                patch.setChildRevisionId(cmd.childRevisionId());
                patch.setResolvedRevisionId(cmd.childRevisionId());
            }
        }
        patch.setUpdatedBy(UserContext.get());
        lineMapper.updateById(patch);

        // ★ 无条件 markDirty：这里的 cmd.* 是「非空才写」，可能一个字段都没变，
        //   但判断"到底动没动"要重新读一遍，不如直接作废指纹让 refresh 去算 ——
        //   NULL 的方向是安全侧（退回实时展开），不会因为多清一次而答错。
        fingerprintService.markDirty(structure.getId());
        // 解析缓存变了会影响展开结果 → 冗余列要跟着刷
        if (cmd.childRevisionId() != null) {
            refreshCounters(structure.getId());
        }
        return getLine(line.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteLine(Long lineId) {
        try (var scope = auditService.scope()) {
            Long structureId = doDeleteLine(lineId);
            auditService.human("DELETE_LINE", AclTargets.BOM, structureId, null, kv("lineId", lineId));
        }
    }

    /** Soft-deletes the line and returns the id of the structure it belonged to (needed by the audit record). */
    private Long doDeleteLine(Long lineId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        BomLine line = requireLine(lineId);
        BomStructure structure = structureService.require(line.getStructureId());
        structureService.assertEditable(structure.getId());

        // 软删（deleted_at 参与唯一索引，所以必须写时间戳而不是 1）。
        // 不级联删子级：子级属于"子件自己的结构头"，与此行无关 ——
        // 删掉父件下的一行，不代表要删掉那颗子件的 BOM。
        BomLine patch = new BomLine();
        patch.setId(line.getId());
        patch.setDeletedAt(System.currentTimeMillis());
        patch.setUpdatedBy(UserContext.get());
        lineMapper.updateById(patch);

        fingerprintService.markDirty(structure.getId());
        refreshCounters(structure.getId());
        return structure.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reorder(Long structureId, ReorderLinesCmd cmd) {
        try (var scope = auditService.scope()) {
            doReorder(structureId, cmd);
            auditService.human("REORDER", AclTargets.BOM, structureId, null, null);
        }
    }

    /**
     * Renumbers lines to the requested order in two steps, because the unique line number would
     * collide in one.
     */
    private void doReorder(Long structureId, ReorderLinesCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        BomStructure structure = structureService.require(structureId);
        structureService.assertEditable(structure.getId());

        List<BomLine> all = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L));
        Map<Long, BomLine> byId = new LinkedHashMap<>();
        for (BomLine l : all) {
            byId.put(l.getId(), l);
        }

        // 只重排给出的那些行，其余保持原顺序跟在后面。
        // 这样"只拖了中间三层"不会顺带改动别的行 —— 前端拖拉只会传它动的那些。
        List<BomLine> ordered = new ArrayList<>();
        Set<Long> seen = new LinkedHashSet<>();
        for (Long id : cmd.lineIds()) {
            BomLine l = byId.get(id);
            if (l == null) {
                throw BizException.of(ErrorCode.BOM_LINE_NOT_FOUND,
                        "行 " + id + " 不属于结构 " + structureId + "（或已删除）");
            }
            if (seen.add(id)) {
                ordered.add(l);
            }
        }
        for (BomLine l : all) {
            if (!seen.contains(l.getId())) {
                ordered.add(l);
            }
        }

        // sort_order 与 line_number 一起写：sort_order 是权威次序，
        // line_number 是给人看的编号（按新次序重新发 10/20/30…）
        List<LineNumberPair> pairs = new ArrayList<>(ordered.size());
        int i = 0;
        for (BomLine l : ordered) {
            i += LINE_STEP;
            pairs.add(new LineNumberPair(l.getId(), String.valueOf(i)));
        }
        lineMapper.renumberBulk(structureId, pairs);

        // sort_order 用逐行更新（它没有唯一键，不需要 CASE），数量与结构直接行数同阶
        int order = 0;
        for (BomLine l : ordered) {
            BomLine patch = new BomLine();
            patch.setId(l.getId());
            patch.setSortOrder(order += LINE_STEP);
            patch.setUpdatedBy(UserContext.get());
            lineMapper.updateById(patch);
        }
        log.debug("结构 {} 重排 {} 行", structureId, ordered.size());

        // 重排改的是 line_number / sort_order，两者都在内容指纹里 —— 快照里记录的行号
        // 与人现在看到的不一样了，与"数量改了"一样要判过期。
        // 这里不调 refreshCounters（它要重新展开整棵树，而这次只是换次序），
        // 只作废指纹：读取会退回实时展开，答案是对的。
        fingerprintService.markDirty(structureId);
    }

    @Override
    public int refreshCounters(Long structureId) {
        BomStructure structure = structureService.require(structureId);
        BomWalkSupport.WalkResult walk = walkSupport.walk(structureId, BomWalkSupport.MAX_SAFE_DEPTH);
        BomStructure patch = new BomStructure();
        patch.setId(structure.getId());
        patch.setNodeCount(walk.nodeCount());
        patch.setMaxDepth(walk.maxDepth());
        patch.setUpdatedBy(UserContext.get());
        // ★ 顺手把内容指纹重算回去 —— 这一趟完整展开已经走过了，指纹几乎是白拿的。
        //   这正是 E7 要修的那条路径：以前"手工刷计数器"会把 updated_at 推到快照之后，
        //   内容一行没变却被判过期；现在刷完计数器指纹与快照仍然相等 ⇒ 依旧新鲜。
        //   另一层效果是这个端点还能当作"自愈"入口：任何把指纹清成 NULL 的失效，
        //   调一次这里就重新变成可比对了。
        patch.setContentHash(fingerprintService.of(structure.getId(), structure.getViewCode(), walk));
        structureMapper.updateById(patch);
        return walk.nodeCount();
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /**
     * 发布后不可直接改 —— 这条规则在 PLM 里是硬约束（改已发布基线必须留痕）。
     *
     * <p>P2 阶段还没有变更单流程（那是 P3），所以配套提供"撤销发布"：
     * 把状态退回 INWORK 并丢掉快照，让读取回到实时递归。
     * 撤销动作本身会被 structure 的审计列记录。
     */
    // 「能不能改」的判据已上移到 BomStructureService#assertEditable：
    // 成组替代执行也要改 BOM 行，闸门必须只有一处（见那里的注释）。

    private BomLine requireLine(Long lineId) {
        if (lineId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "BOM 行 id 不能为空");
        }
        BomLine l = lineMapper.selectOne(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getId, lineId)
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L));
        if (l == null) {
            throw BizException.of(ErrorCode.BOM_LINE_NOT_FOUND, "BOM 行不存在：" + lineId);
        }
        return l;
    }

    /**
     * 分配行号。
     *
     * <p>三条路径：
     * <ol>
     *   <li>调用方给了行号 → 直接用（导入时保留 Excel 原行号），但要查重</li>
     *   <li>追加（没给 afterLineId）→ 最大行号 + 10</li>
     *   <li>插入到某行之后 → 取与该行下一个行号的中点；若夹缝已被占满（差 &lt; 2），
     *       先整体重排本结构（10/20/30…）再取中点</li>
     * </ol>
     * 第 3 条里的重排是"间隔被用完时"才发生，正常使用下几乎不会触发 ——
     * 这正是当初选 10 为间隔而不是 1 的原因。
     */
    private String allocateLineNumber(Long structureId, String requested, Long afterLineId) {
        if (StringUtils.hasText(requested)) {
            Long used = lineMapper.selectCount(Wrappers.<BomLine>lambdaQuery()
                    .eq(BomLine::getStructureId, structureId)
                    .eq(BomLine::getLineNumber, requested)
                    .eq(BomLine::getDeletedAt, 0L));
            if (used != null && used > 0) {
                throw BizException.of(ErrorCode.BOM_LINE_CONFLICT,
                        "结构内行号已存在：" + requested + "（同一结构内行号唯一，见 uk_bom_line_no）");
            }
            return requested;
        }
        if (afterLineId == null) {
            int max = lineMapper.maxLineNumber(structureId);
            return String.valueOf(max + LINE_STEP);
        }
        BomLine after = requireLine(afterLineId);
        if (!Objects.equals(after.getStructureId(), structureId)) {
            throw BizException.of(ErrorCode.BOM_LINE_NOT_FOUND,
                    "afterLineId " + afterLineId + " 不属于结构 " + structureId);
        }
        int afterNum = parseLineNumber(after.getLineNumber());
        Integer nextNum = findNextLineNumber(structureId, afterNum);
        if (nextNum == null) {
            return String.valueOf(afterNum + LINE_STEP);
        }
        if (nextNum - afterNum >= 2) {
            return String.valueOf(afterNum + (nextNum - afterNum) / 2);
        }
        // 夹缝占满 → 重排后重来。重排会把间隙恢复成 10，所以取中点必定成功
        log.info("结构 {} 行号间隔已用尽（{} 与 {} 相邻），触发重排", structureId, afterNum, nextNum);
        renumberStructure(structureId);
        return String.valueOf(afterNum + LINE_STEP / 2);
    }

    /** 取比 given 大的最小行号；没有返回 null */
    private Integer findNextLineNumber(Long structureId, int given) {
        List<BomLine> rows = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .select(BomLine::getLineNumber)
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getDeletedAt, 0L));
        int best = Integer.MAX_VALUE;
        for (BomLine l : rows) {
            int n = parseLineNumber(l.getLineNumber());
            if (n > given && n < best) {
                best = n;
            }
        }
        return best == Integer.MAX_VALUE ? null : best;
    }

    /** 把本结构的行号重排成 10/20/30…（按 sort_order，其次按当前行号） */
    private void renumberStructure(Long structureId) {
        List<BomLine> rows = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getSortOrder)
                .orderByAsc(BomLine::getLineNumber));
        List<LineNumberPair> pairs = new ArrayList<>(rows.size());
        int i = 0;
        for (BomLine l : rows) {
            pairs.add(new LineNumberPair(l.getId(), String.valueOf(i += LINE_STEP)));
        }
        if (!pairs.isEmpty()) {
            lineMapper.renumberBulk(structureId, pairs);
        }
    }

    /**
     * 插到 {@code afterLineId} 之后的 sort_order：取它与下一行的中点；夹缝用尽（差 &lt; 2）
     * 就把本结构的 sort_order 重排成 10/20/30…（保持现有次序）再取中点 —— 与行号的分配同一套逻辑。
     * sort_order 没有唯一键，重排逐行写即可（同 {@link #reorder}）。
     */
    private int sortOrderAfter(Long structureId, Long afterLineId) {
        for (int attempt = 0; attempt < 2; attempt++) {
            BomLine after = requireLine(afterLineId);
            int a = after.getSortOrder() == null ? 0 : after.getSortOrder();
            Integer next = null;
            for (BomLine l : lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                    .select(BomLine::getId, BomLine::getSortOrder)
                    .eq(BomLine::getStructureId, structureId)
                    .eq(BomLine::getDeletedAt, 0L))) {
                Integer o = l.getSortOrder();
                if (o != null && o > a && (next == null || o < next)) {
                    next = o;
                }
            }
            if (next == null) {
                return a + LINE_STEP;
            }
            if (next - a >= 2) {
                return a + (next - a) / 2;
            }
            resequenceSortOrder(structureId);
        }
        // 重排后间隔必为 10，第二轮一定能取到中点；走到这里说明并发改了本结构
        throw BizException.of(ErrorCode.PARAM_INVALID, "结构 " + structureId + " 的行次序正被并发修改，请刷新后重试");
    }

    /** 把本结构的 sort_order 重排成 10/20/30…，保持现有次序（sort_order，其次 id） */
    private void resequenceSortOrder(Long structureId) {
        List<BomLine> rows = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .select(BomLine::getId, BomLine::getSortOrder)
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getSortOrder)
                .orderByAsc(BomLine::getId));
        int order = 0;
        for (BomLine l : rows) {
            BomLine patch = new BomLine();
            patch.setId(l.getId());
            patch.setSortOrder(order += LINE_STEP);
            patch.setUpdatedBy(UserContext.get());
            lineMapper.updateById(patch);
        }
        log.info("结构 {} 次序间隔已用尽，sort_order 重排 {} 行", structureId, rows.size());
    }

    private int nextSortOrder(Long structureId) {
        // 与行号同一套间隔逻辑：追加时取最大 sort_order + 10
        List<BomLine> rows = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .select(BomLine::getSortOrder)
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getDeletedAt, 0L));
        int max = 0;
        for (BomLine l : rows) {
            if (l.getSortOrder() != null && l.getSortOrder() > max) {
                max = l.getSortOrder();
            }
        }
        return max + LINE_STEP;
    }

    /** 行号是 VARCHAR（要容得下 "10.20.30" 这类派生行号），这里只处理纯数字段 */
    private int parseLineNumber(String s) {
        if (!StringUtils.hasText(s)) {
            return 0;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            // 非纯数字（如 "10.20.30" 派生行号）取最后一段的数字部分
            String[] parts = s.trim().split("\\.");
            try {
                return Integer.parseInt(parts[parts.length - 1].replaceAll("\\D", ""));
            } catch (RuntimeException ignore) {
                return 0;
            }
        }
    }

    /** Converts a walk node to a tree node with part and revision data. */
    private BomTreeNodeVO toTreeNode(BomWalkSupport.WalkNode n, Part child, PartRevision resolvedRev) {
        BomTreeNodeVO vo = new BomTreeNodeVO();
        vo.setLineId(n.lineId());
        vo.setLineNumber(n.lineNumber());
        vo.setPartId(n.childPartId());
        vo.setPartNumber(child == null ? null : child.getPartNumber());
        vo.setPartName(child == null ? null : child.getName());
        vo.setPartCategory(child == null ? null : child.getPartCategory());
        vo.setSourceType(child == null ? null : child.getSourceType());
        vo.setChildRevisionId(n.childRevisionId());
        vo.setResolvedRevisionId(n.resolvedRevisionId());
        vo.setResolvedRevision(resolvedRev == null ? null : resolvedRev.getRevision());
        vo.setQuantity(n.quantity());
        vo.setUnit(n.unit());
        vo.setFindNumber(n.findNumber());
        vo.setReferenceDesignatorType(n.referenceDesignatorType());
        vo.setOptional(n.optional());
        vo.setPhantom(n.phantom());
        vo.setSortOrder(n.sortOrder());
        vo.setRemark(n.remark());
        vo.setDepth(n.depth());
        vo.setPath(n.path());
        vo.setCycled(n.cycle());
        return vo;
    }

    /** Converts lines with batch lookups of parts and revisions. */
    private List<BomLineVO> toLineVOs(List<BomLine> rows) {
        List<BomLineVO> out = new ArrayList<>(rows.size());
        if (rows.isEmpty()) {
            return out;
        }
        Map<Long, Part> parts = lookup.partsByIds(rows.stream().map(BomLine::getChildPartId).toList());
        List<Long> revIds = new ArrayList<>();
        for (BomLine l : rows) {
            revIds.add(l.getChildRevisionId());
            revIds.add(l.getResolvedRevisionId());
        }
        Map<Long, PartRevision> revs = lookup.revisionsByIds(revIds);
        // 当前小版本号：批量取一次，别在循环里查
        Map<Long, Integer> iterationByRevision = new LinkedHashMap<>();
        Set<Long> effectiveRevIds = new LinkedHashSet<>();
        for (BomLine l : rows) {
            if (l.getResolvedRevisionId() != null) {
                effectiveRevIds.add(l.getResolvedRevisionId());
            }
        }
        if (!effectiveRevIds.isEmpty()) {
            for (PartIteration it : iterationMapper.selectList(Wrappers.<PartIteration>lambdaQuery()
                    .eq(PartIteration::getLatest, Boolean.TRUE)
                    .eq(PartIteration::getDeletedAt, 0L)
                    .in(PartIteration::getPartRevisionId, effectiveRevIds))) {
                iterationByRevision.put(it.getPartRevisionId(), it.getIteration());
            }
        }
        for (BomLine l : rows) {
            Part p = parts.get(l.getChildPartId());
            PartRevision lockedRev = l.getChildRevisionId() == null ? null : revs.get(l.getChildRevisionId());
            out.add(new BomLineVO(
                    l.getId(), l.getStructureId(), l.getLineNumber(),
                    l.getChildPartId(),
                    p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                    p == null ? null : p.getPartCategory(), p == null ? null : p.getSourceType(),
                    p == null ? null : p.getUnit(),
                    l.getChildRevisionId(), lockedRev == null ? null : lockedRev.getRevision(),
                    l.getResolvedRevisionId(), iterationByRevision.get(l.getResolvedRevisionId()),
                    l.getQuantity(), l.getUnit(), l.getFindNumber(), l.getReferenceDesignatorType(),
                    l.getOptional(), l.getPhantom(), l.getSortOrder(), l.getRemark(), l.getCreatedAt()));
        }
        return out;
    }
}
