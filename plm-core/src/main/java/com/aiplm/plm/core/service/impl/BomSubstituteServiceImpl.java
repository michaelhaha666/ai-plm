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
import com.aiplm.plm.core.domain.BomSubstituteGroup;
import com.aiplm.plm.core.domain.BomSubstituteGroupMember;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartAlternate;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.ExecuteSubstitutionCmd;
import com.aiplm.plm.core.dto.SaveSubstituteCmd;
import com.aiplm.plm.core.dto.SubstituteExecResultVO;
import com.aiplm.plm.core.dto.SubstituteVO;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.BomSubstituteGroupMapper;
import com.aiplm.plm.core.mapper.BomSubstituteGroupMemberMapper;
import com.aiplm.plm.core.mapper.BomSubstituteMapper;
import com.aiplm.plm.core.mapper.PartAlternateMapper;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.BomFingerprintService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomSubstituteService;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.PlmLookupService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/** The three kinds of substitutes: for one line, for a part everywhere, and for a group of lines. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BomSubstituteServiceImpl implements BomSubstituteService {

    private static final String KIND_LINE = "LINE";
    private static final String KIND_GLOBAL = "GLOBAL";
    private static final String KIND_GROUP = "GROUP";

    private static final String SIDE_SOURCE = "SOURCE";

    /**
     * 有方向的替代类型。只有这些类型需要把"被替代方"记进 {@code source_part_id}。
     *
     * <p>PARTIAL / COMPLETE 说的是<b>适用范围</b>（部分工况 vs 全工况），不是方向 ——
     * 把它们也算成单向，会让所有"部分替代"关系因为查不到旧料而不可用。
     */
    private static final Set<String> ONE_WAY_TYPES = Set.of("SUBSTITUTE", "UPGRADE");
    private static final String SIDE_SUBSTITUTE = "SUBSTITUTE";

    private final BomSubstituteMapper lineSubMapper;
    private final PartAlternateMapper globalSubMapper;
    private final BomSubstituteGroupMapper groupMapper;
    private final BomSubstituteGroupMemberMapper groupMemberMapper;
    private final BomLineMapper bomLineMapper;
    private final BomStructureMapper structureMapper;
    private final PlmLookupService lookup;
    private final AclService aclService;
    private final AuditService auditService;
    private final BomStructureService structureService;
    private final BomTreeService treeService;
    private final BomClosureService closureService;
    private final BomFingerprintService fingerprintService;

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubstituteVO save(SaveSubstituteCmd cmd) {
        try (var scope = auditService.scope()) {
            SubstituteVO r = doSave(cmd);
            auditService.human("SAVE_SUBSTITUTE", AclTargets.BOM, null, null,
                    kv("kind", r.substituteKind(), "id", r.id(), "bomLineId", r.bomLineId(),
                            "groupId", r.groupId(), "substitute", r.substitutePartNumber()));
            return r;
        }
    }

    private SubstituteVO doSave(SaveSubstituteCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        String kind = StringUtils.hasText(cmd.substituteKind())
                ? cmd.substituteKind().toUpperCase() : "";
        return switch (kind) {
            case KIND_LINE -> saveLine(cmd);
            case KIND_GLOBAL -> saveGlobal(cmd);
            case KIND_GROUP -> saveGroupMember(cmd);
            default -> throw BizException.of(ErrorCode.PARAM_INVALID,
                    "替代类型只能是 LINE / GLOBAL / GROUP，收到：" + cmd.substituteKind());
        };
    }

    /** Creates or updates a substitute that is valid for one BOM line only. */
    private SubstituteVO saveLine(SaveSubstituteCmd cmd) {
        long tenantId = TenantContext.get();
        if (cmd.bomLineId() == null) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID, "行级替代必须指定 bomLineId");
        }
        BomLine line = requireLine(tenantId, cmd.bomLineId());
        Long subPartId = requirePartArg(cmd.substitutePartId(), "行级替代必须指定 substitutePartId");

        // 自己替自己没有任何意义，且会让"反查替代"出现自环。挡在这里而不是靠唯一索引 ——
        // 唯一索引挡不住 (A,A)，因为 (bom_line, A) 这一条本来就该存在（它就是行本身）。
        if (Objects.equals(line.getChildPartId(), subPartId)) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "替代件不能是这一行自身的子件（自己替自己）");
        }

        // 行级替代的"被替代方"由行推出，不由调用方传 —— 让调用方传就多了一个能与行不一致的字段
        BomSubstitute dup = lineSubMapper.selectOne(Wrappers.<BomSubstitute>lambdaQuery()
                .eq(BomSubstitute::getTenantId, tenantId)
                .eq(BomSubstitute::getBomLineId, cmd.bomLineId())
                .eq(BomSubstitute::getSubstitutePartId, subPartId)
                .eq(BomSubstitute::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (dup != null) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "这一行的替代件已存在，请直接修改那条配置");
        }

        BomSubstitute e = new BomSubstitute();
        e.setTenantId(tenantId);
        e.setBomLineId(cmd.bomLineId());
        e.setSourcePartId(line.getChildPartId());
        e.setSubstitutePartId(subPartId);
        e.setSubstituteType(defaultType(cmd.substituteType()));
        e.setQuantity(cmd.quantity() == null ? BigDecimal.ONE : cmd.quantity());
        e.setUnit(StringUtils.hasText(cmd.unit()) ? cmd.unit() : line.getUnit());
        e.setPriority(cmd.priority() == null ? 100 : cmd.priority());
        e.setEnabled(Boolean.TRUE);
        e.setRemark(cmd.remark());
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        lineSubMapper.insert(e);

        return toLineVO(e);
    }

    /**
     * Creates or updates a part-level substitute. The pair is stored in a fixed order, so A-B and
     * B-A are the same row.
     */
    private SubstituteVO saveGlobal(SaveSubstituteCmd cmd) {
        long tenantId = TenantContext.get();
        Long a = requirePartArg(cmd.sourcePartId(), "全局替代必须指定 sourcePartId");
        Long b = requirePartArg(cmd.substitutePartId(), "全局替代必须指定 substitutePartId");
        if (Objects.equals(a, b)) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "全局替代的两个物料不能相同");
        }
        // 有序对规范化 —— 全项目只有这一处做这件事，见 normalizePair 的注释
        long[] pair = normalizePair(a, b);

        PartAlternate dup = globalSubMapper.selectOne(Wrappers.<PartAlternate>lambdaQuery()
                .eq(PartAlternate::getTenantId, tenantId)
                .eq(PartAlternate::getPartLowId, pair[0])
                .eq(PartAlternate::getPartHighId, pair[1])
                .eq(PartAlternate::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (dup != null) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "这两个物料的全局替代关系已存在（方向相反也算同一条），请直接修改");
        }

        String type = defaultType(cmd.substituteType());
        PartAlternate e = new PartAlternate();
        e.setTenantId(tenantId);
        e.setPartLowId(pair[0]);
        e.setPartHighId(pair[1]);
        // ★ 方向必须落库：单向替代的"旧料"是被替代方 a。
        //   不存这一列的话，读侧只能靠 id 大小猜 —— 而那个猜测是随机的。
        e.setSourcePartId(ONE_WAY_TYPES.contains(type) ? a : null);
        e.setAlternateType(type);
        e.setAlternateQuantity(cmd.quantity() == null ? BigDecimal.ONE : cmd.quantity());
        e.setEnabled(Boolean.TRUE);
        e.setRemark(cmd.remark());
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        globalSubMapper.insert(e);

        // origin 传被替代方，于是返回的 substitutePartId 是新料 —— 与调用方的直觉一致
        return toGlobalVO(e, a);
    }

    /** Adds a member to a substitution group and creates the group when no id is given. */
    private SubstituteVO saveGroupMember(SaveSubstituteCmd cmd) {
        long tenantId = TenantContext.get();
        String side = StringUtils.hasText(cmd.memberSide())
                ? cmd.memberSide().toUpperCase() : "";
        if (!SIDE_SOURCE.equals(side) && !SIDE_SUBSTITUTE.equals(side)) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "成组替代成员必须指定 memberSide=SOURCE 或 SUBSTITUTE");
        }

        BomSubstituteGroup group;
        if (cmd.groupId() != null) {
            group = groupMapper.selectById(cmd.groupId());
            if (group == null || !Objects.equals(group.getTenantId(), tenantId)
                    || !Objects.equals(group.getDeletedAt(), 0L)) {
                throw BizException.of(ErrorCode.SUBSTITUTE_INVALID, "成组替代组不存在：" + cmd.groupId());
            }
        } else {
            // 允许"先建成员顺手把组建出来"，是因为导入通道天然按行读，
            // 要求它先单独建组会让导入规则多一层状态。组编码是幂等键。
            group = openGroup(tenantId, cmd);
        }

        BomSubstituteGroupMember m = new BomSubstituteGroupMember();
        m.setGroupId(group.getId());
        m.setMemberSide(side);
        if (SIDE_SOURCE.equals(side)) {
            // 两侧填法不同是**语义**决定的，不是实现偷懒：
            //   SOURCE  = "某一行 BOM"，离开那一行没有意义 → 存 bom_line_id
            //   SUBSTITUTE = "某个物料"，可能是临时顶一下的库存件、还没进任何 BOM → 存 part_id
            // CHECK 约束 chk_sgm_side 会强制这一点，这里先给出可读的错误信息。
            if (cmd.bomLineId() == null) {
                throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                        "成组替代的 SOURCE 侧必须指定 bomLineId（原料侧是某一行 BOM）");
            }
            requireLine(tenantId, cmd.bomLineId());
            m.setBomLineId(cmd.bomLineId());
        } else {
            m.setPartId(requirePartArg(cmd.substitutePartId(),
                    "成组替代的 SUBSTITUTE 侧必须指定 substitutePartId（替代侧是某个物料）"));
        }
        m.setQuantity(cmd.quantity() == null ? BigDecimal.ONE : cmd.quantity());
        m.setUnit(cmd.unit());
        m.setSortOrder(nextMemberSort(group.getId(), side));
        groupMemberMapper.insert(m);

        return toGroupVO(group, m);
    }

    /** 组头幂等创建：同一父件大版本 + 同一 groupCode 只建一个（对应 uk_sub_group） */
    private BomSubstituteGroup openGroup(long tenantId, SaveSubstituteCmd cmd) {
        if (!StringUtils.hasText(cmd.groupCode())) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "新建成组替代必须给出 groupCode（组编码是重复导入时的幂等键）");
        }
        if (cmd.bomLineId() == null) {
            // 组的归属父件版本从 SOURCE 侧那一行推出：组总是"挂在某个父件的某几行上"
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "首次建成组替代必须同时给出 SOURCE 侧的 bomLineId，用来确定组挂在哪个父件版本下");
        }
        BomLine line = requireLine(tenantId, cmd.bomLineId());
        Long parentRevisionId = parentRevisionOf(tenantId, line.getStructureId());

        BomSubstituteGroup exist = groupMapper.selectOne(Wrappers.<BomSubstituteGroup>lambdaQuery()
                .eq(BomSubstituteGroup::getTenantId, tenantId)
                .eq(BomSubstituteGroup::getParentPartRevisionId, parentRevisionId)
                .eq(BomSubstituteGroup::getGroupCode, cmd.groupCode())
                .eq(BomSubstituteGroup::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (exist != null) {
            return exist;
        }

        BomSubstituteGroup g = new BomSubstituteGroup();
        g.setTenantId(tenantId);
        g.setParentPartRevisionId(parentRevisionId);
        g.setGroupCode(cmd.groupCode());
        g.setName(StringUtils.hasText(cmd.groupName()) ? cmd.groupName() : cmd.groupCode());
        g.setAtomicReplace(cmd.atomicReplace() == null || cmd.atomicReplace());
        g.setStateCode("DRAFT");
        g.setDeletedAt(0L);
        g.setCreatedBy(UserContext.get());
        groupMapper.insert(g);
        return g;
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    @Override
    public List<SubstituteVO> candidatesForLine(Long bomLineId) {
        long tenantId = TenantContext.get();
        BomLine line = requireLine(tenantId, bomLineId);
        List<SubstituteVO> out = new ArrayList<>(listByLine(bomLineId));

        // 全局替代：这一行的子件在两个方向上挂的都可选
        if (line.getChildPartId() != null) {
            out.addAll(listGlobal(line.getChildPartId()));
        }

        // 成组替代：这一行作为 SOURCE 成员时，它所属的组给出的替代件
        List<BomSubstituteGroupMember> mine = groupMemberMapper.selectList(
                Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                        .eq(BomSubstituteGroupMember::getBomLineId, bomLineId)
                        .eq(BomSubstituteGroupMember::getMemberSide, SIDE_SOURCE));
        for (BomSubstituteGroupMember m : mine) {
            BomSubstituteGroup g = groupMapper.selectById(m.getGroupId());
            if (g == null || !Objects.equals(g.getDeletedAt(), 0L)) {
                continue;
            }
            for (BomSubstituteGroupMember sub : groupMemberMapper.selectList(
                    Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                            .eq(BomSubstituteGroupMember::getGroupId, g.getId())
                            .eq(BomSubstituteGroupMember::getMemberSide, SIDE_SUBSTITUTE))) {
                out.add(toGroupVO(g, sub));
            }
        }
        return rank(out, line.getChildPartId());
    }

    /**
     * 推荐排序：先按替代件自己的可用性、再按 priority 升序（UC-BOM-05 AC-4）。
     *
     * <p>★ <b>为什么"可用性"要排在 priority 前面</b>：
     * priority 说的是"工艺上更合适"，不是"现在买得到"。
     * 一个最合适但同样短缺的件排在第一位，等于把缺料问题原样还给车间 ——
     * 而车间只会看到"系统让我用这个"，不会看到"这个也买不到"。
     *
     * <p><b>只在主件不可用时才写推荐理由</b>：主件好好的时候推荐替代件是噪声；
     * 有理由才说明"这次推荐是被什么触发的"，半年后翻记录才解释得清。
     */
    private List<SubstituteVO> rank(List<SubstituteVO> raw, Long mainPartId) {
        Part main = mainPartId == null ? null : safePart(mainPartId);
        String mainAvail = main == null ? null : main.getAvailability();
        boolean mainUnavailable = mainAvail != null && !"AVAILABLE".equalsIgnoreCase(mainAvail);
        String note = !mainUnavailable ? null
                : "主件 " + main.getPartNumber() + " 标记为 " + mainAvail + "（不可用），按 priority 升序推荐替代件";

        return raw.stream()
                .sorted(Comparator.comparingInt((SubstituteVO v) -> availabilityRank(v.availability()))
                        .thenComparing(v -> v.priority() == null ? Integer.MAX_VALUE : v.priority()))
                .map(v -> withNote(v, note))
                .toList();
    }

    /** AVAILABLE 与"没标"同权：没标 = 没有坏消息，不该被当成更差的一类 */
    private static int availabilityRank(String availability) {
        if (availability == null || "AVAILABLE".equalsIgnoreCase(availability)) {
            return 0;
        }
        return "SHORTAGE".equalsIgnoreCase(availability) ? 1 : 2;
    }

    private static SubstituteVO withNote(SubstituteVO v, String note) {
        if (note == null) {
            return v;
        }
        return new SubstituteVO(v.id(), v.substituteKind(), v.bomLineId(), v.groupId(), v.groupCode(),
                v.groupName(), v.memberSide(), v.substitutePartId(), v.substitutePartNumber(),
                v.substitutePartName(), v.substitutePartUnit(), v.substituteType(), v.quantity(),
                v.unit(), v.priority(), v.enabled(), v.remark(), v.sourcePartId(),
                v.availability(), note);
    }

    @Override
    public List<SubstituteVO> listByLine(Long bomLineId) {
        long tenantId = TenantContext.get();
        return lineSubMapper.selectList(Wrappers.<BomSubstitute>lambdaQuery()
                        .eq(BomSubstitute::getTenantId, tenantId)
                        .eq(BomSubstitute::getBomLineId, bomLineId)
                        .eq(BomSubstitute::getDeletedAt, 0L)
                        .orderByAsc(BomSubstitute::getPriority))
                .stream().map(this::toLineVO).toList();
    }

    @Override
    public List<SubstituteVO> listGroups(Long parentPartRevisionId) {
        long tenantId = TenantContext.get();
        List<BomSubstituteGroup> groups = groupMapper.selectList(
                Wrappers.<BomSubstituteGroup>lambdaQuery()
                        .eq(BomSubstituteGroup::getTenantId, tenantId)
                        .eq(BomSubstituteGroup::getParentPartRevisionId, parentPartRevisionId)
                        .eq(BomSubstituteGroup::getDeletedAt, 0L)
                        .orderByAsc(BomSubstituteGroup::getGroupCode));
        List<SubstituteVO> out = new ArrayList<>();
        for (BomSubstituteGroup g : groups) {
            for (BomSubstituteGroupMember m : groupMemberMapper.selectList(
                    Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                            .eq(BomSubstituteGroupMember::getGroupId, g.getId())
                            .orderByAsc(BomSubstituteGroupMember::getMemberSide)
                            .orderByAsc(BomSubstituteGroupMember::getSortOrder))) {
                out.add(toGroupVO(g, m));
            }
        }
        return out;
    }

    @Override
    public List<SubstituteVO> listGlobal(Long partId) {
        long tenantId = TenantContext.get();
        // 两个方向都要查：存储是有序对（只存一条），语义是双向的。
        // 只查一个方向会让"B 的替代列表里看不到 A"——而用户是在 B 的页面上找 A。
        List<PartAlternate> rows = globalSubMapper.selectList(Wrappers.<PartAlternate>lambdaQuery()
                .eq(PartAlternate::getTenantId, tenantId)
                .eq(PartAlternate::getDeletedAt, 0L)
                .and(w -> w.eq(PartAlternate::getPartLowId, partId)
                        .or().eq(PartAlternate::getPartHighId, partId)));
        // ★ "另一方"必须相对本次查询的起点算。存储是有序对（只存一行、没有方向），
        //   固定取 part_high_id 会让**从大 id 那一侧查询时返回"自己替代自己"** ——
        //   界面上表现为"这个件可以替代它自己"，而数据看上去完全正常。
        return rows.stream().map(e -> toGlobalVO(e, partId)).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SubstituteVO setEnabled(String substituteKind, Long id, boolean enabled) {
        try (var scope = auditService.scope()) {
            SubstituteVO vo = doSetEnabled(substituteKind, id, enabled);
            auditService.human("SET_SUBSTITUTE_ENABLED", AclTargets.BOM, id, null,
                    kv("kind", substituteKind, "enabled", enabled));
            return vo;
        }
    }

    /** Enables or disables a substitute of any kind. */
    private SubstituteVO doSetEnabled(String substituteKind, Long id, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        String kind = StringUtils.hasText(substituteKind) ? substituteKind.toUpperCase() : "";
        return switch (kind) {
            case KIND_GLOBAL -> {
                int n = globalSubMapper.update(null, Wrappers.<PartAlternate>lambdaUpdate()
                        .eq(PartAlternate::getId, id)
                        .eq(PartAlternate::getTenantId, tenantId)
                        .eq(PartAlternate::getDeletedAt, 0L)
                        .set(PartAlternate::getEnabled, enabled));
                if (n == 0) {
                    throw BizException.of(ErrorCode.NOT_FOUND, "全局替代不存在：" + id);
                }
                yield toGlobalVO(globalSubMapper.selectById(id), null);
            }
            case KIND_LINE -> {
                int n = lineSubMapper.update(null, Wrappers.<BomSubstitute>lambdaUpdate()
                        .eq(BomSubstitute::getId, id)
                        .eq(BomSubstitute::getTenantId, tenantId)
                        .eq(BomSubstitute::getDeletedAt, 0L)
                        .set(BomSubstitute::getEnabled, enabled));
                if (n == 0) {
                    throw BizException.of(ErrorCode.NOT_FOUND, "行级替代不存在：" + id);
                }
                yield toLineVO(lineSubMapper.selectById(id));
            }
            default -> throw BizException.of(ErrorCode.PARAM_INVALID,
                    "只有 LINE / GLOBAL 支持启用停用（成组替代的生效由组头 state_code 控制），收到：" + kind);
        };
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String substituteKind, Long id) {
        try (var scope = auditService.scope()) {
            doDelete(substituteKind, id);
            auditService.human("DELETE_SUBSTITUTE", AclTargets.BOM, null, null, kv("kind", substituteKind, "id", id));
        }
    }

    /**
     * Deletes a substitute of any kind. For a group this removes one member, and an all-or-nothing
     * group may not lose the last member of a side.
     */
    private void doDelete(String substituteKind, Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        String kind = StringUtils.hasText(substituteKind) ? substituteKind.toUpperCase() : "";
        long now = System.currentTimeMillis();
        switch (kind) {
            case KIND_LINE -> {
                int n = lineSubMapper.update(null, Wrappers.<BomSubstitute>lambdaUpdate()
                        .eq(BomSubstitute::getId, id)
                        .eq(BomSubstitute::getTenantId, tenantId)
                        .eq(BomSubstitute::getDeletedAt, 0L)
                        .set(BomSubstitute::getDeletedAt, now));
                if (n == 0) {
                    throw BizException.of(ErrorCode.NOT_FOUND, "行级替代不存在：" + id);
                }
            }
            case KIND_GLOBAL -> {
                int n = globalSubMapper.update(null, Wrappers.<PartAlternate>lambdaUpdate()
                        .eq(PartAlternate::getId, id)
                        .eq(PartAlternate::getTenantId, tenantId)
                        .eq(PartAlternate::getDeletedAt, 0L)
                        .set(PartAlternate::getDeletedAt, now));
                if (n == 0) {
                    throw BizException.of(ErrorCode.NOT_FOUND, "全局替代不存在：" + id);
                }
            }
            case KIND_GROUP -> {
                // 成员表没有 deleted_at（它跟随组头），所以这里是真的删。
                // 但要挡一件事：**原子组不许删掉一半** —— 删一半会让组失去"整组换"的意义，
                // 而且此时组看起来还是完整的，没人会发现。
                BomSubstituteGroupMember m = groupMemberMapper.selectById(id);
                if (m == null) {
                    throw BizException.of(ErrorCode.NOT_FOUND, "成组替代成员不存在：" + id);
                }
                BomSubstituteGroup g = groupMapper.selectById(m.getGroupId());
                if (g != null && Boolean.TRUE.equals(g.getAtomicReplace())) {
                    long left = groupMemberMapper.selectCount(Wrappers
                            .<BomSubstituteGroupMember>lambdaQuery()
                            .eq(BomSubstituteGroupMember::getGroupId, g.getId())
                            .eq(BomSubstituteGroupMember::getMemberSide, m.getMemberSide()));
                    if (left <= 1) {
                        throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                                "组「" + g.getName() + "」要求整组替换，不能删到只剩单侧。"
                                        + "若确实要拆组，先把 atomicReplace 置为 0");
                    }
                }
                groupMemberMapper.deleteById(id);
            }
            default -> throw BizException.of(ErrorCode.PARAM_INVALID,
                    "替代类型只能是 LINE / GLOBAL / GROUP");
        }
    }

    // ------------------------------------------------------------------
    // 原子性闸门
    // ------------------------------------------------------------------

    @Override
    public void assertAtomicComplete(Long groupId, Collection<Long> selectedSourceLineIds) {
        BomSubstituteGroup g = groupMapper.selectById(groupId);
        if (g == null || !Objects.equals(g.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID, "成组替代组不存在：" + groupId);
        }
        if (!Boolean.TRUE.equals(g.getAtomicReplace())) {
            return;   // 非原子组：允许拆开换，这是组头上的显式选择
        }
        Set<Long> all = new HashSet<>();
        for (BomSubstituteGroupMember m : groupMemberMapper.selectList(
                Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                        .eq(BomSubstituteGroupMember::getGroupId, groupId)
                        .eq(BomSubstituteGroupMember::getMemberSide, SIDE_SOURCE))) {
            if (m.getBomLineId() != null) {
                all.add(m.getBomLineId());
            }
        }
        Set<Long> got = new HashSet<>(selectedSourceLineIds == null ? List.of() : selectedSourceLineIds);
        Set<Long> missing = new HashSet<>(all);
        missing.removeAll(got);
        if (!missing.isEmpty()) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "组「" + g.getName() + "」要求整组替换，但缺少 " + missing.size()
                            + " 个原料行（" + missing + "）。只换其中一部分的机器在物理上装不出来");
        }
    }

    // ------------------------------------------------------------------
    // 执行（成组替代唯一"真的去改 BOM"的入口）
    // ------------------------------------------------------------------

    /**
     * 执行成组替代。
     *
     * <p><b>★ 刻意不加 {@code @Transactional}（2026-10-23 客户拍板：部分失败不回退）</b>。
     *
     * <p>E30 最初把它写成"整组一个事务、任何一行失败全部回退"，理由是"换一半的模块
     * 在车间装不出来"。客户否掉了这个理由：真实换型里"4 个件到了、第 5 个件没到"
     * 是常态，回退等于把已经装好的 4 个拆下来，而人要的是"先换能换的，剩下的缺料清单"。
     *
     * <p>因此这里的语义改成：<b>请求级校验整体拒（一行都不动）；执行级失败逐行独立</b>。
     * <ul>
     *   <li>请求级（组是否存在、视图是否同树、映射是否是本组成员、原子组是否覆盖全行）——
     *       在动库之前一次判完，任何一条不成立就 0 行改动、整体失败。
     *       这些是"你给的单子本身不对"，不是"执行中出了意外"。</li>
     *   <li>执行级（行被删了、替代件没发布、会成环、当量非法）—— 逐行 try/catch，
     *       失败记进 {@code failures} 并继续下一行；已成功的行不回退。</li>
     * </ul>
     * 单行写入只碰 {@code bom_line} 一行，没有跨表一致性要求，自动提交即可；
     * 若套上外层事务，"不回退"就成了一句空话 —— 异常一出，前面的行照样被回滚。
     */
    @Override
    public SubstituteExecResultVO execute(ExecuteSubstitutionCmd cmd) {
        try (var scope = auditService.scope()) {
            SubstituteExecResultVO r = doExecute(cmd);
            auditService.human("EXECUTE_SUBSTITUTE", AclTargets.BOM, r.structureId(), null,
                    kv("groupId", r.groupId(), "groupCode", r.groupCode(),
                            "lineCount", r.lineCount(), "requested", r.requestedCount(),
                            "failed", r.failedCount(), "remark", cmd == null ? null : cmd.remark(),
                            // ★ 逐行明细必须进审计：BOM 行本身只留得下"现在是谁"，
                            //   留不下"上一次是被哪次执行换掉的"。半年后问"为什么这行是 B 不是 A"
                            //   能回答的唯一地方就是这里。
                            "detail", r.lines().stream()
                                    .map(l -> l.lineNumber() + ":" + l.fromPartNumber()
                                            + "→" + l.toPartNumber()
                                            + "(" + l.fromQuantity() + "→" + l.toQuantity() + ")")
                                    .collect(java.util.stream.Collectors.joining(",")),
                            // 失败也进审计：只记成功的那些，事后看审计会以为"整组都换好了"
                            "failures", r.failures().stream()
                                    .map(f -> f.lineNumber() + ":→" + f.substitutePartId()
                                            + "(" + f.code() + " " + f.message() + ")")
                                    .collect(java.util.stream.Collectors.joining(","))));
            return r;
        }
    }

    /**
     * Replaces the source lines of a group by its substitutes, converting quantities. The mapping is
     * validated as a whole first; after that a line that cannot be replaced is reported and the
     * others continue.
     */
    private SubstituteExecResultVO doExecute(ExecuteSubstitutionCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        if (cmd == null || cmd.groupId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "执行成组替代必须指定 groupId");
        }
        BomSubstituteGroup g = groupMapper.selectById(cmd.groupId());
        if (g == null || !Objects.equals(g.getTenantId(), tenantId)
                || !Objects.equals(g.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID, "成组替代组不存在：" + cmd.groupId());
        }
        if (cmd.structureId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "必须指定 structureId：同一父件版本下有设计 / 制造等多个视图，"
                            + "猜错一个就是默默改掉车间的投产结构");
        }
        BomStructure structure = structureService.require(cmd.structureId());
        // ★ 组挂在某个父件版本下，执行目标必须是同一个父件版本的结构。
        //   不判这一条的话，A 产品的替代组能执行到 B 产品的 BOM 上，
        //   而且每一行单看都"在组里"，没有任何一处会报错。
        if (!Objects.equals(structure.getParentPartRevisionId(), g.getParentPartRevisionId())) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "组「" + g.getName() + "」挂在父件版本 " + g.getParentPartRevisionId()
                            + " 下，与目标结构（父件版本 " + structure.getParentPartRevisionId()
                            + "）不是同一棵树");
        }
        structureService.assertEditable(structure.getId());

        // ---- 成员：两侧各取一次，不在循环里查 ----
        List<BomSubstituteGroupMember> members = groupMemberMapper.selectList(
                Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                        .eq(BomSubstituteGroupMember::getGroupId, g.getId()));
        Map<Long, BomSubstituteGroupMember> sourceByLine = new LinkedHashMap<>();
        Set<Long> subPartIds = new LinkedHashSet<>();
        for (BomSubstituteGroupMember m : members) {
            if (SIDE_SOURCE.equalsIgnoreCase(m.getMemberSide())) {
                if (m.getBomLineId() != null) {
                    sourceByLine.put(m.getBomLineId(), m);
                }
            } else if (SIDE_SUBSTITUTE.equalsIgnoreCase(m.getMemberSide())) {
                if (m.getPartId() != null) {
                    subPartIds.add(m.getPartId());
                }
            }
        }
        if (sourceByLine.isEmpty()) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "组「" + g.getName() + "」没有原料侧成员，无法执行");
        }
        if (subPartIds.isEmpty()) {
            throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                    "组「" + g.getName() + "」没有替代侧成员，无法执行");
        }

        // ---- 映射：不给就只在"唯一替代件"时自动全行映射 ----
        List<ExecuteSubstitutionCmd.SubstituteLineMapping> mappings =
                cmd.mappings() == null ? List.of() : cmd.mappings();
        if (mappings.isEmpty()) {
            if (subPartIds.size() != 1) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "组「" + g.getName() + "」的替代侧有 " + subPartIds.size()
                                + " 个件，必须逐行给出映射（mappings），不能由系统挑一个");
            }
            Long only = subPartIds.iterator().next();
            mappings = sourceByLine.keySet().stream()
                    .map(lineId -> new ExecuteSubstitutionCmd.SubstituteLineMapping(lineId, only))
                    .toList();
        }
        Set<Long> seen = new HashSet<>();
        for (ExecuteSubstitutionCmd.SubstituteLineMapping mp : mappings) {
            if (mp == null || mp.sourceLineId() == null || mp.substitutePartId() == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "每条映射都要给出 sourceLineId 与 substitutePartId");
            }
            if (!sourceByLine.containsKey(mp.sourceLineId())) {
                throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                        "行 " + mp.sourceLineId() + " 不是组「" + g.getName() + "」的原料侧成员");
            }
            if (!subPartIds.contains(mp.substitutePartId())) {
                throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                        "物料 " + mp.substitutePartId() + " 不是组「" + g.getName() + "」的替代侧成员");
            }
            if (!seen.add(mp.sourceLineId())) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "同一行 " + mp.sourceLineId() + " 在映射里出现了多次");
            }
        }

        // ★ 闸门本体：原子组要求映射覆盖全部原料行。部分换 = 拒绝（UC-BOM-05 AC-3）
        //   ★ 这是"请求级"校验，仍然整体拒 —— 客户拍板的"不回退"是执行期语义，
        //     不是"允许交一张残缺的单子"。缺行意味着调用方认错了组，
        //     逐行执行只会把错的那半张单子做进 BOM。
        assertAtomicComplete(g.getId(), seen);

        // ---- 逐行落库：逐行独立成败，失败不回退已成功的行 ----
        Long parentPartId = lookup.requireRevision(structure.getParentPartRevisionId()).getPartId();
        List<SubstituteExecResultVO.SubstituteExecLineVO> out = new ArrayList<>();
        List<SubstituteExecResultVO.SubstituteExecFailureVO> failures = new ArrayList<>();
        for (ExecuteSubstitutionCmd.SubstituteLineMapping mp : mappings) {
            String lineNo = null;
            try {
                BomLine line = bomLineMapper.selectById(mp.sourceLineId());
                if (line == null || !Objects.equals(line.getTenantId(), tenantId)
                        || !Objects.equals(line.getDeletedAt(), 0L)) {
                    throw BizException.of(ErrorCode.BOM_LINE_NOT_FOUND, "BOM 行不存在：" + mp.sourceLineId());
                }
                lineNo = line.getLineNumber();
                // 组的原料行可能是"另一个视图"里的同名行：父件版本对得上，结构不一定对得上
                if (!Objects.equals(line.getStructureId(), structure.getId())) {
                    throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                            "行 " + line.getId() + " 属于结构 " + line.getStructureId()
                                    + "，不在本次执行的目标结构 " + structure.getId() + " 上");
                }

                Part sub = lookup.requirePart(mp.substitutePartId());
                Long subRevId = lookup.resolveLatestRevisionId(sub.getId());
                if (subRevId == null) {
                    throw BizException.of(ErrorCode.BOM_CHILD_NOT_RELEASED,
                            "替代件 " + sub.getPartNumber() + " 没有任何大版本，不能进 BOM");
                }
                PartRevision subRev = lookup.requireRevision(subRevId);
                if (!"RELEASED".equalsIgnoreCase(subRev.getStateCode())) {
                    throw BizException.of(ErrorCode.BOM_CHILD_NOT_RELEASED,
                            "替代件 " + sub.getPartNumber() + " 当前状态为 " + subRev.getStateCode()
                                    + "，只有已发布（RELEASED）的物料能作为子件写入 BOM"
                                    + "（闸门表 docs/09 S5）");
                }
                closureService.assertNoCycle(structure.getViewCode(), parentPartId, sub.getId());

                // 当量换算：两侧成员各带一个 quantity（默认 1），换的是"1 个原件的替换用量"
                BigDecimal srcQty = qtyOf(sourceByLine.get(mp.sourceLineId()).getQuantity());
                BigDecimal subQty = qtyOf(substituteQtyOf(members, mp.substitutePartId()));
                if (srcQty.signum() <= 0 || subQty.signum() <= 0) {
                    throw BizException.of(ErrorCode.SUBSTITUTE_INVALID,
                            "当量必须大于 0（原料侧=" + srcQty + " 替代侧=" + subQty + "）");
                }
                BigDecimal oldQty = line.getQuantity() == null ? BigDecimal.ONE : line.getQuantity();
                BigDecimal newQty = oldQty.multiply(subQty)
                        .divide(srcQty, 6, java.math.RoundingMode.HALF_UP)
                        .stripTrailingZeros();

                Long oldPartId = line.getChildPartId();
                Part oldPart = oldPartId == null ? null : lookup.requirePart(oldPartId);
                line.setChildPartId(sub.getId());
                // ★ 精确引用替换后仍然精确：已发布基线锁的是"某个具体版本"，
                //   换成"跟随最新"会让基线跟着别人升版漂移，快照也就失去了意义
                line.setChildRevisionId(line.getChildRevisionId() != null ? subRevId : null);
                line.setResolvedRevisionId(subRevId);
                line.setQuantity(newQty);
                if (StringUtils.hasText(sub.getUnit())) {
                    line.setUnit(sub.getUnit());
                }
                line.setUpdatedBy(UserContext.get());
                bomLineMapper.updateById(line);

                out.add(new SubstituteExecResultVO.SubstituteExecLineVO(
                        line.getId(), line.getLineNumber(),
                        oldPartId, oldPart == null ? null : oldPart.getPartNumber(),
                        sub.getId(), sub.getPartNumber(),
                        oldQty, newQty));
            } catch (BizException e) {
                // 业务上这行换不了（没发布 / 会成环 / 当量非法 / 行没了）——记下来，继续下一行
                failures.add(new SubstituteExecResultVO.SubstituteExecFailureVO(
                        mp.sourceLineId(), lineNo, mp.substitutePartId(), e.getCode(), e.getMessage()));
                log.warn("成组替代逐行失败（不回退，继续下一行）：group={} line={} part={} code={} msg={}",
                        g.getGroupCode(), mp.sourceLineId(), mp.substitutePartId(), e.getCode(), e.getMessage());
            } catch (RuntimeException e) {
                // 非业务异常（如某行触发唯一索引冲突）同样只影响这一行。
                // ★ 不把整批中止：车间要的是"还有哪几行没换成"，不是"整个操作重来一次"。
                failures.add(new SubstituteExecResultVO.SubstituteExecFailureVO(
                        mp.sourceLineId(), lineNo, mp.substitutePartId(), null,
                        String.valueOf(e.getMessage())));
                log.error("成组替代逐行异常（不回退，继续下一行）：group={} line={} part={}",
                        g.getGroupCode(), mp.sourceLineId(), mp.substitutePartId(), e);
            }
        }

        // 内容变了 → 指纹作废 + 重算计数（与加行/改行同一套收尾，不多不少）。
        // 一行都没成功时不做：那时结构内容没变，重算计数纯属白跑一遍全树。
        if (!out.isEmpty()) {
            fingerprintService.markDirty(structure.getId());
            treeService.refreshCounters(structure.getId());
        }

        return new SubstituteExecResultVO(g.getId(), g.getGroupCode(), g.getName(),
                structure.getId(), out.size(), mappings.size(), failures.size(), out, failures);
    }

    /**
     * 当量取值：NULL 视为 1（DDL 默认 1，但存量数据里可能存了 NULL）。
     *
     * <p><b>0 与负数不在这里兜成 1</b>：那样会把"填错当量"变成"悄悄按 1:1 换"，
     * 而 1:1 恰恰是大部分情况下的正确值，错了也没人会发现。
     * 原样透传给上面的「当量必须大于 0」校验去拒。
     */
    private BigDecimal qtyOf(BigDecimal q) {
        return q == null ? BigDecimal.ONE : q;
    }

    private BigDecimal substituteQtyOf(List<BomSubstituteGroupMember> members, Long partId) {
        for (BomSubstituteGroupMember m : members) {
            if (SIDE_SUBSTITUTE.equalsIgnoreCase(m.getMemberSide()) && partId.equals(m.getPartId())) {
                return m.getQuantity();
            }
        }
        return BigDecimal.ONE;
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /**
     * 把无序对 (a,b) 规范化成有序对 (low,high)。
     *
     * <p><b>全项目只有这一处做这件事，是有意的</b>：
     * {@code uk_part_alt(part_low_id, part_high_id, deleted_at)} 只有在
     * "两侧顺序恒定"的前提下才等于"同一对物料只存一条"。
     * 只要有一个写入入口忘了规范化，"A 可用 B 替代"与"B 可用 A 替代"就会各存一条，
     * 而后果不是报错，是<b>反查时少一半结果</b>——最难查的那类问题。
     * 所以规范化必须收敛到单一函数，任何新增写入通道都要调它，不要自己写 min/max。
     */
    private long[] normalizePair(Long a, Long b) {
        return a < b ? new long[]{a, b} : new long[]{b, a};
    }

    private BomLine requireLine(long tenantId, Long bomLineId) {
        BomLine line = bomLineMapper.selectById(bomLineId);
        if (line == null || !Objects.equals(line.getTenantId(), tenantId)
                || !Objects.equals(line.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.BOM_LINE_NOT_FOUND, "BOM 行不存在：" + bomLineId);
        }
        return line;
    }

    private Long requirePartArg(Long partId, String msg) {
        if (partId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, msg);
        }
        lookup.requirePart(partId);   // 不存在会抛 PART_NOT_FOUND，比外键缺失的报错可读
        return partId;
    }

    private Long parentRevisionOf(long tenantId, Long structureId) {
        BomStructure s = structureMapper.selectById(structureId);
        if (s == null || !Objects.equals(s.getTenantId(), tenantId)
                || !Objects.equals(s.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.BOM_STRUCTURE_NOT_FOUND, "BOM 结构不存在：" + structureId);
        }
        return s.getParentPartRevisionId();
    }

    private String defaultType(String t) {
        return StringUtils.hasText(t) ? t.toUpperCase() : "EQUIVALENT";
    }

    private Integer nextMemberSort(Long groupId, String side) {
        List<BomSubstituteGroupMember> exist = groupMemberMapper.selectList(
                Wrappers.<BomSubstituteGroupMember>lambdaQuery()
                        .eq(BomSubstituteGroupMember::getGroupId, groupId)
                        .eq(BomSubstituteGroupMember::getMemberSide, side));
        int max = 0;
        for (BomSubstituteGroupMember m : exist) {
            if (m.getSortOrder() != null && m.getSortOrder() > max) {
                max = m.getSortOrder();
            }
        }
        // 步长 10 与 bom_line 的行号策略一致：留出中间插入的余地
        return max + 10;
    }

    private SubstituteVO toLineVO(BomSubstitute e) {
        Part p = safePart(e.getSubstitutePartId());
        return new SubstituteVO(
                e.getId(), KIND_LINE, e.getBomLineId(), null, null, null, null,
                e.getSubstitutePartId(),
                p == null ? null : p.getPartNumber(),
                p == null ? null : p.getName(),
                p == null ? null : p.getUnit(),
                e.getSubstituteType(), e.getQuantity(), e.getUnit(),
                e.getPriority(), e.getEnabled(), e.getRemark(), null,
                p == null ? null : p.getAvailability(), null);
    }

    /** View of a stored pair as seen from {@code originPartId}. */
    private SubstituteVO toGlobalVO(PartAlternate e, Long originPartId) {
        // 对外的"替代件"是**另一个**物料 —— 存储是有序对，所以要先判断自己是哪一侧。
        // 这一行是"无序对"这个存储技巧唯一需要付代价的地方，写清楚免得后人看错。
        //
        // ★ originPartId 是本次查询的起点。没有它就无法判断"另一个"是谁：
        //   固定取 part_high_id 时，从大 id 那一侧查询会返回"自己替代自己"。
        Long other;
        if (originPartId != null && Objects.equals(e.getPartLowId(), originPartId)) {
            other = e.getPartHighId();
        } else if (originPartId != null && Objects.equals(e.getPartHighId(), originPartId)) {
            other = e.getPartLowId();
        } else {
            other = e.getPartHighId();
        }
        Part p = other == null ? null : safePart(other);
        return new SubstituteVO(
                e.getId(), KIND_GLOBAL, null, null, null, null, null,
                other,
                p == null ? null : p.getPartNumber(),
                p == null ? null : p.getName(),
                p == null ? null : p.getUnit(),
                e.getAlternateType(), e.getAlternateQuantity(), null,
                null, e.getEnabled(), e.getRemark(), e.getSourcePartId(),
                p == null ? null : p.getAvailability(), null);
    }

    private SubstituteVO toGroupVO(BomSubstituteGroup g, BomSubstituteGroupMember m) {
        Part p = m.getPartId() == null ? null : safePart(m.getPartId());
        return new SubstituteVO(
                m.getId(), KIND_GROUP, m.getBomLineId(), g.getId(),
                g.getGroupCode(), g.getName(), m.getMemberSide(),
                m.getPartId(),
                p == null ? null : p.getPartNumber(),
                p == null ? null : p.getName(),
                p == null ? null : p.getUnit(),
                null, m.getQuantity(), m.getUnit(),
                null, Boolean.TRUE, null, null,
                p == null ? null : p.getAvailability(), null);
    }

    private Part safePart(Long id) {
        if (id == null) {
            return null;
        }
        Map<Long, Part> m = lookup.partsByIds(List.of(id));
        return m.get(id);
    }
}
