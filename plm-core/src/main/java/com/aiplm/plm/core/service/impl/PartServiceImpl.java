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
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.MdIba;
import com.aiplm.plm.core.domain.MdLifecycleTemplate;
import com.aiplm.plm.core.domain.MdNumberRule;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartIteration;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.CreatePartCmd;
import com.aiplm.plm.core.dto.IbaValueVO;
import com.aiplm.plm.core.dto.IterationVO;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.TypeFieldVO;
import com.aiplm.plm.core.dto.VersionCompareVO;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.iba.IbaProjection;
import com.aiplm.plm.core.mapper.MdIbaMapper;
import com.aiplm.plm.core.mapper.MdLifecycleTemplateMapper;
import com.aiplm.plm.core.mapper.MdNumberRuleMapper;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.mapper.PartIterationMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.BomFingerprintService;
import com.aiplm.plm.core.service.ChangeLockGuard;
import com.aiplm.plm.core.service.DupRuleService;
import com.aiplm.plm.core.service.IbaValueService;
import com.aiplm.plm.core.service.MdTypeService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.service.PartService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Parts with three levels: part, revision and iteration. Attributes change only on a checked-out
 * iteration, and released revisions change only through a change order.
 */
@Service
public class PartServiceImpl implements PartService {

    /** 原生视图。其余视图（制造/采购/服务）是 P2 的派生视图 */
    private final DupRuleService dupRuleService;
    private static final String DEFAULT_VIEW_CODE = "DESIGN";

    private static final String FIRST_REVISION = "A";
    /** How many used numbers in a row are skipped before the rule is considered unusable */
    private static final int MAX_NUMBER_SKIPS = 5000;

    private static final String DEFAULT_SOURCE_TYPE = "MAKE";

    /** ACL 里物料对象的类型标识，与 {@code sys_acl_entry.target_type} 对应 */
    private static final String ACL_TARGET_PART = AclTargets.PART;

    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final PartIterationMapper iterationMapper;
    private final MdTypeDefinitionMapper typeMapper;
    private final MdTypePolicyMapper typePolicyMapper;
    private final MdNumberRuleMapper numberRuleMapper;
    private final MdLifecycleTemplateMapper templateMapper;
    private final MdIbaMapper ibaMapper;
    private final NumberGeneratorService numberGenerator;
    private final AclService aclService;
    private final SysUserMapper userMapper;
    private final MdTypeService mdTypeService;
    private final IbaValueService ibaValueService;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final BomFingerprintService bomFingerprintService;
    private final ChangeLockGuard changeLockGuard;
    private final com.aiplm.plm.core.mapper.MdLifecycleTransitionMapper transitionMapper;
    private final com.aiplm.plm.core.mapper.MdLifecycleStateMapper stateMapper;
    private final com.aiplm.plm.core.service.IntegrationService integrationService;

    /**
     * 软删除前的"是否被 BOM 引用"检查用（UC-MD-03 AC-3）。
     *
     * <p>这里可以放心注入：{@code BomClosureServiceImpl} 只依赖 mapper 与查表服务，
     * 不反向依赖 {@code PartService}，因此不会形成构造器循环。
     */
    private final com.aiplm.plm.core.service.BomClosureService bomClosureService;

    public PartServiceImpl(PartMapper partMapper,
                           PartRevisionMapper revisionMapper,
                           PartIterationMapper iterationMapper,
                           MdTypeDefinitionMapper typeMapper,
                           MdTypePolicyMapper typePolicyMapper,
                           MdNumberRuleMapper numberRuleMapper,
                           MdLifecycleTemplateMapper templateMapper,
                           MdIbaMapper ibaMapper,
                           NumberGeneratorService numberGenerator,
                           AclService aclService,
                           SysUserMapper userMapper,
                           MdTypeService mdTypeService,
                           IbaValueService ibaValueService,
                           ObjectMapper objectMapper,
                           AuditService auditService,
                           BomFingerprintService bomFingerprintService,
                           ChangeLockGuard changeLockGuard,
                           com.aiplm.plm.core.mapper.MdLifecycleTransitionMapper transitionMapper,
                           com.aiplm.plm.core.mapper.MdLifecycleStateMapper stateMapper,
                           com.aiplm.plm.core.service.BomClosureService bomClosureService,
                           DupRuleService dupRuleService,
                           @org.springframework.context.annotation.Lazy
                           com.aiplm.plm.core.service.IntegrationService integrationService) {
        this.bomClosureService = bomClosureService;
        this.dupRuleService = dupRuleService;
        this.transitionMapper = transitionMapper;
        this.stateMapper = stateMapper;
        this.integrationService = integrationService;
        this.partMapper = partMapper;
        this.revisionMapper = revisionMapper;
        this.iterationMapper = iterationMapper;
        this.typeMapper = typeMapper;
        this.typePolicyMapper = typePolicyMapper;
        this.numberRuleMapper = numberRuleMapper;
        this.templateMapper = templateMapper;
        this.ibaMapper = ibaMapper;
        this.numberGenerator = numberGenerator;
        this.aclService = aclService;
        this.userMapper = userMapper;
        this.mdTypeService = mdTypeService;
        this.ibaValueService = ibaValueService;
        this.objectMapper = objectMapper;
        this.changeLockGuard = changeLockGuard;
        this.auditService = auditService;
        this.bomFingerprintService = bomFingerprintService;
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    @Override
    public PageResult<PartVO> page(long current, long size, String keyword, Long typeId,
                                   String ibaCode, String ibaValue) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        // 可见性过滤必须下推到 SQL（放在 LIMIT 之前），否则 total 会虚高 ——
        // 用户会看到"共 42 条"却只列出 39 行，翻页也对不上。
        //
        // 快速路径：容器级已有 READ 时所有对象都可见，不必加任何条件。
        // 这既是常见情况（角色授权给的是租户级），也顺带避免了无谓的额外查询。
        List<Long> granted = null;
        long containerBits = aclService.containerPermBits(userId);
        if (!PermBits.has(containerBits, PermBits.READ)) {
            granted = aclService.grantedTargetIds(userId, ACL_TARGET_PART, PermBits.READ);
            if (granted.isEmpty()) {
                return PageResult.empty(current, size);
            }
        }

        Page<Part> result;
        if (StringUtils.hasText(ibaCode) && ibaValue != null) {
            // 按属性检索走专用 SQL：QueryWrapper 表达不出确定性的好执行计划，
            // 实测差 8 倍（2145ms → 249ms）。理由见 PartMapper#searchByIba。
            String text = projectIbaQueryValue(ibaCode, ibaValue);
            IPage<Part> p = partMapper.searchByIba(
                    Page.of(current, size), tenantId, ibaCode, text, typeId, keyword, granted);
            result = toPage(p);
        } else {
            LambdaQueryWrapper<Part> wrapper = Wrappers.<Part>lambdaQuery()
                    .eq(Part::getTenantId, tenantId)
                    .eq(Part::getDeletedAt, 0L)
                    .eq(typeId != null, Part::getTypeId, typeId)
                    // 关键词同时匹配图号 / 生产图号：现场按图号找件是常态
                    // （真实数据评测里"按图号查"10 题曾因不查图号全部落空，见 docs/20 坑 116）
                    .and(StringUtils.hasText(keyword), q -> q
                            .like(Part::getPartNumber, keyword)
                            .or()
                            .like(Part::getName, keyword)
                            .or()
                            .like(Part::getDrawingNo, keyword)
                            .or()
                            .like(Part::getProdDrawingNo, keyword))
                    .orderByDesc(Part::getId);
            if (granted != null) {
                wrapper.in(Part::getId, granted);
            }
            result = partMapper.selectPage(Page.of(current, size), wrapper);
        }

        List<Part> rows = result.getRecords();
        if (rows.isEmpty()) {
            return PageResult.empty(current, size);
        }

        // 批量补齐类型 / 当前大版本 / 当前小版本。列表页最容易写出的性能事故就是
        // 在循环里逐条查版本，50 行就是 100 次查询。
        Map<Long, MdTypeDefinition> types = loadTypes(rows);
        Map<Long, PartRevision> revisions = loadCurrentRevisions(rows, tenantId);
        Map<Long, PartIteration> iterations = loadLatestIterations(revisions.values());

        List<PartVO> vos = new ArrayList<>(rows.size());
        for (Part part : rows) {
            PartRevision revision = revisions.get(part.getId());
            PartIteration iteration = revision == null ? null : iterations.get(revision.getId());
            vos.add(toVO(part, types.get(part.getTypeId()), revision, iteration));
        }
        return new PageResult<>(result.getTotal(), result.getPages(), result.getCurrent(), result.getSize(), vos);
    }

