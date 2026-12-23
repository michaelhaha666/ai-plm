package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.MdProdSite;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.MbomVariantCmd;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.MdProdSiteMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.MbomVariantService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 多站点 / 多产线 MBOM 变体实现。
 *
 * <p><b>变体身份 = 父件版本 × 视图 × 站点 × 产线</b>，落在 {@code bom_structure} 的唯一键上，
 * 所以"一个版本能不能建第二个站点的 MBOM"这件事由数据库回答，不靠界面自觉。
 *
 * <p><b>为什么派生是"复制"而不是"建引用"</b>：制造 BOM 一旦下发车间，
 * 就不能被上游的无声改动带跑 —— 与 EBOM→PBOM 转换的结论一致。
 * 要追"这棵是从哪棵来的"，看 {@code source_ref}。
 */
@Slf4j
@Service
public class MbomVariantServiceImpl implements MbomVariantService {

    private static final String T_BOM = AclTargets.BOM;
    /** 通用维度保留值。★ 与 V1_63 的 DEFAULT '*' 一致 */
    private static final String GENERIC = "*";

    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final MdProdSiteMapper siteMapper;
    private final PlmLookupService lookup;
    private final AclService aclService;
    private final AuditService auditService;

    public MbomVariantServiceImpl(BomStructureMapper structureMapper,
                                  BomLineMapper lineMapper,
                                  MdProdSiteMapper siteMapper,
                                  PlmLookupService lookup,
                                  AclService aclService,
                                  AuditService auditService) {
        this.structureMapper = structureMapper;
        this.lineMapper = lineMapper;
        this.siteMapper = siteMapper;
        this.lookup = lookup;
        this.aclService = aclService;
        this.auditService = auditService;
    }

    // ==================================================================
    // 清单
    // ==================================================================

