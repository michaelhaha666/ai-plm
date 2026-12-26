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
import com.aiplm.plm.core.domain.MdView;
import com.aiplm.plm.core.domain.MdViewTransition;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.TransformResultVO;
import com.aiplm.plm.core.dto.TransformViewCmd;
import com.aiplm.plm.core.dto.ViewTransitionVO;
import com.aiplm.plm.core.dto.ViewVO;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.MdViewMapper;
import com.aiplm.plm.core.mapper.MdViewTransitionMapper;
import com.aiplm.plm.core.service.BomFingerprintService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.BomViewService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/** BOM views and the rule-driven conversion between them. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomViewServiceImpl implements BomViewService {

    private final MdViewMapper viewMapper;
    private final MdViewTransitionMapper transitionMapper;
    private final BomStructureMapper structureMapper;
    private final BomLineMapper lineMapper;
    private final PlmLookupService lookup;
    private final BomStructureService structureService;
    private final BomTreeService treeService;
    private final BomFingerprintService fingerprintService;
    private final CapabilityService capabilityService;
    private final ObjectMapper objectMapper;
    private final AclService aclService;
    private final AuditService auditService;

    @Override
    public List<ViewVO> listViews() {
        return toVOs(lookup.listViews(false));
    }

    @Override
    public List<ViewVO> listAvailableViews() {
        return toVOs(lookup.listViews(true));
    }

    /** Adds availability and the reason why a view cannot be used. */
    private List<ViewVO> toVOs(List<MdView> views) {
        Set<String> caps = capabilityService.effectiveCodes();
        List<ViewVO> out = new ArrayList<>(views.size());
        for (MdView v : views) {
            boolean capOk = !StringUtils.hasText(v.getCapabilityCode())
                    || caps.contains(v.getCapabilityCode().trim());
            boolean enabled = Boolean.TRUE.equals(v.getEnabled());
            boolean available = enabled && capOk;
            String reason = null;
            if (!enabled) {
                reason = "视图已停用（md_view.enabled=0）";
            } else if (!capOk) {
                reason = "绑定的能力 " + v.getCapabilityCode() + " 未启用";
            }
            out.add(new ViewVO(
                    v.getId(), v.getViewCode(), v.getName(), v.getViewRole(), v.getIsPrimary(),
                    v.getCodePrefix(), v.getCapabilityCode(), enabled, available, reason,
                    v.getConfigJson(), v.getDescription(), v.getSortOrder()));
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ViewVO setViewEnabled(Long viewId, boolean enabled) {
        try (var scope = auditService.scope()) {
            ViewVO r = doSetViewEnabled(viewId, enabled);
            auditService.human("VIEW_ENABLE", AclTargets.SYS, viewId, r.viewCode(), kv("enabled", enabled));
            return r;
        }
    }

    private ViewVO doSetViewEnabled(Long viewId, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        MdView v = viewMapper.selectOne(Wrappers.<MdView>lambdaQuery()
                .eq(MdView::getId, viewId)
                .eq(MdView::getTenantId, TenantContext.get())
                .eq(MdView::getDeletedAt, 0L));
        if (v == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "视图不存在：" + viewId);
        }
        MdView patch = new MdView();
        patch.setId(viewId);
        patch.setEnabled(enabled);
        viewMapper.updateById(patch);
        return toVOs(List.of(v)).get(0);
    }

    @Override
    public List<ViewTransitionVO> listTransitions(String fromViewCode) {
        List<MdViewTransition> rows = transitionMapper.selectList(Wrappers.<MdViewTransition>lambdaQuery()
                .eq(MdViewTransition::getTenantId, TenantContext.get())
                .eq(MdViewTransition::getEnabled, Boolean.TRUE)
                .eq(StringUtils.hasText(fromViewCode), MdViewTransition::getFromViewCode, fromViewCode)
                .orderByAsc(MdViewTransition::getSortOrder));
        Map<String, MdView> views = new LinkedHashMap<>();
        for (MdView v : lookup.listViews(false)) {
            views.put(v.getViewCode(), v);
        }
        List<ViewTransitionVO> out = new ArrayList<>(rows.size());
        for (MdViewTransition t : rows) {
            MdView from = views.get(t.getFromViewCode());
            MdView to = views.get(t.getToViewCode());
            out.add(new ViewTransitionVO(
                    t.getId(), t.getFromViewCode(), from == null ? null : from.getName(),
                    t.getToViewCode(), to == null ? null : to.getName(),
                    t.getConditionStatus(), t.getConditionViewLatest(), t.getTransformPolicy(),
                    t.getAutoCreate(), t.getCopyRulesJson(), summarizeRules(t.getCopyRulesJson()),
                    t.getEnabled(), t.getSortOrder()));
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TransformResultVO transform(TransformViewCmd cmd) {
        try (var scope = auditService.scope()) {
            TransformResultVO r = doTransform(cmd);
            // dryRun 只是预演，不落库，不算操作
            if (!Boolean.TRUE.equals(r.dryRun())) {
                auditService.human("TRANSFORM", AclTargets.BOM, r.toStructureId(), null,
                        kv("from", r.fromStructureId(), "fromView", r.fromViewCode(), "toView", r.toViewCode(),
                                "copiedLines", r.copiedLines(), "overwritten", r.overwritten()));
            }
            return r;
        }
    }

    /**
     * Derives a BOM of another view, such as engineering to manufacturing, by applying the
     * transition rules. A dry run returns the same result without writing.
     */
    private TransformResultVO doTransform(TransformViewCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        long tenantId = TenantContext.get();
        boolean dryRun = Boolean.TRUE.equals(cmd.dryRun());
        boolean overwrite = Boolean.TRUE.equals(cmd.overwrite());

        BomStructure from = structureService.require(cmd.fromStructureId());
        if (!StringUtils.hasText(cmd.toViewCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "目标视图不能为空");
        }
        if (from.getViewCode().equalsIgnoreCase(cmd.toViewCode())) {
            throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                    "源视图与目标视图相同（" + from.getViewCode() + "），无需转换");
        }

        // ---- 规则来自数据，不接受调用方指定 ----
        MdViewTransition transition = transitionMapper.selectOne(Wrappers.<MdViewTransition>lambdaQuery()
                .eq(MdViewTransition::getTenantId, tenantId)
                .eq(MdViewTransition::getFromViewCode, from.getViewCode())
                .eq(MdViewTransition::getToViewCode, cmd.toViewCode())
                .eq(MdViewTransition::getEnabled, Boolean.TRUE)
                .last("LIMIT 1"));
        if (transition == null) {
            throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                    "没有配置 " + from.getViewCode() + " → " + cmd.toViewCode()
                            + " 的转换规则（md_view_transition）。视图之间不能随意互转");
        }

        // ---- 前置条件 ----
        List<String> warnings = new ArrayList<>();
        if (StringUtils.hasText(transition.getConditionStatus())
                && !transition.getConditionStatus().equalsIgnoreCase(from.getStateCode())) {
            throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                    "该转换要求源 BOM 处于 " + transition.getConditionStatus()
                            + " 状态，当前是 " + from.getStateCode());
        }
        if (Boolean.TRUE.equals(transition.getConditionViewLatest())) {
            PartRevision rev = lookup.requireRevision(from.getParentPartRevisionId());
            if (!Boolean.TRUE.equals(rev.getLatest())) {
                throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                        "该转换只允许对最新大版本做。当前父件大版本 " + rev.getRevision() + " 已不是最新");
            }
        }

        MdView toView = lookup.viewOrNull(cmd.toViewCode());
        if (toView == null || !Boolean.TRUE.equals(toView.getEnabled())) {
            throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED, "目标视图不可用：" + cmd.toViewCode());
        }
        if ("REFERENCE".equalsIgnoreCase(toView.getViewRole())) {
            throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                    "目标视图 " + cmd.toViewCode() + " 是只读参考视图，不能作为转换目标");
        }

        // ---- 目标结构头 ----
        BomStructure target = structureService.find(from.getParentPartRevisionId(), cmd.toViewCode());
        boolean targetCreated = false;
        if (target == null) {
            if (!Boolean.TRUE.equals(transition.getAutoCreate())) {
                throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                        "目标视图 " + cmd.toViewCode() + " 下还没有 BOM，且该转换规则不允许自动创建"
                                + "（md_view_transition.auto_create=0）。请先手工创建目标视图的 BOM");
            }
            if (!dryRun) {
                target = new BomStructure();
                target.setTenantId(tenantId);
                target.setParentPartRevisionId(from.getParentPartRevisionId());
                target.setViewCode(cmd.toViewCode());
                target.setStateCode("INWORK");
                target.setSource("COPY_FROM");
                target.setSourceRef(String.valueOf(from.getId()));
                target.setNodeCount(0);
                target.setMaxDepth(0);
                target.setDeletedAt(0L);
                target.setCreatedBy(UserContext.get());
                target.setUpdatedBy(UserContext.get());
                structureMapper.insert(target);
            }
            targetCreated = true;
        } else {
            if ("RELEASED".equalsIgnoreCase(target.getStateCode())) {
                throw BizException.of(ErrorCode.BOM_STRUCTURE_RELEASED,
                        "目标视图的 BOM 已发布，不能覆盖。请先撤销发布");
            }
            Long existingLines = lineMapper.selectCount(Wrappers.<BomLine>lambdaQuery()
                    .eq(BomLine::getStructureId, target.getId())
                    .eq(BomLine::getDeletedAt, 0L));
            if (existingLines != null && existingLines > 0 && !overwrite) {
                throw BizException.of(ErrorCode.CONFLICT,
                        "目标视图 BOM 已有 " + existingLines + " 行。覆盖会丢掉人工改过的内容，"
                                + "如确认请传 overwrite=true；或先手工清空目标 BOM");
            }
            warnings.add("目标视图原有 " + (existingLines == null ? 0 : existingLines) + " 行，本次按 overwrite 重建");
        }

        // ---- 读源行 ----
        List<BomLine> sourceLines = lineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, from.getId())
                .eq(BomLine::getTenantId, tenantId)
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getSortOrder)
                .orderByAsc(BomLine::getLineNumber));

        Map<Long, Part> parts = lookup.partsByIds(sourceLines.stream().map(BomLine::getChildPartId).toList());
        Rules rules = Rules.parse(transition.getCopyRulesJson(), objectMapper);

        String policy = transition.getTransformPolicy() == null ? "COPY_BOM" : transition.getTransformPolicy();
        List<BomLine> keep = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        for (BomLine l : sourceLines) {
            Part child = parts.get(l.getChildPartId());
            String excludedBy = rules.exclusionReason(child, l.getPhantom());
            if (excludedBy != null) {
                excluded.add("第 " + l.getLineNumber() + " 行（"
                        + (child == null ? "物料#" + l.getChildPartId() : child.getPartNumber()) + "）：" + excludedBy);
                continue;
            }
            if (Boolean.TRUE.equals(rules.requireChildReleased) && l.getResolvedRevisionId() != null) {
                PartRevision cr = lookup.revisionsByIds(List.of(l.getResolvedRevisionId()))
                        .get(l.getResolvedRevisionId());
                if (cr != null && !"RELEASED".equalsIgnoreCase(cr.getStateCode())) {
                    excluded.add("第 " + l.getLineNumber() + " 行（"
                            + (child == null ? "物料#" + l.getChildPartId() : child.getPartNumber())
                            + "）：子件大版本 " + cr.getRevision() + " 尚未发布（规则 requireChildReleased=true）");
                    continue;
                }
            }
            keep.add(l);
        }
        if (Boolean.TRUE.equals(rules.skipSubAssemblies)) {
            warnings.add("规则 skipSubAssemblies=true：本结构下的子装配不再向下展开"
                    + "（本步只复制直接子件；展开层的取舍由读取侧的深度参数决定）");
        }
        if (Boolean.TRUE.equals(rules.markAsSpare)) {
            warnings.add("规则 markAsSpare=true：行备注加 [备件] 标记。备件域字段（备件分类/推荐库存）"
                    + "属 P4 备件域，本阶段只做可见标记");
        }
        if ("MANUAL".equals(policy)) {
            warnings.add("该转换策略是 MANUAL：目标视图应由人工搭建（或由外部系统导入），"
                    + "系统只负责建出空结构，不复制行");
        }

        // ---- 先把目标行拼出来（先拼后写：dryRun 要拿到同样的结果，不能走另一条路） ----
        List<BomLine> prepared = new ArrayList<>();
        if (!"MANUAL".equals(policy)) {
            int order = 0;
            int lineNo = 0;
            for (BomLine src : keep) {
                order += 10;
                lineNo += 10;
                BomLine dst = new BomLine();
                dst.setTenantId(tenantId);
                dst.setStructureId(target == null ? null : target.getId());
                dst.setLineNumber(rules.lineNumberOf(toView, String.valueOf(lineNo)));
                dst.setChildPartId(src.getChildPartId());
                dst.setChildRevisionId(src.getChildRevisionId());
                dst.setResolvedRevisionId(src.getResolvedRevisionId());
                // mapFields 没列的字段取默认值 —— 见 Rules 类注释
                dst.setQuantity(rules.copy("quantity") ? src.getQuantity() : BigDecimal.ONE);
                dst.setUnit(rules.copy("unit") ? src.getUnit() : null);
                // 位号/位号类型**始终复制**：它们是"这个元件在装配里的身份"，
                // 不是视图相关的属性。制造视图看不到位号会导致装配现场无法对图
                dst.setFindNumber(src.getFindNumber());
                dst.setReferenceDesignatorType(src.getReferenceDesignatorType());
                dst.setOptional(rules.copy("optional") && Boolean.TRUE.equals(src.getOptional()));
                dst.setPhantom(rules.copy("phantom") && Boolean.TRUE.equals(src.getPhantom()));
                dst.setSortOrder(order);
                dst.setRemark(rules.markRemark(src.getRemark()));
                dst.setUnitCost(rules.copy("unitCost") ? src.getUnitCost() : null);
                dst.setDeletedAt(0L);
                dst.setCreatedBy(UserContext.get());
                dst.setUpdatedBy(UserContext.get());
                prepared.add(dst);
            }
        }

        // ---- DERIVE_BOM 的独立分支：派生 ≠ 复制 ----
        List<BomLine> emit = "DERIVE_BOM".equals(policy) ? consolidateByPart(prepared, warnings) : prepared;
        // 合并会让 10/20/30 出现空号，落库前按最终要写的行重新编号
        int o = 0;
        int n = 0;
        for (BomLine dst : emit) {
            o += 10;
            n += 10;
            dst.setSortOrder(o);
            dst.setLineNumber(rules.lineNumberOf(toView, String.valueOf(n)));
        }

        TransformResultVO result = new TransformResultVO(
                from.getId(), from.getViewCode(), cmd.toViewCode(), policy,
                target == null ? null : target.getId(), targetCreated, overwrite,
                emit.size(), excluded.size(),
                excluded, warnings, dryRun);

        if (dryRun) {
            return result;
        }
        // dryRun 之外的分支：target 一定非空（上面已建），但编译器不知道，显式兜一下
        if (target == null) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "目标结构未能创建");
        }

        // ---- 重建目标行 ----
        long now = System.currentTimeMillis();
        // 一条 UPDATE 软删全部旧行。逐行 updateById 在 3000 行的目标视图上就是 3000 次往返，
        // 而这个动作每次转换都会走一遍
        lineMapper.update(null, Wrappers.<BomLine>lambdaUpdate()
                .eq(BomLine::getStructureId, target.getId())
                .eq(BomLine::getDeletedAt, 0L)
                .set(BomLine::getDeletedAt, now)
                .set(BomLine::getUpdatedBy, UserContext.get()));

        for (BomLine dst : emit) {
            dst.setStructureId(target.getId());
            lineMapper.insert(dst);
        }

        // 目标结构的行是整批重写的 —— 这个动作在内容上与「手改一行」没有区别：
        // 祖先结构的指纹必须一并作废，否则覆盖转换之后父件的旧快照还被当成新鲜。
        // 自己的指纹由随后的 refreshCounters 重算回来，顺序不能倒。
        fingerprintService.markDirty(target.getId());
        treeService.refreshCounters(target.getId());
        log.info("视图转换 {} → {}：生成 {} 行，剔除 {} 行（策略 {}）",
                from.getViewCode(), cmd.toViewCode(), emit.size(), excluded.size(), policy);
        return result;
    }

    /**
     * DERIVE_BOM 的派生动作：同一子件（同单位）出现多行时合并为一行、数量累加。
     *
     * <p><b>这是"派生"与"复制"唯一可判别、也唯一需要判别的差异。</b>
     * 设计视图里同一颗螺钉可能出现在 5 个工位上（5 行、每行 1 个），
     * 制造视图要回答的是"这颗螺钉一共领几个"—— 复制过去留 5 行，
     * 现场按行领料就会领五次，而系统里每一行看起来都"没错"。
     */
    private List<BomLine> consolidateByPart(List<BomLine> prepared, List<String> warnings) {
        Map<String, BomLine> merged = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        for (BomLine l : prepared) {
            String unit = l.getUnit() == null ? "" : l.getUnit();
            String key = l.getChildPartId() + "|" + unit;
            BomLine exist = merged.get(key);
            if (exist == null) {
                merged.put(key, l);
                continue;
            }
            exist.setQuantity(qty(exist).add(qty(l)));
            skipped.add(l.getLineNumber());
            mergeText(exist, l);
        }
        if (!skipped.isEmpty()) {
            warnings.add("DERIVE_BOM 派生：同子件同单位的行已合并（合并进前面那一行的行号 "
                    + String.join("、", skipped) + "），数量累加。合并是单向的 —— "
                    + "重新执行转换会先清空目标视图再生成，不会越转越多");
        }
        return new ArrayList<>(merged.values());
    }

    private BigDecimal qty(BomLine l) {
        return l.getQuantity() == null ? BigDecimal.ONE : l.getQuantity();
    }

    /** 合并文本字段：有值的一方胜出，两边都有则拼起来（位号、备注丢了会造成"装配时找不着件"） */
    private void mergeText(BomLine dst, BomLine src) {
        if (org.springframework.util.StringUtils.hasText(src.getFindNumber())) {
            dst.setFindNumber(dst.getFindNumber() == null || dst.getFindNumber().isBlank()
                    ? src.getFindNumber()
                    : dst.getFindNumber() + "," + src.getFindNumber());
        }
        if (org.springframework.util.StringUtils.hasText(src.getRemark())) {
            dst.setRemark(dst.getRemark() == null || dst.getRemark().isBlank()
                    ? src.getRemark()
                    : dst.getRemark() + " / " + src.getRemark());
        }
    }

    // ------------------------------------------------------------------

    /** Describes the rule JSON in readable text for the confirmation dialog. */
    private String summarizeRules(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        Rules r = Rules.parse(json, objectMapper);
        List<String> parts = new ArrayList<>();
        if (!r.excludeSourceType.isEmpty()) {
            parts.add("剔除制造来源 " + r.excludeSourceType);
        }
        if (r.requireChildReleased != null && r.requireChildReleased) {
            parts.add("要求子件大版本已发布");
        }
        if (r.copyFields.isEmpty()) {
            parts.add("特殊字段不复制，默认 quantity=1");
        } else {
            parts.add("复制字段 " + r.copyFields);
        }
        if (r.renameLineByPrefix != null && r.renameLineByPrefix) {
            parts.add("行号加视图前缀");
        }
        if (r.skipSubAssemblies != null && r.skipSubAssemblies) {
            parts.add("不展开子装配");
        }
        if (r.markAsSpare != null && r.markAsSpare) {
            parts.add("标记为备件");
        }
        if (StringUtils.hasText(r.note)) {
            parts.add("说明：" + r.note);
        }
        return String.join("；", parts);
    }

    /**
     * 派生规则的解释器。
     *
     * <p><b>字段复制语义</b>：{@code mapFields} 列出的字段从源行复制，
     * 未列出的取默认值（quantity=1、unit 取子件主数据的单位、optional/phantom=false）。
     * <b>例外</b>：{@code findNumber} 与 {@code referenceDesignatorType} <b>始终复制</b>——
     * 它们描述的是"这个元件在装配里的身份"（位号），不是视图相关属性。
     * 制造现场看不到位号就无法对图装配。把这条写死在解释器里而不是放进种子数据，
     * 是因为"位号要不要随视图变"根本不是一个合理的问题。
     */
    static final class Rules {
        final List<String> excludeSourceType = new ArrayList<>();
        final List<String> includeSourceType = new ArrayList<>();
        final Set<String> copyFields = new LinkedHashSet<>();
        Boolean requireChildReleased;
        Boolean renameLineByPrefix;
        Boolean skipSubAssemblies;
        Boolean markAsSpare;
        String note;

        static Rules parse(String json, ObjectMapper om) {
            Rules r = new Rules();
            if (!StringUtils.hasText(json)) {
                return r;
            }
            try {
                JsonNode n = om.readTree(json);
                readArray(n, "excludeSourceType", r.excludeSourceType);
                readArray(n, "includeSourceType", r.includeSourceType);
                List<String> mapped = new ArrayList<>();
                readArray(n, "mapFields", mapped);
                r.copyFields.addAll(mapped);
                if (n.hasNonNull("requireChildReleased")) {
                    r.requireChildReleased = n.get("requireChildReleased").asBoolean();
                }
                if (n.hasNonNull("renameLineByPrefix")) {
                    r.renameLineByPrefix = n.get("renameLineByPrefix").asBoolean();
                }
                if (n.hasNonNull("skipSubAssemblies")) {
                    r.skipSubAssemblies = n.get("skipSubAssemblies").asBoolean();
                }
                if (n.hasNonNull("markAsSpare")) {
                    r.markAsSpare = n.get("markAsSpare").asBoolean();
                }
                if (n.hasNonNull("note")) {
                    r.note = n.get("note").asText();
                }
            } catch (Exception e) {
                // 规则 JSON 坏了不要静默按"没有规则"处理 —— 那会把所有行都复制过去，
                // 用户看到的是"制造 BOM 里出现了虚拟件"，完全联想不到是 JSON 写坏了
                throw BizException.of(ErrorCode.BOM_VIEW_TRANSITION_DENIED,
                        "视图转换规则（copy_rules_json）不是合法 JSON：" + e.getMessage());
            }
            return r;
        }

        private static void readArray(JsonNode n, String field, List<String> out) {
            JsonNode arr = n.get(field);
            if (arr == null || !arr.isArray()) {
                return;
            }
            for (JsonNode item : arr) {
                out.add(item.asText());
            }
        }

        boolean copy(String field) {
            return copyFields.contains(field);
        }

        /**
         * 返回"为什么被剔除"，null 表示保留。
         *
         * <p>★ <b>虚拟件看行上的 {@code bom_line.phantom}，不看物料主数据的 source_type</b>：
         * 同一个物料在减速箱装配里是虚拟件（不采购、展开下钻），在主轴箱装配里可以是实体
         * （要单独采购、单独报工）—— 这正是 {@code bom_line.phantom} 这一列存在的理由，
         * 加行时它的默认值才是取自 source_type（BomTreeServiceImpl#doAddLine）。
         * 按主数据判的后果是"某个装配里被手工改成实体的那一行，仍然被制造视图剔除掉了"，
         * 而这种剔除只表现为"少了一行"，没人会去查为什么少。
         */
        String exclusionReason(Part child, Boolean linePhantom) {
            String st = child == null ? null : child.getSourceType();
            boolean phantomRule = excludeSourceType.stream().anyMatch(s -> "PHANTOM".equalsIgnoreCase(s));
            if (phantomRule && Boolean.TRUE.equals(linePhantom)) {
                return "虚拟件（该行 bom_line.phantom=1），按规则不进入该视图";
            }
            if (st != null && excludeSourceType.stream().anyMatch(s -> s.equalsIgnoreCase(st))) {
                // 主数据说是虚拟件、但这一行被显式标成实体 → 保留（见上面的注释）
                if ("PHANTOM".equalsIgnoreCase(st)) {
                    return null;
                }
                return "制造来源 " + st + " 按规则不进入该视图";
            }
            if (!includeSourceType.isEmpty()
                    && (st == null || includeSourceType.stream().noneMatch(s -> s.equalsIgnoreCase(st)))) {
                return "制造来源 " + (st == null ? "空" : st) + " 不在允许清单 " + includeSourceType + " 内";
            }
            return null;
        }

        String lineNumberOf(MdView toView, String lineNo) {
            if (Boolean.TRUE.equals(renameLineByPrefix) && StringUtils.hasText(toView.getCodePrefix())) {
                return toView.getCodePrefix() + lineNo;
            }
            return lineNo;
        }

        String markRemark(String src) {
            if (!Boolean.TRUE.equals(markAsSpare)) {
                return src;
            }
            return src == null ? "[备件]" : "[备件] " + src;
        }
    }
}