    @Override
    public List<PartVO> briefByIds(Collection<Long> partIds) {
        if (partIds == null || partIds.isEmpty()) {
            return List.of();
        }
        long tenantId = TenantContext.get();
        List<Long> ids = partIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        List<Part> rows = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getDeletedAt, 0L)
                .in(Part::getId, ids));
        if (rows.isEmpty()) {
            return List.of();
        }
        // 与列表页同一套批量补齐：绝不在这里逐条查版本
        Map<Long, MdTypeDefinition> types = loadTypes(rows);
        Map<Long, PartRevision> revisions = loadCurrentRevisions(rows, tenantId);
        Map<Long, PartIteration> iterations = loadLatestIterations(revisions.values());
        List<PartVO> out = new ArrayList<>(rows.size());
        for (Part part : rows) {
            PartRevision revision = revisions.get(part.getId());
            PartIteration iteration = revision == null ? null : iterations.get(revision.getId());
            out.add(toVO(part, types.get(part.getTypeId()), revision, iteration));
        }
        return out;
    }

    private Page<Part> toPage(IPage<Part> src) {
        Page<Part> p = new Page<>(src.getCurrent(), src.getSize(), src.getTotal());
        p.setRecords(src.getRecords());
        return p;
    }

    /**
     * 把"按属性检索"的查询值编码成检索投影，并做两个前置校验。
     *
     * <p><b>两个必须先做的前置校验</b>，否则会出现最难查的一类故障 ——
     * "查询无结果"与"根本没建索引"分不清，用户会以为数据不存在：
     * <ol>
     *   <li>属性不存在 → 明确报 {@code IBA_NOT_FOUND}</li>
     *   <li>属性未开启检索 → 明确报 {@code IBA_NOT_SEARCHABLE}，并说明怎么开</li>
     * </ol>
     *
     * <p>查询值要与写入时用<b>同一套投影规则</b>编码，否则数字类型的检索永远落空
     * （写入的是定宽补零串，拿原始 "8" 去比当然找不到）。
     *
     * @return 用于比对的 {@code value_text}
     */
    private String projectIbaQueryValue(String ibaCode, Object ibaValue) {
        MdIba def = ibaMapper.selectOne(Wrappers.<MdIba>lambdaQuery()
                .eq(MdIba::getTenantId, TenantContext.get())
                .eq(MdIba::getIbaCode, ibaCode)
                .eq(MdIba::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (def == null) {
            throw BizException.of(ErrorCode.IBA_NOT_FOUND,
                    "属性不存在：" + ibaCode + "。可用 GET /api/md/ibas 查看已定义的属性");
        }
        if (!Boolean.TRUE.equals(def.getSearchable())) {
            throw BizException.of(ErrorCode.IBA_NOT_SEARCHABLE,
                    "属性 " + ibaCode + " 未开启检索，无法作为查询条件。"
                            + "需把 md_iba.searchable 置 1 并重算已有值的 value_text 投影后才能检索");
        }
        IbaProjection.Projection p = IbaProjection.project(
                def.getDataType(), ibaValue, def.getConstraintsJson(), true, objectMapper);
        return p.text() == null ? String.valueOf(ibaValue) : p.text();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PartDetailVO createNextRevision(Long partId, String reason) {
        try (var scope = auditService.scope()) {
            PartDetailVO vo = doCreateNextRevision(partId, reason);
            audit("REVISE", vo.header(), kv("revision", vo.header().currentRevision(), "reason", reason));
            return vo;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PartRevision reviseForChange(Long partId, Long changeId, String changeNo) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        aclService.require(userId, ACL_TARGET_PART, partId, PermBits.UPDATE);
        Part part = requirePart(partId, tenantId);
        PartRevision current = currentRevisionOrNull(partId, tenantId);
        if (current == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND,
                    "物料 " + partId + " 没有任何大版本（数据异常）");
        }
        String prev = current.getRevision();
        PartRevision next = doRevise(part, current, "变更单 " + changeNo, changeId);
        // 变更执行不走 createNextRevision，所以这里自己写审计 ——
        // 否则"这一版是变更单升出来的"在 sys_audit_log 里查不到，只剩 part_revision 一条冷数据。
        auditService.human("CHANGE_REVISE", "PART_REVISION", next.getId(),
                part.getPartNumber(), kv("from", prev, "to", next.getRevision(), "changeNo", changeNo));
        return next;
    }

    /**
     * 升版的共同骨架：取号 → 降旧 → 插新 → 建首个迭代 → 带属性 → 通知指纹失效。
     *
     * <p>{@code revisionReason} 落 {@code part_revision.revision_reason}；
     * {@code changeId} 落 {@code change_order_id}（UC-CHG-05 AC-4 的"这个版本因哪个 ECO 产生"）。
     */
    private PartRevision doRevise(Part part, PartRevision current, String revisionReason, Long changeId) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        String nextLetter = nextRevisionLetter(current.getRevision());
        if (nextLetter == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "大版本已到 " + current.getRevision() + "，超出单字母序列；请走变更单重新取号");
        }
        if (findRevisionByLetter(part.getId(), nextLetter, tenantId) != null) {
            // latest 指向它却还要开下一版 = 数据不一致；宁可炸也不静默复用别人的版本
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "物料 " + part.getPartNumber() + " 已存在 " + nextLetter + " 版但不是最新版本（数据异常）");
        }

        // latest 不变式：先降旧，再插新。顺序反了会撞 uk_pr_latest（见项目备忘）
        int dropped = revisionMapper.update(null, Wrappers.<PartRevision>lambdaUpdate()
                .eq(PartRevision::getId, current.getId())
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .set(PartRevision::getLatest, Boolean.FALSE));
        if (dropped != 1) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "升版时发现最新版本标记已被并发修改（物料 " + part.getPartNumber() + "），请刷新后重试");
        }

        PartRevision next = new PartRevision();
        next.setTenantId(tenantId);
        next.setPartId(part.getId());
        next.setRevision(nextLetter);
        next.setViewCode(current.getViewCode());
        // 沿用出生时固化的模板：升版不改变状态语义的来源
        next.setLifecycleTemplateId(current.getLifecycleTemplateId());
        next.setStateCode(current.getStateCode());
        next.setLatest(Boolean.TRUE);
        next.setDerivedFromRevisionId(current.getId());
        next.setRevisionReason(revisionReason);
        next.setChangeOrderId(changeId);
        next.setDeletedAt(0L);
        next.setCreatedBy(userId);
        next.setUpdatedBy(userId);
        revisionMapper.insert(next);

        PartIteration it = new PartIteration();
        it.setTenantId(tenantId);
        it.setPartRevisionId(next.getId());
        it.setIteration(1);
        it.setDisplayVersion(nextLetter + ".1");
        it.setCheckedOut(Boolean.FALSE);
        it.setLatest(Boolean.TRUE);
        it.setDeletedAt(0L);
        it.setCreatedBy(userId);
        it.setUpdatedBy(userId);
        iterationMapper.insert(it);

        // 属性从旧版最后一个迭代复制过来：升版不改内容，但 B 版必须"带着 A 版的属性出生"，
        // 否则动态表单打开 B 版是全空的，设计员会以为属性丢了
        List<PartIteration> olds = iterationMapper.selectList(Wrappers.<PartIteration>lambdaQuery()
                .eq(PartIteration::getPartRevisionId, current.getId())
                .eq(PartIteration::getDeletedAt, 0L)
                .orderByDesc(PartIteration::getIteration));
        if (!olds.isEmpty() && part.getTypeId() != null) {
            ibaValueService.copyIterationValues(olds.get(0).getId(), it.getId(), part.getId());
        }

        // ★ 出了新版本 ⇒ 所有"跟随最新"地引用这件物料的 BOM 行，展开结果从旧版跳到新版。
        //   一行数据没动，别人的展开内容却变了 —— 这类看不见的写必须主动告知指纹机制，
        //   否则那些 BOM 仍拿"发布那一刻"的快照答今天的问题。
        bomFingerprintService.invalidateWherePartUsed(part.getId());
        return next;
    }

    /**
     * Entry point for revising a part directly. A released revision is refused because it may only
     * be revised by a change order, and so is any state that cannot be revised.
     */
    private PartDetailVO doCreateNextRevision(Long partId, String reason) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        aclService.require(userId, ACL_TARGET_PART, partId, PermBits.UPDATE);
        Part part = requirePart(partId, tenantId);
        PartRevision current = currentRevisionOrNull(partId, tenantId);
        if (current == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND,
                    "物料 " + partId + " 没有任何大版本（数据异常）");
        }
        // ★ UC-MD-05 AC-4：已发布对象只能经变更单升版。
        //
        //   没有这道门，任何人有 UPDATE 权限就能把已发布的 A 版直接升成 B 版 ——
        //   变更闭环（本产品的差异化核心，见 docs/07 D 域）等于可以被绕开，
        //   而 part_revision.revision_reason 只会记下一句手填的 reason，
        //   查不到是哪个 ECO 让它升的。
        //
        //   ★ 为什么不会把变更执行堵死：变更单走的是 reviseForChange(...)，
        //     它直接调 doRevise(...) 而不经过本方法，所以这里加门不影响变更流程。
        if (LifecycleState.isReleased(current.getStateCode())) {
            throw BizException.of(ErrorCode.PART_RELEASED_IMMUTABLE,
                    "已发布版本（" + current.getRevision() + "）不可直接升版，请走变更单");
        }
        // 闸门表「可升版」列其余四格都是"—"（不提供该动作）⇒ 一律拒收。
        // 归档件、废弃件、审核中/草稿件都不该凭空多出一个大版本。
        if (!LifecycleState.isRevisionable(current.getStateCode())) {
            throw BizException.of(ErrorCode.PART_STATE_NO_REVISION,
                    "当前状态 " + current.getStateCode() + " 不允许升版：只有已发布的版本能升版，"
                            + "且必须经变更单（闸门表 docs/09 S5）");
        }
        doRevise(part, current, reason, null);
        return detail(partId);
    }

    /** A→B、B→C…；Z 之后返回 null（单字母序列到头） */
    private String nextRevisionLetter(String current) {
        if (current == null || current.length() != 1) {
            return null;
        }
        char c = current.charAt(0);
        if (c < 'A' || c >= 'Z') {
            return null;
        }
        return String.valueOf((char) (c + 1));
    }

    private PartRevision findRevisionByLetter(Long partId, String letter, long tenantId) {
        return revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getDeletedAt, 0L)
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getRevision, letter)
                .last("LIMIT 1"));
    }

    @Override
    public PartDetailVO detail(Long partId) {
        long tenantId = TenantContext.get();
        aclService.require(UserContext.get(), ACL_TARGET_PART, partId, PermBits.READ);
        Part part = requirePart(partId, tenantId);

        MdTypeDefinition type = part.getTypeId() == null ? null : typeMapper.selectById(part.getTypeId());
        PartRevision revision = currentRevisionOrNull(partId, tenantId);

        List<PartIteration> rawIterations = revision == null
                ? List.of()
                : iterationMapper.selectList(Wrappers.<PartIteration>lambdaQuery()
                        .eq(PartIteration::getPartRevisionId, revision.getId())
                        .eq(PartIteration::getDeletedAt, 0L)
                        .orderByDesc(PartIteration::getIteration));

        List<Long> iterationIds = rawIterations.stream().map(PartIteration::getId).toList();
        Long typeId = part.getTypeId();
        // 一次取回全部历史小版本的属性，避免逐版本查询
        Map<Long, List<IbaValueVO>> attrs = ibaValueService.loadForIterations(iterationIds, typeId);
        List<TypeFieldVO> fields = mdTypeService.fieldsOf(typeId);

        List<IterationVO> iterations = new ArrayList<>(rawIterations.size());
        PartIteration latest = null;
        for (PartIteration it : rawIterations) {
            if (latest == null && Boolean.TRUE.equals(it.getLatest())) {
                latest = it;
            }
            iterations.add(new IterationVO(
                    it.getId(),
                    it.getIteration() == null ? 0 : it.getIteration(),
                    it.getDisplayVersion(),
                    Boolean.TRUE.equals(it.getCheckedOut()),
                    it.getCheckedOutBy(),
                    displayOperator(it.getCheckedOutBy()),
                    it.getCheckedOutAt(),
                    it.getRemark(),
                    it.getCreatedAt(),
                    attrs.getOrDefault(it.getId(), List.of())));
        }

        List<IbaValueVO> currentAttributes = latest == null
                ? List.of()
                : attrs.getOrDefault(latest.getId(), List.of());

        return new PartDetailVO(
                toVO(part, type, revision, latest), revision, iterations, fields, currentAttributes);
    }

    // ------------------------------------------------------------------
    // 写
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PartDetailVO create(CreatePartCmd cmd) {
        return auditedCreate(cmd, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PartDetailVO createWithNumber(CreatePartCmd cmd, String explicitPartNumber) {
        return auditedCreate(cmd, explicitPartNumber);
    }

    /** 导入通道经 createWithNumber 进来时处在导入的作用域里，这里的记录被抑制（一次导入 = 一条审计） */
    private PartDetailVO auditedCreate(CreatePartCmd cmd, String explicitPartNumber) {
        try (var scope = auditService.scope()) {
            PartDetailVO vo = doCreate(cmd, explicitPartNumber);
            audit("CREATE", vo.header(), kv("name", vo.header().name(), "typeId", vo.header().typeId(),
                    "revision", vo.header().currentRevision(), "attributes", cmd.attributes()));
            return vo;
        }
    }

    /**
     * Takes numbers until one is free. Two sequences can produce the same number: a rule that counts per
     * class but does not contain the class code, or a number that was imported. The generator holds a row
     * lock, so the check cannot race with another creation under the same rule.
     */
    private String nextFreeNumber(String ruleCode, Long classificationId, long tenantId) {
        String scope = classificationId == null ? null : "CLS:" + classificationId;
        for (int i = 0; i < MAX_NUMBER_SKIPS; i++) {
            String number = numberGenerator.generate(ruleCode, scope);
            if (partMapper.countNumberLocked(tenantId, number) == 0) {
                return number;
            }
        }
        throw BizException.of(ErrorCode.PART_NUMBER_SEGMENT_EXHAUSTED,
                "编码规则 " + ruleCode + " 连续 " + MAX_NUMBER_SKIPS + " 个号都已被占用，请调整规则（例如加入「分类码」段或改起始值）");
    }

    /** Creates a part with its first revision, first iteration and attributes in one transaction. */
    private PartDetailVO doCreate(CreatePartCmd cmd, String explicitPartNumber) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        // 新建对象没有"对象"可判权限，判的是容器级 CREATE
        long containerBits = aclService.containerPermBits(userId);
        if (!PermBits.has(containerBits, PermBits.CREATE)) {
            throw BizException.of(ErrorCode.ACL_DENIED,
                    "没有新建物料的权限（需要 CREATE，当前 " + PermBits.describe(containerBits) + "）");
        }

        MdTypeDefinition type = requireType(cmd.typeId(), tenantId);
        // Before a number is taken, so that a refused part does not use one up.
        dupRuleService.enforce(new DupRuleService.Candidate(cmd.name(), type.getId(), cmd.classificationId(),
                cmd.unit(), cmd.sourceType(), cmd.attributes()));
        MdTypePolicy policy = requirePolicy(type, tenantId);
        MdNumberRule numberRule = requireNumberRule(policy, cmd.classificationId());
        MdLifecycleTemplate template = requireTemplate(policy);

        // 导入通道给的是 Excel 里的 14 位编码；不给则照常自动取号。
        // 注意两条路都过 assertNumberNotUsed —— 导入撞号说明校验阶段漏了，
        // 这里必须炸而不是静默复用（静默复用 = 两个 BOM 行指向同一个件但来源不同）。
        String partNumber = explicitPartNumber != null && !explicitPartNumber.isBlank()
                ? explicitPartNumber.trim()
                : nextFreeNumber(numberRule.getRuleCode(), cmd.classificationId(), tenantId);
        assertNumberNotUsed(partNumber, tenantId);

        Part part = new Part();
        part.setTenantId(tenantId);
        part.setPartNumber(partNumber);
        part.setName(cmd.name());
        part.setTypeId(type.getId());
        part.setClassificationId(cmd.classificationId());
        part.setUnit(cmd.unit());
        part.setSourceType(StringUtils.hasText(cmd.sourceType()) ? cmd.sourceType() : DEFAULT_SOURCE_TYPE);
        part.setStageCode(cmd.stageCode());
        part.setContainerId(cmd.containerId());
        part.setContainerType(cmd.containerType());
        part.setDescription(cmd.description());
        part.setIsStd(Boolean.FALSE);
        part.setDeletedAt(0L);
        part.setCreatedBy(userId);
        part.setUpdatedBy(userId);
        partMapper.insert(part);

        PartRevision revision = new PartRevision();
        revision.setTenantId(tenantId);
        revision.setPartId(part.getId());
        revision.setRevision(FIRST_REVISION);
        revision.setViewCode(DEFAULT_VIEW_CODE);
        // 出生时固化模板 id：以后管理员改模板配置，不会追溯改写这个版本的状态语义
        revision.setLifecycleTemplateId(template.getId());
        revision.setStateCode(template.getInitialStateCode());
        revision.setLatest(Boolean.TRUE);
        revision.setDeletedAt(0L);
        revision.setCreatedBy(userId);
        revision.setUpdatedBy(userId);
        revisionMapper.insert(revision);

        PartIteration iteration = new PartIteration();
        iteration.setTenantId(tenantId);
        iteration.setPartRevisionId(revision.getId());
        iteration.setIteration(1);
        iteration.setDisplayVersion(FIRST_REVISION + ".1");
        iteration.setCheckedOut(Boolean.FALSE);
        iteration.setLatest(Boolean.TRUE);
        iteration.setDeletedAt(0L);
        iteration.setCreatedBy(userId);
        iteration.setUpdatedBy(userId);
        iterationMapper.insert(iteration);

        // 属性写在小版本上。建号与写属性同一事务 ——
        // 属性校验失败时物料不会残留（不会出现"有号没属性"的半成品）
        if (cmd.attributes() != null && !cmd.attributes().isEmpty()) {
            ibaValueService.saveForIteration(iteration.getId(), part.getId(), type.getId(), cmd.attributes());
        }

        List<IbaValueVO> attrs = ibaValueService.loadForIteration(iteration.getId(), type.getId());
        return new PartDetailVO(
                toVO(part, type, revision, iteration),
                revision,
                List.of(new IterationVO(iteration.getId(), 1, iteration.getDisplayVersion(),
                        false, null, null, null, null, iteration.getCreatedAt(), attrs)),
                mdTypeService.fieldsOf(type.getId()),
                attrs);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateAttributes(Long partId, Map<String, Object> values) {
        try (var scope = auditService.scope()) {
            Part part = doUpdateAttributes(partId, values);
            audit("UPDATE_ATTR", part, kv("values", values));
        }
    }

    /** Updates attributes on the working copy; the part must be checked out by the current user. */
    private Part doUpdateAttributes(Long partId, Map<String, Object> values) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        aclService.require(userId, ACL_TARGET_PART, partId, PermBits.UPDATE);
        Part part = requirePart(partId, tenantId);
        PartRevision revision = requireCurrentRevision(part, tenantId);
        PartIteration current = requireLatestIteration(revision);

        // 改属性必须先检出，且只能改自己检出的那个版本。
        // 不强制的话，两个人可以同时改同一版本，后保存者静默覆盖前者 ——
        // 而 PLM 的属性改动是要留痕、可追溯的（P3 变更闭环的前提）。
        //
        // 注意：检出后 latest 指向的是**工作副本**，所以这里的写入只落在工作副本上。
        // 上一个版本（A.1）的内容原封不动 —— 这正是"改了什么"能对比的前提。
        if (!Boolean.TRUE.equals(current.getCheckedOut())) {
            throw BizException.of(ErrorCode.PART_NOT_CHECKED_OUT,
                    "修改属性前必须检出该物料。当前未被检出");
        }
        if (!Objects.equals(current.getCheckedOutBy(), userId)) {
            throw BizException.of(ErrorCode.FORBIDDEN,
                    "该物料由 " + displayOperator(current.getCheckedOutBy())
                            + " 检出中，只能由检出人修改");
        }
        if (LifecycleState.isReleased(revision.getStateCode())) {
            throw BizException.of(ErrorCode.PART_RELEASED_IMMUTABLE,
                    "已发布版本（" + revision.getRevision() + "）不可直接改属性，请走变更单");
        }
        // 闸门表「可编辑」列：只有工作中可编辑。审核中改内容等于让人审一份会变的文件，
        // 废弃/归档件则根本不该再动。
        if (!LifecycleState.isEditable(revision.getStateCode())) {
            throw BizException.of(ErrorCode.PART_STATE_NOT_EDITABLE,
                    "当前状态 " + revision.getStateCode() + " 不允许编辑（闸门表 docs/09 S5：只有工作中可编辑）");
        }

        ibaValueService.saveForIteration(current.getId(), part.getId(), part.getTypeId(), values);
        return part;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PartDetailVO changeState(Long partId, String toState, String comment) {
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            long userId = UserContext.get();
            aclService.require(userId, ACL_TARGET_PART, partId, PermBits.CHANGE_STATE);
            Part part = requirePart(partId, tenantId);
            PartRevision rev = requireCurrentRevision(part, tenantId);
            String from = rev.getStateCode();
            var t = transitionMapper.selectOne(Wrappers.<com.aiplm.plm.core.domain.MdLifecycleTransition>lambdaQuery()
                    .eq(com.aiplm.plm.core.domain.MdLifecycleTransition::getTemplateId, rev.getLifecycleTemplateId())
                    .eq(com.aiplm.plm.core.domain.MdLifecycleTransition::getFromStateCode, from)
                    .eq(com.aiplm.plm.core.domain.MdLifecycleTransition::getToStateCode, toState)
                    .last("LIMIT 1"));
            if (t == null) {
                List<String> allowed = transitions(partId).stream().map(StateTransitionVO::toState).toList();
                throw BizException.of(ErrorCode.LIFECYCLE_TRANSITION_DENIED,
                        "不能从 " + from + " 流转到 " + toState + "；当前可走：" + (allowed.isEmpty() ? "（终态，无）" : allowed));
            }
            PartIteration latest = requireLatestIteration(rev);
            if (Boolean.TRUE.equals(latest.getCheckedOut())) {
                // 审的是 A.2、检出人随后检入改了 A.2 —— 审的和发的就不是同一份
                throw BizException.of(ErrorCode.PART_ALREADY_CHECKED_OUT,
                        "物料正被 " + displayOperator(latest.getCheckedOutBy()) + " 检出，请先检入再流转状态");
            }
            changeLockGuard.requireNotLocked("PART_REVISION", rev.getId(), "流转状态");
            requireObsoleteAllowed(part.getId(), part.getPartNumber(), toState);
            var target = stateMapper.selectOne(Wrappers.<com.aiplm.plm.core.domain.MdLifecycleState>lambdaQuery()
                    .eq(com.aiplm.plm.core.domain.MdLifecycleState::getTemplateId, rev.getLifecycleTemplateId())
                    .eq(com.aiplm.plm.core.domain.MdLifecycleState::getStateCode, toState)
                    .last("LIMIT 1"));
            boolean releases = target != null && Boolean.TRUE.equals(target.getIsReleased());
            var upd = Wrappers.<PartRevision>lambdaUpdate()
                    .eq(PartRevision::getId, rev.getId())
                    .eq(PartRevision::getStateCode, from)
                    .set(PartRevision::getStateCode, toState)
                    .set(PartRevision::getUpdatedBy, userId);
            if (releases) {
                upd.set(PartRevision::getReleasedAt, LocalDateTime.now()).set(PartRevision::getReleasedBy, userId);
            }
            if (revisionMapper.update(null, upd) == 0) {
                throw BizException.of(ErrorCode.CONFLICT, "状态已被他人修改，请刷新后重试");
            }
            int queued = releases ? integrationService.enqueuePartRelease(rev.getId()) : 0;
            audit("STATE_CHANGE", part, kv("from", from, "to", toState, "revision", rev.getRevision(),
                    "comment", comment, "erpQueued", queued));
            return detail(partId);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PartDetailVO setAvailability(Long partId, String value) {
        String v = value == null ? null : value.trim().toUpperCase();
        if (v == null || !Set.of("AVAILABLE", "SHORTAGE", "BLOCKED").contains(v)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "可用性只能是 AVAILABLE / SHORTAGE / BLOCKED，收到：" + value);
        }
        try (var scope = auditService.scope()) {
            long tenantId = TenantContext.get();
            aclService.require(UserContext.get(), ACL_TARGET_PART, partId, PermBits.UPDATE);
            Part part = requirePart(partId, tenantId);
            String old = part.getAvailability();
            if (v.equals(old)) {
                return detail(partId);
            }
            Part patch = new Part();
            patch.setId(part.getId());
            patch.setAvailability(v);
            patch.setUpdatedBy(UserContext.get());
            partMapper.updateById(patch);
            // ★ 进审计：可用性是个"有人下了结论"的动作，不是自动算出来的数。
            //   半年后问"为什么这个件被推荐了"要能追到是谁在什么时候标了短缺。
            audit("SET_AVAILABILITY", part, kv("from", old, "to", v));
            return detail(partId);
        }
    }

    @Override
    public List<StateTransitionVO> transitions(Long partId) {
        long tenantId = TenantContext.get();
        aclService.require(UserContext.get(), ACL_TARGET_PART, partId, PermBits.READ);
        PartRevision rev = requireCurrentRevision(requirePart(partId, tenantId), tenantId);
        Map<String, com.aiplm.plm.core.domain.MdLifecycleState> states = stateMapper.selectList(
                        Wrappers.<com.aiplm.plm.core.domain.MdLifecycleState>lambdaQuery()
                                .eq(com.aiplm.plm.core.domain.MdLifecycleState::getTemplateId, rev.getLifecycleTemplateId()))
                .stream().collect(Collectors.toMap(com.aiplm.plm.core.domain.MdLifecycleState::getStateCode,
                        Function.identity(), (a, b) -> a));
        return transitionMapper.selectList(Wrappers.<com.aiplm.plm.core.domain.MdLifecycleTransition>lambdaQuery()
                        .eq(com.aiplm.plm.core.domain.MdLifecycleTransition::getTemplateId, rev.getLifecycleTemplateId())
                        .eq(com.aiplm.plm.core.domain.MdLifecycleTransition::getFromStateCode, rev.getStateCode())
                        .orderByAsc(com.aiplm.plm.core.domain.MdLifecycleTransition::getId))
                .stream().map(x -> {
                    var st = states.get(x.getToStateCode());
                    return new StateTransitionVO(x.getToStateCode(), st == null ? x.getToStateCode() : st.getDisplayName(),
                            x.getTransitionType(), st != null && Boolean.TRUE.equals(st.getIsReleased()));
                }).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void checkOut(Long partId, String comment) {
        try (var scope = auditService.scope()) {
            Part part = doCheckOut(partId, comment);
            audit("CHECKOUT", part, kv("comment", comment));
        }
    }

    /**
     * Checks out the latest iteration and creates a working copy. The conditional update makes sure
     * only one user succeeds.
     */
    private Part doCheckOut(Long partId, String comment) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        aclService.require(userId, ACL_TARGET_PART, partId, PermBits.CHECKOUT);
        Part part = requirePart(partId, tenantId);
        PartRevision revision = requireCurrentRevision(part, tenantId);
        PartIteration current = requireLatestIteration(revision);

        if (LifecycleState.isReleased(revision.getStateCode())) {
            throw BizException.of(ErrorCode.PART_RELEASED_IMMUTABLE,
                    "已发布版本（" + revision.getRevision() + "）不可检出修改，请走变更单");
        }
        // 闸门表「可编辑」列：检出是编辑的第一步，与改属性同一道门。
        // 不在这里拦的话，用户会拿到"检出成功了，但改属性报状态不允许"——
        // 界面上看是系统自相矛盾，实际上是两处判定不一致。
        if (!LifecycleState.isEditable(revision.getStateCode())) {
            throw BizException.of(ErrorCode.PART_STATE_NOT_EDITABLE,
                    "当前状态 " + revision.getStateCode() + " 不允许检出修改（闸门表 docs/09 S5：只有工作中可编辑）");
        }
        // ★ 变更业务锁（UC-CHG-03 AC-1）—— 必须放在"已被检出"判断之前：
        //   锁住的对象还没被检出，若先判检出状态就会一路放行到检出成功，
        //   而那时变更单以为自己独占着这个对象。
        //   而且它是<b>业务锁不是权限</b>：走这条路径时 ADMIN 同样被拦，
        //   上面那句 require(...) 的 ACL 已经先放行了 ADMIN。
        changeLockGuard.requireNotLocked("PART_REVISION", revision.getId(), "检出");
        if (Boolean.TRUE.equals(current.getCheckedOut())) {
            throw BizException.of(ErrorCode.PART_ALREADY_CHECKED_OUT,
                    "该物料已被 " + displayOperator(current.getCheckedOutBy()) + " 检出（"
                            + current.getCheckedOutAt() + "）");
        }

        // ------------------------------------------------------------------
        // 检出 = 「降级当前版本 + 新建工作副本」，而不是"给当前版本上锁"
        //
        // 这一点踩过坑：最初把检出做成"给当前迭代打上 checked_out"，改属性直接写当前迭代。
        // 结果 A.1 被就地改写，检入时再把 A.1 的内容复制成 A.2 ——
        // **两个版本的属性一模一样，"改了什么"根本答不出来**。
        // 验收标准第 3 条要的" A.1 仍可查、可对比"于是失效（实测 A.1/A.2 都是 40Cr）。
        //
        // 正确模型（与 Windchill 一致）：检出时就把下一个迭代建出来作为**工作副本**，
        // 之后所有编辑只落在工作副本上，上一版一个字节都不动。
        // 检入只是把工作副本的检出锁摘掉，它自己就成为 A.2。
        //
        // 抢锁仍然必须是 CAS（条件更新 + 判影响行数），不能只靠上面的 if 判断。
        // 实测教训：最初用"查出来 → 判断 → 整行 updateById"，并用唯一索引
        // uk_pi_checkout 兜底。压测 6 个线程同时检出，结果是【6 个全部成功】——
        // 唯一索引约束的是"集合内不能有两行具有相同的值"，
        // 而这里 6 个线程先后更新的是同一行，谁也撞不上谁，只是互相覆盖了 checked_out_by。
        // 现在把「我是唯一有权降级 latest 的人」作为 CAS 条件：
        // latest=1 → latest=0 只可能成功一次，10 个线程里恰好 1 个能继续往下建工作副本。
        // ------------------------------------------------------------------
        int affected = iterationMapper.update(null, Wrappers.<PartIteration>lambdaUpdate()
                .eq(PartIteration::getId, current.getId())
                .eq(PartIteration::getLatest, Boolean.TRUE)
                .eq(PartIteration::getCheckedOut, Boolean.FALSE)
                .eq(PartIteration::getDeletedAt, 0L)
                .set(PartIteration::getLatest, Boolean.FALSE)
                .set(PartIteration::getUpdatedBy, userId));

        if (affected == 0) {
            throw BizException.of(ErrorCode.PART_ALREADY_CHECKED_OUT,
                    "该物料刚刚被他人检出，请刷新后查看当前检出人");
        }

        LocalDateTime now = LocalDateTime.now();
        int nextIterationNo = current.getIteration() + 1;
        PartIteration working = new PartIteration();
        working.setTenantId(tenantId);
        working.setPartRevisionId(revision.getId());
        working.setIteration(nextIterationNo);
        working.setDisplayVersion(revision.getRevision() + "." + nextIterationNo);
        working.setCheckedOut(Boolean.TRUE);
        working.setCheckedOutBy(userId);
        working.setCheckedOutAt(now);
        working.setCheckedOutComment(comment);
        working.setLatest(Boolean.TRUE);
        working.setDerivedFromIterationId(current.getId());
        working.setDeletedAt(0L);
        working.setCreatedBy(userId);
        working.setUpdatedBy(userId);
        iterationMapper.insert(working);

        // 属性随版本往下带。不复制的话，用户"检出后打开一看属性全空了"——
        // 这是最容易被当成数据丢失的设计缺陷。
        // 复制发生在同一事务内，源版本的值原样保留，所以"改了什么"仍然可对比。
        ibaValueService.copyIterationValues(current.getId(), working.getId(), partId);
        return part;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void checkIn(Long partId, String remark) {
        try (var scope = auditService.scope()) {
            Part part = doCheckIn(partId, remark);
            audit("CHECKIN", part, kv("remark", remark));
        }
    }

    /** Checks in the working copy, which becomes the latest iteration. */
    private Part doCheckIn(Long partId, String remark) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        aclService.require(userId, ACL_TARGET_PART, partId, PermBits.CHECKOUT);
        Part part = requirePart(partId, tenantId);
        PartRevision revision = requireCurrentRevision(part, tenantId);
        PartIteration working = requireLatestIteration(revision);

        if (!Boolean.TRUE.equals(working.getCheckedOut())) {
            throw BizException.of(ErrorCode.PART_NOT_CHECKED_OUT, "该物料当前未被检出，无需检入");
        }
        if (!Objects.equals(working.getCheckedOutBy(), userId)) {
            throw BizException.of(ErrorCode.FORBIDDEN,
                    "只能由检出人检入。当前检出人：" + displayOperator(working.getCheckedOutBy()));
        }

        // 检入只是摘锁 —— 工作副本在检出时就建好了，它自己就是那个新版本。
        // 同样是 CAS：把"由我检出中且我是最新"作为 WHERE 条件。
        // 并发重复检入时后到者 affected=0，不会产生第二个新版本。
        int affected = iterationMapper.update(null, Wrappers.<PartIteration>lambdaUpdate()
                .eq(PartIteration::getId, working.getId())
                .eq(PartIteration::getCheckedOut, Boolean.TRUE)
                .eq(PartIteration::getCheckedOutBy, userId)
                .eq(PartIteration::getLatest, Boolean.TRUE)
                .eq(PartIteration::getDeletedAt, 0L)
                .set(PartIteration::getCheckedOut, Boolean.FALSE)
                .set(PartIteration::getCheckedOutAt, null)
                .set(PartIteration::getCheckedOutComment, null)
                .set(PartIteration::getRemark, remark)
                .set(PartIteration::getUpdatedBy, userId));

        if (affected == 0) {
            throw BizException.of(ErrorCode.PART_NOT_CHECKED_OUT,
                    "检出状态已变化（可能已被他人检入），请刷新后重试");
        }
        return part;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelCheckOut(Long partId) {
        try (var scope = auditService.scope()) {
            Part part = doCancelCheckOut(partId);
            audit("UNDO_CHECKOUT", part, null);
        }
    }

    /** Discards the working copy and restores the previous iteration as latest. */
    private Part doCancelCheckOut(Long partId) {
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        aclService.require(userId, ACL_TARGET_PART, partId, PermBits.CHECKOUT);
        Part part = requirePart(partId, tenantId);
        PartRevision revision = requireCurrentRevision(part, tenantId);
        PartIteration working = requireLatestIteration(revision);

        if (!Boolean.TRUE.equals(working.getCheckedOut())) {
            throw BizException.of(ErrorCode.PART_NOT_CHECKED_OUT, "该物料当前未被检出，无需撤销");
        }
        if (!Objects.equals(working.getCheckedOutBy(), userId)) {
            throw BizException.of(ErrorCode.FORBIDDEN,
                    "只能由检出人撤销检出。当前检出人：" + displayOperator(working.getCheckedOutBy()));
        }

        // 顺序不能反：先把工作副本软删（它的 latest_guard 随之变成 NULL，
        // 释放 uk_pi_latest 的槽位），再把上一版恢复为 latest。
        // 反过来写会撞 uk_pi_latest。
        long now = System.currentTimeMillis();
        int affected = iterationMapper.update(null, Wrappers.<PartIteration>lambdaUpdate()
                .eq(PartIteration::getId, working.getId())
                .eq(PartIteration::getCheckedOut, Boolean.TRUE)
                .eq(PartIteration::getCheckedOutBy, userId)
                .eq(PartIteration::getLatest, Boolean.TRUE)
                .eq(PartIteration::getDeletedAt, 0L)
                .set(PartIteration::getDeletedAt, now)
                .set(PartIteration::getLatest, Boolean.FALSE)
                .set(PartIteration::getCheckedOut, Boolean.FALSE)
                .set(PartIteration::getCheckedOutAt, null)
                .set(PartIteration::getCheckedOutComment, null)
                .set(PartIteration::getUpdatedBy, userId));

        if (affected == 0) {
            throw BizException.of(ErrorCode.PART_NOT_CHECKED_OUT,
                    "检出状态已变化，请刷新后重试");
        }

        Long previousId = working.getDerivedFromIterationId();
        if (previousId != null) {
            iterationMapper.update(null, Wrappers.<PartIteration>lambdaUpdate()
                    .eq(PartIteration::getId, previousId)
                    .eq(PartIteration::getDeletedAt, 0L)
                    .set(PartIteration::getLatest, Boolean.TRUE)
                    .set(PartIteration::getUpdatedBy, userId));
        }
        // 工作副本上的属性值不删：它已经随迭代一起软删，
        // 检索与详情（都要求 iteration.deleted_at=0）不会再看到它。
        return part;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void softDelete(Long partId) {
        try (var scope = auditService.scope()) {
            Part part = doSoftDelete(partId);
            audit("DELETE", part, null);
        }
    }

    /** Soft-deletes a part after checking references, check-out state and change locks. */
    private Part doSoftDelete(Long partId) {
        long tenantId = TenantContext.get();
        aclService.require(UserContext.get(), ACL_TARGET_PART, partId, PermBits.DELETE);
        Part part = requirePart(partId, tenantId);
        // ★ 先说"被谁引用"，再说"状态不允许"。
        //   顺序反过来的话，一件已发布且被 BOM 引用的物料会得到
        //   "当前状态 RELEASED 不允许删除" —— 用户真正要处理的是那几棵 BOM，
        //   却一个引用方都看不到，只能自己去找。更具体的理由优先。
        requireNotUsedByBom(partId, part.getPartNumber());
        // 闸门表「可删除」列：只有工作中可软删。
        // 这一格此前完全没实现 —— 一件已发布但暂时没被任何 BOM 引用的物料可以直接删掉，
        // 而它的版本/迭代还留在库里，形成"有历史、没有现在"的半截数据。
        PartRevision rev = currentRevisionOrNull(partId, tenantId);
        if (rev != null && !LifecycleState.isDeletable(rev.getStateCode())) {
            throw BizException.of(ErrorCode.PART_STATE_NO_DELETE,
                    "当前状态 " + rev.getStateCode() + " 不允许删除（闸门表 docs/09 S5：只有工作中可软删）；"
                            + "不再使用请走停用（OBSOLETE）而不是删除");
        }

        if (rev != null) {
            // Deleting would silently discard a colleague's working copy, or remove an object
            // that a change order has reserved. Discarding one's own working copy is allowed.
            changeLockGuard.requireNotLocked("PART_REVISION", rev.getId(), "删除");
            Long checkedOut = iterationMapper.selectCount(Wrappers.<PartIteration>lambdaQuery()
                    .eq(PartIteration::getPartRevisionId, rev.getId())
                    .eq(PartIteration::getCheckedOut, Boolean.TRUE)
                    .ne(PartIteration::getCheckedOutBy, UserContext.get())
                    .eq(PartIteration::getDeletedAt, 0L));
            if (checkedOut != null && checkedOut > 0) {
                throw BizException.of(ErrorCode.OPERATION_REJECTED, "物料正被他人检出，请等对方检入或撤销检出后再删除");
            }
        }

        long now = System.currentTimeMillis();
        Part patch = new Part();
        patch.setId(part.getId());
        patch.setDeletedAt(now);
        patch.setUpdatedBy(UserContext.get());
        partMapper.updateById(patch);
        // 版本与迭代不跟着软删：历史版本要保留可查，
        // 且 part_revision / part_iteration 的唯一索引已经带 deleted_at，
        // 将来用同一编码重建不会撞上这批历史行。
        //
        // ⚠️ 属性值也不删，于是 md_iba_value.owner_id 会指向一个已删除的 part。
        // 这不会导致"搜出错件"，因为检索结果最终要 JOIN part 并过滤 deleted_at=0。
        // 但会让 md_iba_value 里留下孤儿行 —— 属于空间与巡检问题，不是正确性问题。
        // 清理策略：docs/13 §11 待办 E2（实施条目）+ docs/12 §6.3 T2（方案与依据）。
        // 刻意不在这里同步级联删：那会把"删除一笔物料"变成一个事务里删几万行。
        return part;
    }

    /**
     * UC-MD-03 AC-3：被 BOM 引用的物料不可软删，且必须**列出引用方**。
     *
     * <p>不拦的后果比"数据脏"重得多：BOM 里的行会指向一个 {@code deleted_at>0} 的物料，
     * 检索时被过滤掉 ⇒ BOM 看起来凭空少了一个零件，而界面查不出原因。
     * 按 AC-1 用同编码重建出来的是**另一个 id**，旧引用不会自动接上去。
     *
     * <p>★ 已发布（闭包里查得到）与未发布（还在编辑态 {@code bom_line}）**都算引用**：
     * 草稿 BOM 里的引用虽然还没进闭包，删掉之后那棵 BOM 一样会缺件。
     * 这两类在反查结果里是分开的，所以消息也要分开说 —— 用户要知道该去哪改。
     */
    private void requireNotUsedByBom(Long partId, String partNumber) {
        var used = bomClosureService.whereUsed(partId, 20);
        List<String> released = new ArrayList<>();
        if (used != null && used.usedBy() != null) {
            for (var u : used.usedBy()) {
                String pn = u.getAncestorPartNumber();
                if (pn != null && !released.contains(pn)) {
                    released.add(pn);
                }
            }
        }
        List<String> pending = new ArrayList<>();
        if (used != null && used.pendingParents() != null) {
            for (var p : used.pendingParents()) {
                String pn = p.parentPartNumber();
                if (pn != null && !pending.contains(pn)) {
                    pending.add(pn);
                }
            }
        }
        if (released.isEmpty() && pending.isEmpty()) {
            return;
        }
        StringBuilder sb = new StringBuilder("物料 ").append(partNumber).append(" 被 BOM 引用，不可删除");
        if (!released.isEmpty()) {
            sb.append("。已发布 BOM：").append(String.join("、", released));
        }
        if (!pending.isEmpty()) {
            sb.append("。未发布 BOM：").append(String.join("、", pending));
        }
        sb.append("。请先把该件从这些 BOM 中移除，或走变更单处置。");
        throw BizException.of(ErrorCode.PART_OCCUPIED_BY_BOM, sb.toString());
    }

    /**
     * 停用（OBSOLETE）前的前置校验：仍被 BOM 引用的物料不许停。
     *
     * <p><b>为什么停用也要拦</b>：删除拦了（见 {@link #requireNotUsedByBom}），
     * 停用此前完全不拦，于是"停用"成了绕开引用检查的捷径 ——
     * 一件明天还要装机的件被停用后，BOM 里那行还在、生产照旧投料，
     * 而主数据上它已经"不再使用"了。这类不一致只在盘点时才会暴露。
     *
     * <p>客户 2026-10-23 拍板：硬拒并列出引用（不是警告放行、也不是 force 参数）。
     *
     * <p><b>为什么按状态编码判而不是加一列"是否停用"</b>：
     * 停用在生命周期模板里是可配的，不同模板的终态编码可能不同。
     * 这里只认系统内置编码 OBSOLETE（删除时的提示文案也是这么写的），
     * 客户若把终态改了名，这条闸门会静默失效 —— 已知局限，等客户真的改了再补配置项。
     */
    private void requireObsoleteAllowed(Long partId, String partNumber, String toState) {
        if (!"OBSOLETE".equalsIgnoreCase(toState)) {
            return;
        }
        var used = bomClosureService.whereUsed(partId, 20);
        List<String> parents = new ArrayList<>();
        if (used != null) {
            if (used.usedBy() != null) {
                for (var u : used.usedBy()) {
                    String pn = u.getAncestorPartNumber();
                    if (pn != null && !parents.contains(pn)) {
                        parents.add(pn);
                    }
                }
            }
            if (used.pendingParents() != null) {
                for (var p : used.pendingParents()) {
                    String pn = p.parentPartNumber();
                    if (pn != null && !parents.contains(pn)) {
                        parents.add(pn);
                    }
                }
            }
        }
        if (parents.isEmpty()) {
            return;
        }
        throw BizException.of(ErrorCode.PART_OBSOLETE_BLOCKED_BY_BOM,
                "物料 " + partNumber + " 仍被 " + parents.size() + " 个父件的 BOM 引用（"
                        + String.join("、", parents.subList(0, Math.min(parents.size(), 20)))
                        + (parents.size() > 20 ? " 等" : "")
                        + "），不能停用。请先把这些 BOM 里的该件替换掉，或走变更单处置");
    }

    // ------------------------------------------------------------------
    // 审计（人工路径，docs/21 §8）。只在成功路径上记：抛异常 = 事务回滚 = 动作没发生
    // ------------------------------------------------------------------

    private void audit(String action, Part part, Map<String, Object> after) {
        auditService.human(action, ACL_TARGET_PART, part.getId(), part.getPartNumber(), after);
    }

    private void audit(String action, PartVO header, Map<String, Object> after) {
        auditService.human(action, ACL_TARGET_PART, header.id(), header.partNumber(), after);
    }

    @Override
    public VersionCompareVO compareIterations(Long partId, String leftVersion, String rightVersion) {
        long tenantId = TenantContext.get();
        aclService.require(UserContext.get(), ACL_TARGET_PART, partId, PermBits.READ);
        Part part = requirePart(partId, tenantId);

        PartIteration left = findIterationByDisplayVersion(partId, tenantId, leftVersion);
        PartIteration right = findIterationByDisplayVersion(partId, tenantId, rightVersion);

        VersionCompareVO raw = ibaValueService.compare(left.getId(), right.getId(), part.getTypeId());
        return new VersionCompareVO(left.getDisplayVersion(), right.getDisplayVersion(),
                raw.diffs(), raw.changedCount());
    }

    /**
     * Finds an iteration by its display version such as {@code A.2}. If there is none, the error
     * lists the versions that exist.
     */
    private PartIteration findIterationByDisplayVersion(Long partId, long tenantId, String displayVersion) {
        if (!StringUtils.hasText(displayVersion)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "版本号不能为空，如 A.1");
        }
        List<PartRevision> revisions = revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getDeletedAt, 0L));
        if (revisions.isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND, "物料没有可用版本：" + partId);
        }
        List<Long> revisionIds = revisions.stream().map(PartRevision::getId).toList();
        PartIteration found = iterationMapper.selectOne(Wrappers.<PartIteration>lambdaQuery()
                .in(PartIteration::getPartRevisionId, revisionIds)
                .eq(PartIteration::getDisplayVersion, displayVersion)
                .eq(PartIteration::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (found == null) {
            // 明确列出有哪些版本，用户不必去猜 —— 否则只会得到"版本不存在"这种无用提示
            List<String> all = iterationMapper.selectList(Wrappers.<PartIteration>lambdaQuery()
                            .in(PartIteration::getPartRevisionId, revisionIds)
                            .eq(PartIteration::getDeletedAt, 0L))
                    .stream().map(PartIteration::getDisplayVersion).sorted().toList();
            throw BizException.of(ErrorCode.NOT_FOUND,
                    "物料 " + partId + " 没有版本 " + displayVersion + "，现有版本：" + all);
        }
        return found;
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private Part requirePart(Long partId, long tenantId) {
        if (partId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "物料 id 不能为空");
        }
        Part part = partMapper.selectOne(Wrappers.<Part>lambdaQuery()
                .eq(Part::getId, partId)
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getDeletedAt, 0L));
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料不存在：" + partId);
        }
        return part;
    }

    private MdTypeDefinition requireType(Long typeId, long tenantId) {
        MdTypeDefinition type = typeId == null ? null : typeMapper.selectById(typeId);
        if (type == null
                || !Boolean.TRUE.equals(type.getEnabled())
                || !Objects.equals(type.getTenantId(), tenantId)) {
            throw BizException.of(ErrorCode.PART_TYPE_NOT_FOUND,
                    "物料类型不存在或已停用：" + typeId);
        }
        return type;
    }

    private MdTypePolicy requirePolicy(MdTypeDefinition type, long tenantId) {
        MdTypePolicy policy = typePolicyMapper.selectOne(Wrappers.<MdTypePolicy>lambdaQuery()
                .eq(MdTypePolicy::getTenantId, tenantId)
                .eq(MdTypePolicy::getTypeId, type.getId()));
        if (policy == null) {
            throw BizException.of(ErrorCode.PART_NUMBER_RULE_MISSING,
                    "类型 " + type.getTypeCode() + " 未绑定策略（md_type_policy），无法取号与初始化生命周期");
        }
        return policy;
    }

    /**
     * 选规则：<b>分类精确匹配优先于类型默认</b>。
     *
     * <p>为什么不反过来（类型优先）：类型是用来兜底的 —— 一个类型总有默认规则
     * （{@code md_type_policy.number_rule_id}），而分类规则是"例外"。
     * 兜底优先会让例外永远不生效，而例外正是客户配它的原因。
     */
    private MdNumberRule requireNumberRule(MdTypePolicy policy, Long classificationId) {
        if (classificationId != null) {
            List<MdNumberRule> byCls = numberRuleMapper.selectList(Wrappers.<MdNumberRule>lambdaQuery()
                    .eq(MdNumberRule::getTenantId, TenantContext.get())
                    .eq(MdNumberRule::getApplicableClassificationId, classificationId)
                    .eq(MdNumberRule::getEnabled, Boolean.TRUE)
                    .eq(MdNumberRule::getDeletedAt, 0L));
            if (byCls.size() > 1) {
                // ★ 歧义必须报错，不能 LIMIT 1 任选一条。
                //   两条规则同时绑一个分类时，"取到哪条"取决于主键顺序 ——
                //   表现出来是"编码规则改了却没生效"或"某批件的号段跟别人不一样"，
                //   而排查时会先怀疑取号逻辑，不会想到是配置重复。
                throw BizException.of(ErrorCode.PART_NUMBER_RULE_MISSING,
                        "分类 " + classificationId + " 绑定了 " + byCls.size()
                                + " 条启用的编码规则（" + byCls.stream()
                                .map(MdNumberRule::getRuleCode).toList()
                                + "）：同一分类只能有一条，请停用多余的再试");
            }
            if (byCls.size() == 1) {
                return byCls.get(0);
            }
        }
        return requireNumberRule(policy);
    }

    private MdNumberRule requireNumberRule(MdTypePolicy policy) {
        MdNumberRule rule = policy.getNumberRuleId() == null
                ? null
                : numberRuleMapper.selectById(policy.getNumberRuleId());
        if (rule == null || !Boolean.TRUE.equals(rule.getEnabled())) {
            throw BizException.of(ErrorCode.PART_NUMBER_RULE_MISSING,
                    "类型未绑定可用的编码规则（md_type_policy.number_rule_id）");
        }
        return rule;
    }

    private MdLifecycleTemplate requireTemplate(MdTypePolicy policy) {
        MdLifecycleTemplate template = policy.getLifecycleTemplateId() == null
                ? null
                : templateMapper.selectById(policy.getLifecycleTemplateId());
        if (template == null) {
            throw BizException.of(ErrorCode.PART_NUMBER_RULE_MISSING,
                    "类型未绑定生命周期模板（md_type_policy.lifecycle_template_id）");
        }
        return template;
    }

    /** 唯一索引会兜底，但提前查一次能给出可读的错误信息（而不是数据库的 1062） */
    private void assertNumberNotUsed(String partNumber, long tenantId) {
        Long used = partMapper.selectCount(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, tenantId)
                .eq(Part::getPartNumber, partNumber)
                .eq(Part::getDeletedAt, 0L));
        if (used != null && used > 0) {
            throw BizException.of(ErrorCode.PART_NUMBER_DUPLICATED,
                    "物料编码已存在：" + partNumber);
        }
    }

    private PartRevision requireCurrentRevision(Part part, long tenantId) {
        PartRevision revision = currentRevisionOrNull(part.getId(), tenantId);
        if (revision == null) {
            throw BizException.of(ErrorCode.NOT_FOUND,
                    "物料 " + part.getPartNumber() + " 没有当前大版本（数据异常，应至少有一个 latest 版本）");
        }
        return revision;
    }

    private PartRevision currentRevisionOrNull(Long partId, long tenantId) {
        return revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getViewCode, DEFAULT_VIEW_CODE)
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .eq(PartRevision::getDeletedAt, 0L));
    }

    private PartIteration requireLatestIteration(PartRevision revision) {
        PartIteration iteration = iterationMapper.selectOne(Wrappers.<PartIteration>lambdaQuery()
                .eq(PartIteration::getPartRevisionId, revision.getId())
                .eq(PartIteration::getLatest, Boolean.TRUE)
                .eq(PartIteration::getDeletedAt, 0L));
        if (iteration == null) {
            throw BizException.of(ErrorCode.NOT_FOUND,
                    "大版本 " + revision.getRevision() + " 下没有当前小版本（数据异常）");
        }
        return iteration;
    }

    private Map<Long, MdTypeDefinition> loadTypes(List<Part> parts) {
        List<Long> typeIds = parts.stream()
                .map(Part::getTypeId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (typeIds.isEmpty()) {
            return Map.of();
        }
        return typeMapper.selectList(Wrappers.<MdTypeDefinition>lambdaQuery()
                        .in(MdTypeDefinition::getId, typeIds)).stream()
                .collect(Collectors.toMap(MdTypeDefinition::getId, Function.identity(), (a, b) -> a));
    }

    private Map<Long, PartRevision> loadCurrentRevisions(List<Part> parts, long tenantId) {
        List<Long> partIds = parts.stream().map(Part::getId).toList();
        List<PartRevision> revisions = revisionMapper.selectList(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getViewCode, DEFAULT_VIEW_CODE)
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .eq(PartRevision::getDeletedAt, 0L)
                .in(PartRevision::getPartId, partIds));
        return revisions.stream().collect(Collectors.toMap(
                PartRevision::getPartId, Function.identity(), (a, b) -> a));
    }

    private Map<Long, PartIteration> loadLatestIterations(Collection<PartRevision> revisions) {
        if (revisions == null || revisions.isEmpty()) {
            return Map.of();
        }
        List<Long> revisionIds = revisions.stream().map(PartRevision::getId).toList();
        List<PartIteration> iterations = iterationMapper.selectList(Wrappers.<PartIteration>lambdaQuery()
                .in(PartIteration::getPartRevisionId, revisionIds)
                .eq(PartIteration::getLatest, Boolean.TRUE)
                .eq(PartIteration::getDeletedAt, 0L));
        return iterations.stream().collect(Collectors.toMap(
                PartIteration::getPartRevisionId, Function.identity(), (a, b) -> a));
    }

    /** Converts a part with its type, revision and iteration. */
    private PartVO toVO(Part part, MdTypeDefinition type, PartRevision revision, PartIteration iteration) {
        return new PartVO(
                part.getId(),
                part.getPartNumber(),
                part.getName(),
                part.getTypeId(),
                type == null ? null : type.getTypeCode(),
                type == null ? null : type.getName(),
                part.getUnit(),
                part.getSourceType(),
                part.getStageCode(),
                revision == null ? null : revision.getRevision(),
                iteration == null ? null : iteration.getDisplayVersion(),
                revision == null ? null : revision.getStateCode(),
                iteration == null ? null : iteration.getCheckedOut(),
                part.getCreatedAt(),
                part.getSupersededBy() == null ? null
                        : numberOf(part.getSupersededBy()),
                part.getSupersededBy());
    }

    /** 物料号的补 -- 专门用于把"被谁替代了"渲染成人看得懂的样子（- 免顾客端拿着 id 猜） */
    private String numberOf(Long partId) {
        Part p = partMapper.selectById(partId);
        return p == null ? String.valueOf(partId) : p.getPartNumber();
    }

    /**
     * 把操作人 id 渲染成可读名字，用于"已被 XXX 检出"这类提示。
     *
     * <p>验收标准第 4 条要求提示里带出检出人 —— 只显示"用户#123"是没用的，
     * 用户不知道去催谁。这里查真实姓名，查不到才退回 id。
     */
    private String displayOperator(Long userId) {
        if (userId == null) {
            return null;
        }
        if (userId == UserContext.SYSTEM_USER_ID) {
            return "系统账号";
        }
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            return "用户#" + userId;
        }
        if (StringUtils.hasText(user.getDisplayName())) {
            return user.getDisplayName();
        }
        return StringUtils.hasText(user.getUsername()) ? user.getUsername() : ("用户#" + userId);
    }
}