    @Override
    public List<VariantVO> list(Long partRevisionId, String viewCode) {
        aclService.requireDomainPerm(UserContext.get(), T_BOM, PermBits.READ);
        List<BomStructure> list = structureMapper.selectList(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getDeletedAt, 0L)
                .eq(partRevisionId != null, BomStructure::getParentPartRevisionId, partRevisionId)
                .eq(StringUtils.hasText(viewCode), BomStructure::getViewCode, viewCode)
                .orderByAsc(BomStructure::getViewCode)
                .orderByAsc(BomStructure::getSiteCode)
                .orderByAsc(BomStructure::getLineCode));
        return toVariantVos(list);
    }

    // ==================================================================
    // 派生
    // ==================================================================

    /**
     * 派生 = 把源结构的行复制一份到新身份上，**之后两者各自独立演化**。
     *
     * <p>★ 刻意不建"引用源结构"的活指针：源 EBOM 改了，已下发的站点 MBOM 不能跟着变。
     *   要同步是**再派生一次并评审**，不是让它自动漂移。
     */
    @Override
    @Transactional
    public Long derive(MbomVariantCmd.Derive cmd) {
        aclService.requireDomainPerm(UserContext.get(), T_BOM, PermBits.CREATE);
        if (cmd == null || cmd.partRevisionId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定父件大版本（partRevisionId）");
        }
        PartRevision rev = lookup.requireRevision(cmd.partRevisionId());
        if (!"RELEASED".equalsIgnoreCase(rev.getStateCode())) {
            throw BizException.of(ErrorCode.BOM_PARENT_NOT_RELEASED,
                    "父件版本 " + rev.getRevision() + " 当前状态为 " + rev.getStateCode()
                            + "，只有已发布的版本才能派生 MBOM 变体");
        }

        String view = StringUtils.hasText(cmd.viewCode()) ? cmd.viewCode().trim().toUpperCase() : "MANUFACTURE";
        String site = normDim(cmd.siteCode());
        String line = normDim(cmd.lineCode());

        BomStructure dup = findOne(rev.getId(), view, site, line);
        if (dup != null) {
            throw BizException.of(ErrorCode.MBOM_VARIANT_DUPLICATED,
                    "已存在 " + view + " / " + site + " / " + line + " 的 MBOM 变体（id=" + dup.getId() + "）");
        }

        BomStructure src = cmd.sourceStructureId() == null ? null : structureMapper.selectById(cmd.sourceStructureId());
        if (src == null) {
            throw BizException.of(ErrorCode.MBOM_VARIANT_SOURCE_REQUIRED, "源结构 id=" + cmd.sourceStructureId());
        }

        BomStructure s = new BomStructure();
        s.setId(IdWorker.getId());
        s.setTenantId(TenantContext.get());
        s.setParentPartRevisionId(rev.getId());
        s.setViewCode(view);
        s.setSiteCode(site);
        s.setLineCode(line);
        s.setStateCode("INWORK");
        s.setSource("DERIVE");
        s.setSourceRef(StringUtils.hasText(cmd.sourceRef()) ? cmd.sourceRef() : String.valueOf(src.getId()));
        s.setNodeCount(0);
        s.setMaxDepth(0);
        s.setDeletedAt(0L);
        s.setCreatedBy(UserContext.get());
        s.setUpdatedBy(UserContext.get());
        structureMapper.insert(s);

        List<BomLine> srcLines = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getStructureId, src.getId())
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getSortOrder));
        for (BomLine l : srcLines) {
            BomLine n = new BomLine();
            n.setId(IdWorker.getId());
            n.setTenantId(s.getTenantId());
            n.setStructureId(s.getId());
            n.setLineNumber(l.getLineNumber());
            n.setChildPartId(l.getChildPartId());
            n.setChildRevisionId(l.getChildRevisionId());
            n.setResolvedRevisionId(l.getResolvedRevisionId());
            n.setQuantity(l.getQuantity());
            n.setUnit(l.getUnit());
            n.setFindNumber(l.getFindNumber());
            n.setReferenceDesignatorType(l.getReferenceDesignatorType());
            n.setOptional(l.getOptional());
            n.setPhantom(l.getPhantom());
            n.setSortOrder(l.getSortOrder());
            n.setRemark(l.getRemark());
            n.setUnitCost(l.getUnitCost());
            n.setDeletedAt(0L);
            n.setCreatedBy(UserContext.get());
            n.setUpdatedBy(UserContext.get());
            lineMapper.insert(n);
        }

        auditService.human("MBOM_VARIANT_DERIVE", T_BOM, s.getId(), s.getViewCode(),
                    kv("part", String.valueOf(rev.getPartId()), "revision", rev.getRevision(),
                            "view", view, "site", site, "line", line,
                            "sourceStructureId", String.valueOf(src.getId()),
                            "copiedLines", String.valueOf(srcLines.size())));
        return s.getId();
    }

    // ==================================================================
    // 解析
    // ==================================================================

    /**
     * 三级回退：产线级 → 站点级 → 通用。
     *
     * <p>★ 返回 {@code matched} 与 {@code reason} 是有意的：
     *   运维问"为什么这条线拿到的是通用 BOM"时，没有这一格就只能去猜。
     *   与访问策略的 {@code source} 字段是同一个用意。
     */
    @Override
    public ResolveVO resolve(Long partRevisionId, String viewCode, String siteCode, String lineCode) {
        aclService.requireDomainPerm(UserContext.get(), T_BOM, PermBits.READ);
        if (partRevisionId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定父件大版本（partRevisionId）");
        }
        String view = StringUtils.hasText(viewCode) ? viewCode.trim().toUpperCase() : "MANUFACTURE";
        String site = normDim(siteCode);
        String line = normDim(lineCode);

        if (!GENERIC.equals(line)) {
            BomStructure hit = findOne(partRevisionId, view, site, line);
            if (hit != null) {
                return new ResolveVO(hit.getId(), "LINE", "命中产线级变体", site, line);
            }
        }
        if (!GENERIC.equals(site)) {
            BomStructure hit = findOne(partRevisionId, view, site, GENERIC);
            if (hit != null) {
                return new ResolveVO(hit.getId(), "SITE", "无产线级变体，回退到站点级", site, GENERIC);
            }
        }
        BomStructure hit = findOne(partRevisionId, view, GENERIC, GENERIC);
        if (hit != null) {
            return new ResolveVO(hit.getId(), "GENERIC", "无站点级变体，回退到通用 MBOM", GENERIC, GENERIC);
        }
        return new ResolveVO(null, "NONE", "该父件版本没有任何 MANUFACTURE 视图的 MBOM", site, line);
    }

    // ==================================================================
    // 差异
    // ==================================================================

    /**
     * 两个变体按<b>物料</b>聚合比较。
     *
     * <p>为什么不按行号逐行比：两个变体的行号体系各自独立编号，
     *   一个变体多一道工序，行号就整体错开。严格按行号比会把"插了一道工序"
     *   报成"删了 30 行又加了 30 行"，于是每次对比都是一屏红色，
     *   人就再也不看它了 —— 这比没有 diff 更糟。行号保留下来只作定位线索。
     */
    @Override
    public VariantDiffVO compare(Long fromStructureId, Long toStructureId) {
        aclService.requireDomainPerm(UserContext.get(), T_BOM, PermBits.READ);
        BomStructure from = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getId, fromStructureId)
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getDeletedAt, 0L));
        BomStructure to = structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getId, toStructureId)
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getDeletedAt, 0L));
        if (from == null) {
            throw BizException.of(ErrorCode.MBOM_VARIANT_NOT_FOUND, "from=" + fromStructureId);
        }
        if (to == null) {
            throw BizException.of(ErrorCode.MBOM_VARIANT_NOT_FOUND, "to=" + toStructureId);
        }

        Map<Long, Agg> left = aggregateOf(from.getId());
        Map<Long, Agg> right = aggregateOf(to.getId());

        List<VariantDiffVO.RowVO> rows = new ArrayList<>();
        int missing = 0, extra = 0, changed = 0;
        for (Map.Entry<Long, Agg> e : left.entrySet()) {
            Agg r = right.get(e.getKey());
            if (r == null) {
                missing++;
                rows.add(row("MISSING", e.getValue(), null));
            } else if (e.getValue().qty.compareTo(r.qty) != 0) {
                changed++;
                rows.add(row("QTY_CHANGED", e.getValue(), r));
            }
        }
        for (Map.Entry<Long, Agg> e : right.entrySet()) {
            if (!left.containsKey(e.getKey())) {
                extra++;
                rows.add(row("EXTRA", null, e.getValue()));
            }
        }
        // 先按差异类型（缺失 → 多出 → 量变），再按编码：评审时最该先看的是"少了什么"
        rows.sort(Comparator.comparing((VariantDiffVO.RowVO r) -> kindRank(r.kind()))
                .thenComparing(r -> r.partNumber() == null ? "" : r.partNumber()));

        return new VariantDiffVO(
                from.getId(), to.getId(),
                keyOf(from), keyOf(to),
                left.size(), right.size(),
                missing, extra, changed, rows);
    }

    // ==================================================================
    // 站点主数据
    // ==================================================================

    @Override
    public List<SiteVO> sites(boolean onlyEnabled) {
        aclService.requireDomainPerm(UserContext.get(), T_BOM, PermBits.READ);
        List<MdProdSite> list = siteMapper.selectList(Wrappers.<MdProdSite>lambdaQuery()
                .eq(MdProdSite::getTenantId, TenantContext.get())
                .eq(MdProdSite::getDeletedAt, 0L)
                .eq(onlyEnabled, MdProdSite::getEnabled, 1)
                .orderByAsc(MdProdSite::getKind)
                .orderByAsc(MdProdSite::getSortOrder)
                .orderByAsc(MdProdSite::getSiteCode));
        return list.stream()
                .map(s -> new SiteVO(s.getId(), s.getSiteCode(), s.getSiteName(), s.getKind(),
                        s.getParentCode(), s.getEnabled(), s.getSortOrder()))
                .toList();
    }

    // ==================================================================
    // 内部
    // ==================================================================

    /** Converts variants with batch lookups of parts and revisions. */
    private List<VariantVO> toVariantVos(List<BomStructure> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<Long> revIds = new LinkedHashSet<>();
        list.forEach(s -> revIds.add(s.getParentPartRevisionId()));
        Map<Long, PartRevision> revs = lookup.revisionsByIds(new ArrayList<>(revIds));
        Set<Long> partIds = new LinkedHashSet<>();
        revs.values().forEach(r -> partIds.add(r.getPartId()));
        Map<Long, Part> parts = lookup.partsByIds(new ArrayList<>(partIds));

        List<VariantVO> out = new ArrayList<>();
        for (BomStructure s : list) {
            PartRevision rev = revs.get(s.getParentPartRevisionId());
            Part p = rev == null ? null : parts.get(rev.getPartId());
            Long lineCount = lineMapper.selectCount(Wrappers.<BomLine>lambdaQuery()
                    .eq(BomLine::getStructureId, s.getId())
                    .eq(BomLine::getDeletedAt, 0L));
            String site = dimOrGeneric(s.getSiteCode());
            String line = dimOrGeneric(s.getLineCode());
            out.add(new VariantVO(
                    s.getId(),
                    p == null ? null : p.getPartNumber(),
                    p == null ? null : p.getName(),
                    rev == null ? null : rev.getRevision(),
                    s.getViewCode(),
                    viewNameOf(s.getViewCode()),
                    site,
                    line,
                    site + " / " + line,
                    s.getStateCode(),
                    lineCount == null ? 0 : lineCount.intValue(),
                    GENERIC.equals(site) && GENERIC.equals(line)));
        }
        return out;
    }

    /** 结构 → 物料聚合（同一物料出现多次时累加用量；行号留作定位线索） */
    private Map<Long, Agg> aggregateOf(Long structureId) {
        List<BomLine> lines = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getTenantId, TenantContext.get())
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getSortOrder));
        Map<Long, Agg> acc = new LinkedHashMap<>();
        for (BomLine l : lines) {
            Agg a = acc.computeIfAbsent(l.getChildPartId(), k -> new Agg());
            a.qty = a.qty.add(l.getQuantity() == null ? BigDecimal.ZERO : l.getQuantity());
            a.unit = l.getUnit();
            if (l.getLineNumber() != null) {
                a.lineNumbers.add(String.valueOf(l.getLineNumber()));
            }
        }
        if (!acc.isEmpty()) {
            Map<Long, Part> parts = lookup.partsByIds(new ArrayList<>(acc.keySet()));
            acc.forEach((k, a) -> {
                Part p = parts.get(k);
                a.partNumber = p == null ? null : p.getPartNumber();
                a.partName = p == null ? null : p.getName();
            });
        }
        return acc;
    }

    private static VariantDiffVO.RowVO row(String kind, Agg left, Agg right) {
        Agg base = left != null ? left : right;
        return new VariantDiffVO.RowVO(
                kind,
                base == null ? null : base.partNumber,
                base == null ? null : base.partName,
                left == null ? null : String.join(",", left.lineNumbers),
                right == null ? null : String.join(",", right.lineNumbers),
                left == null ? null : left.qty,
                right == null ? null : right.qty,
                noteOf(kind));
    }

    private static String noteOf(String kind) {
        return switch (kind) {
            case "MISSING" -> "左侧变体有、右侧没有 —— 该站点不投此料";
            case "EXTRA" -> "右侧变体多出来 —— 该站点额外投料";
            case "QTY_CHANGED" -> "两侧用量不同 —— 按站点差异化定额";
            default -> "—";
        };
    }

    /** 变体身份串，如 {@code SH / *}。用于列表展示与"这两棵是不是同一个变体"的核对 */
    private static String keyOf(BomStructure s) {
        return dimOrGeneric(s.getSiteCode()) + " / " + dimOrGeneric(s.getLineCode());
    }

    private static int kindRank(String kind) {
        return switch (kind) {
            case "MISSING" -> 0;
            case "EXTRA" -> 1;
            case "QTY_CHANGED" -> 2;
            default -> 3;
        };
    }

    private BomStructure findOne(Long partRevisionId, String viewCode, String siteCode, String lineCode) {
        return structureMapper.selectOne(Wrappers.<BomStructure>lambdaQuery()
                .eq(BomStructure::getTenantId, TenantContext.get())
                .eq(BomStructure::getParentPartRevisionId, partRevisionId)
                .eq(BomStructure::getViewCode, viewCode)
                .eq(BomStructure::getSiteCode, siteCode)
                .eq(BomStructure::getLineCode, lineCode)
                .eq(BomStructure::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    private String viewNameOf(String viewCode) {
        var v = lookup.viewOrNull(viewCode);
        return v == null ? viewCode : v.getName();
    }

    /**
     * 维度归一：空 ⇒ '*'。
     *
     * <p>★ 三处写、三处读（bom_structure 两列 + process_route 一列）都走它 ——
     *   散着写迟早有一处漏掉，而漏掉的表现是"同一条主线被建了两次且不报错"。
     */
    private static String normDim(String v) {
        return StringUtils.hasText(v) ? v.trim().toUpperCase() : GENERIC;
    }

    private static String dimOrGeneric(String v) {
        return normDim(v);
    }

    /** 聚合中间量 */
    private static final class Agg {
        String partNumber;
        String partName;
        String unit;
        BigDecimal qty = BigDecimal.ZERO;
        final List<String> lineNumbers = new ArrayList<>();
    }
}
