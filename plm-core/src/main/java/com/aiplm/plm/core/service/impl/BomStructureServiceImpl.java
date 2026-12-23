package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomSnapshot;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.MdView;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.BomStructureVO;
import com.aiplm.plm.core.dto.CreateStructureCmd;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomSnapshotMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Structure headers: one for each part revision and view. */
@Service
@RequiredArgsConstructor
public class BomStructureServiceImpl implements BomStructureService {

    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final BomSnapshotMapper snapshotMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final PlmLookupService lookup;
    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final AuditService auditService;

    @Override
    public BomStructure require(Long structureId) {
        if (structureId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "BOM 结构 id 不能为空");
        }
        BomStructure s = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getId, structureId)
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getDeletedAt, 0L));
        if (s == null) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_NOT_FOUND, "BOM 结构不存在：" + structureId);
        }
        return s;
    }

    @Override
    public void assertEditable(Long structureId) {
        BomStructure s = require(structureId);
        if ("RELEASED".equalsIgnoreCase(s.getStateCode())) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_RELEASED,
                    "BOM 已发布（" + s.getViewCode() + "），不可直接修改。"
                            + "请先撤销发布（POST /api/bom/structures/" + s.getId() + "/revoke），"
                            + "或在变更单里改");
        }
    }

    @Override
    public BomStructureVO get(Long structureId) {
        return toVO(require(structureId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public BomStructureVO openOrCreate(CreateStructureCmd cmd) {
        try (var scope = auditService.scope()) {
            boolean[] created = {false};
            BomStructureVO r = doOpenOrCreate(cmd, created);
            // 已存在 = 只是"打开"，不是写操作
            if (created[0]) {
                auditService.human("CREATE_STRUCTURE", AclTargets.BOM, r.id(), r.parentPartNumber(),
                        kv("view", r.viewCode(), "source", r.source()));
            }
            return r;
        }
    }

    /**
     * Returns the structure for a revision and view, creating it if needed. The parent revision must
     * be released. {@code created[0]} reports which case applied.
     */
    private BomStructureVO doOpenOrCreate(CreateStructureCmd cmd, boolean[] created) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        long tenantId = TenantContext.get();
        PartRevision revision = lookup.requireRevision(cmd.parentPartRevisionId());

        // ★ 父件必须是已发布版本才能建结构（docs/07 UC-BOM-01 AC-1）。
        //   与子件侧那道闸门（BomTreeServiceImpl 里的 BOM_CHILD_NOT_RELEASED）是一对：
        //   只拦子件时，一棵 BOM 的两侧都不确定 —— 父件可以是草稿 Seattle 上的任意草稿，
        //   于是"这棵结构代表哪个版本的产品"这个问题没有答案，后续发布、闭包、
        //   下发 ERP 全都建立在流沙上。
        if (!LifecycleState.RELEASED.equalsIgnoreCase(revision.getStateCode())) {
            throw BizException.of(ErrorCode.BOM_PARENT_NOT_RELEASED,
                    "父件版本当前状态为 " + revision.getStateCode()
                            + "，只有已发布（RELEASED）的版本才能创建 BOM 结构"
                            + "（闸门表 docs/09 S5 · docs/07 UC-BOM-01 AC-1）");
        }

        MdView view = assertViewWritable(cmd.viewCode());

        BomStructure existing = find(cmd.parentPartRevisionId(), view.getViewCode());
        if (existing != null) {
            return toVO(existing);
        }

        BomStructure s = new BomStructure();
        s.setTenantId(tenantId);
        s.setParentPartRevisionId(revision.getId());
        s.setViewCode(view.getViewCode());
        s.setStateCode("INWORK");
        s.setSource(StringUtils.hasText(cmd.source()) ? cmd.source() : "MANUAL");
        s.setSourceRef(cmd.sourceRef());
        s.setNodeCount(0);
        s.setMaxDepth(0);
        s.setDeletedAt(0L);
        s.setCreatedBy(UserContext.get());
        s.setUpdatedBy(UserContext.get());
        // ★ 站点/产线在建结构时就要定下来：它进唯一键，
        //   事后改等于换了一个变体身份，而不是"改个字段"。
        s.setSiteCode(normDim(cmd.siteCode()));
        s.setLineCode(normDim(cmd.lineCode()));
        structureMapper.insert(s);
        created[0] = true;
        return toVO(s);
    }

    /**
     * 校验"这个视图能不能独立建结构"。
     *
     * <p>三类视图的区别（{@code md_view.view_role}）：
     * NATIVE 设计视图与 TRANSFORM 制造/采购视图都可以有独立结构，
     * <b>REFERENCE 视图不能</b> —— 它的定义就是"只读别人"。
     *
     * <p>不校验的话，用户可以给一个只读参考视图手工建结构，
     * 而那个结构永远不会被任何派生流程更新，变成一份没人维护的影子数据。
     */
    private MdView assertViewWritable(String viewCode) {
        MdView view = lookup.viewOrNull(viewCode);
        if (view == null) {
            throw BizException.of(ErrorCode.BOM_VIEW_NOT_WRITABLE,
                    "视图未定义：" + viewCode + "。视图是数据（md_view 表），插一行即新增视图");
        }
        if (!Boolean.TRUE.equals(view.getEnabled())) {
            throw BizException.of(ErrorCode.BOM_VIEW_NOT_WRITABLE, "视图已停用：" + viewCode);
        }
        if ("REFERENCE".equalsIgnoreCase(view.getViewRole())) {
            throw BizException.of(ErrorCode.BOM_VIEW_NOT_WRITABLE,
                    "视图 " + viewCode + " 是只读参考视图（view_role=REFERENCE），不能独立维护 BOM");
        }
        if (StringUtils.hasText(view.getCapabilityCode())
                && !capabilityService.isEffective(view.getCapabilityCode())) {
            throw BizException.of(ErrorCode.BOM_VIEW_NOT_WRITABLE,
                    "视图 " + viewCode + " 绑定的能力 " + view.getCapabilityCode() + " 未启用，视图不可用");
        }
        return view;
    }

    @Override
    public List<BomStructureVO> listByRevision(Long parentPartRevisionId) {
        long tenantId = TenantContext.get();
        List<BomStructure> list = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, tenantId)
                .eq(BomStructure::getParentPartRevisionId, parentPartRevisionId)
                .eq(BomStructure::getDeletedAt, 0L)
                .orderByAsc(BomStructure::getViewCode));
        return toVOs(list);
    }

    @Override
    public BomStructure find(Long parentPartRevisionId, String viewCode) {
        if (parentPartRevisionId == null || !StringUtils.hasText(viewCode)) {
            return null;
        }
        return structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getParentPartRevisionId, parentPartRevisionId)
                .eq(BomStructure::getViewCode, viewCode)
                .eq(BomStructure::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    /**
     * 变体查找。站点与产线都按 {@code '*'} 归一：
     * 调用方传空串 / null 都表示"未分站点 / 全产线通用"。
     */
    @Override
    public BomStructure findVariant(Long parentPartRevisionId, String viewCode,
                                    String siteCode, String lineCode) {
        if (parentPartRevisionId == null || !StringUtils.hasText(viewCode)) {
            return null;
        }
        return structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getParentPartRevisionId, parentPartRevisionId)
                .eq(BomStructure::getViewCode, viewCode)
                .eq(BomStructure::getSiteCode, normDim(siteCode))
                .eq(BomStructure::getLineCode, normDim(lineCode))
                .eq(BomStructure::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    /** 维度归一：空 ⇒ '*'。★ 唯一键依赖这个归一，散着写迟早有一处漏掉 */
    private static String normDim(String v) {
        return StringUtils.hasText(v) ? v.trim().toUpperCase() : "*";
    }

    @Override
    public PageResult<BomStructureVO> pageStructures(long current, long size, String keyword,
                                                     String viewCode, String stateCode) {
        long tenantId = TenantContext.get();

        // ---- 关键字 → 物料 → 大版本 ----
        // 为什么不能在 bom_structure 上直接 LIKE：结构表里没有编码，
        // 用户能输的只有父件编码/名称，两者隔着 part_revision 和 part 两张表。
        // 三跳都走索引（part 有 uk_part_no，part_revision 有 idx_pr_part），
        // 所以这里不做 JOIN，而是分三步取 id —— 比一条跨三表的 LIKE 更好读，
        // 也更容易在慢查询里看出是哪一跳慢。
        List<Long> revIds = null;
        if (StringUtils.hasText(keyword)) {
            List<Long> partIds = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                            .select(Part::getId)
                            .eq(Part::getTenantId, tenantId)
                            .eq(Part::getDeletedAt, 0L)
                            .and(q -> q.like(Part::getPartNumber, keyword)
                                    .or().like(Part::getName, keyword)))
                    .stream().map(Part::getId).toList();
            if (partIds.isEmpty()) {
                // ★ 必须显式返回空页，不能"没匹配到就不过滤" ——
                //   那会让搜不到任何物料时反而列出全库结构，是最典型的假阳性
                return PageResult.empty(current, size);
            }
            revIds = revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                            .select(PartRevision::getId)
                            .eq(PartRevision::getTenantId, tenantId)
                            .in(PartRevision::getPartId, partIds))
                    .stream().map(PartRevision::getId).toList();
            if (revIds.isEmpty()) {
                return PageResult.empty(current, size);
            }
        }

        LambdaQueryWrapper<BomStructure> wrapper = Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, tenantId)
                .eq(BomStructure::getDeletedAt, 0L)
                // 有 revIds 就一定非空（上面已经短路返回空的页），所以这里 in 是安全的
                .in(revIds != null, BomStructure::getParentPartRevisionId, revIds == null ? List.of() : revIds)
                // 没关键字时也要排除"父件已软删"的结构：删物料不级联删结构（doSoftDelete 的约定），
                // 不排除的话列表顶上是一排编码 / 名称全空、点不开的行（docs/20 坑 94）
                .apply(revIds == null,
                        "parent_part_revision_id IN (SELECT r.id FROM part_revision r JOIN part p ON p.id = r.part_id"
                                + " WHERE p.tenant_id = {0} AND p.deleted_at = 0)", tenantId)
                .eq(StringUtils.hasText(viewCode), BomStructure::getViewCode, viewCode)
                .eq(StringUtils.hasText(stateCode), BomStructure::getStateCode, stateCode)
                .orderByDesc(BomStructure::getUpdatedAt)
                .orderByDesc(BomStructure::getId);

        IPage<BomStructure> page = structureMapper.selectPage(Page.of(current, size), wrapper);
        return new PageResult<>(page.getTotal(), page.getPages(), page.getCurrent(), page.getSize(),
                toVOs(page.getRecords()));
    }

    // ------------------------------------------------------------------

    /** View of one structure with its live line count. */
    private BomStructureVO toVO(BomStructure s) {
        // 行数实时算：node_count 是"展开后的节点数"（含多级），
        // 与"本结构下的直接行数"不是一回事，用它显示行数会让人以为丢了数据
        Long lineCount = lineMapper.selectCount(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, s.getId())
                .eq(BomLine::getDeletedAt, 0L));
        List<BomSnapshot> snaps = snapshotMapper.selectList(Wrappers.<BomSnapshot>lambdaQuery()
                .eq(BomSnapshot::getStructureId, s.getId())
                .last("LIMIT 1"));
        PartRevision rev = lookup.revisionsByIds(List.of(s.getParentPartRevisionId()))
                .get(s.getParentPartRevisionId());
        Part part = rev == null ? null : lookup.partsByIds(List.of(rev.getPartId())).get(rev.getPartId());
        MdView view = lookup.viewOrNull(s.getViewCode());

        return new BomStructureVO(
                s.getId(), s.getParentPartRevisionId(),
                part == null ? null : part.getPartNumber(),
                part == null ? null : part.getName(),
                rev == null ? null : rev.getRevision(),
                s.getViewCode(),
                view == null ? s.getViewCode() : view.getName(),
                s.getStateCode(), s.getSource(), s.getSourceRef(),
                // 直接行数更贴近用户看到的"这个 BOM 有多少行"
                lineCount == null ? 0 : lineCount.intValue(),
                s.getMaxDepth(), s.getPublishedAt(), !snaps.isEmpty(),
                dimOrGeneric(s.getSiteCode()), dimOrGeneric(s.getLineCode()));
    }

    /** Same as {@code toVO} for a list, with batch lookups instead of queries per row. */
    private List<BomStructureVO> toVOs(List<BomStructure> list) {
        List<BomStructureVO> out = new ArrayList<>(list.size());
        if (list.isEmpty()) {
            return out;
        }
        // 批量补父件信息，避免逐个结构查版本与物料
        Map<Long, PartRevision> revs = lookup.revisionsByIds(
                list.stream().map(BomStructure::getParentPartRevisionId).toList());
        List<Long> partIds = revs.values().stream().map(PartRevision::getPartId).distinct().toList();
        Map<Long, Part> parts = lookup.partsByIds(partIds);
        Map<String, MdView> viewByCode = new LinkedHashMap<>();
        for (MdView v : lookup.listViews(false)) {
            viewByCode.put(v.getViewCode(), v);
        }
        // 行数一次分组查回，别在循环里查
        Map<Long, Integer> lineCounts = new LinkedHashMap<>();
        for (BomLine l : lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getDeletedAt, 0L)
                .in(BomLine::getStructureId, list.stream().map(BomStructure::getId).toList()))) {
            lineCounts.merge(l.getStructureId(), 1, Integer::sum);
        }
        Map<Long, Boolean> hasSnapshot = new LinkedHashMap<>();
        for (BomSnapshot s : snapshotMapper.selectList(Wrappers.<BomSnapshot>lambdaQuery()
                .in(BomSnapshot::getStructureId, list.stream().map(BomStructure::getId).toList()))) {
            hasSnapshot.put(s.getStructureId(), true);
        }

        for (BomStructure s : list) {
            PartRevision rev = revs.get(s.getParentPartRevisionId());
            Part p = rev == null ? null : parts.get(rev.getPartId());
            MdView v = viewByCode.get(s.getViewCode());
            out.add(new BomStructureVO(
                    s.getId(), s.getParentPartRevisionId(),
                    p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                    rev == null ? null : rev.getRevision(),
                    s.getViewCode(), v == null ? s.getViewCode() : v.getName(),
                    s.getStateCode(), s.getSource(), s.getSourceRef(),
                    lineCounts.getOrDefault(s.getId(), 0),
                    s.getMaxDepth(), s.getPublishedAt(), hasSnapshot.containsKey(s.getId()),
                    dimOrGeneric(s.getSiteCode()), dimOrGeneric(s.getLineCode())));
        }
        return out;
    }

    /** 站点 / 产线维度归一：空 ⇒ '*'（通用）。与 V1_63 的 DEFAULT 保持一致 */
    private static String dimOrGeneric(String v) {
        return StringUtils.hasText(v) ? v.trim().toUpperCase() : "*";
    }
}
