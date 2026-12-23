package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.domain.SysObjectRef;
import com.aiplm.plm.core.domain.SysRefDomain;
import com.aiplm.plm.core.dto.ObjectRefVO;
import com.aiplm.plm.core.dto.RefDomainVO;
import com.aiplm.plm.core.dto.SaveObjectRefCmd;
import com.aiplm.plm.core.dto.SaveRefDomainCmd;
import com.aiplm.plm.core.mapper.SysObjectRefMapper;
import com.aiplm.plm.core.mapper.SysRefDomainMapper;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ObjectRefService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** References to objects in external systems, and the domains they belong to. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ObjectRefServiceImpl implements ObjectRefService {

    /** 允许作为"挂载方"的对象类型。收窄它是为了挡住"随便拿个 id 来挂" */
    private static final Set<String> OWNER_TYPES = Set.of(
            "PART_REVISION", "BOM_LINE", "BOM_STRUCTURE", "DOC_REVISION", "CHANGE_ITEM");

    private final SysRefDomainMapper domainMapper;
    private final SysObjectRefMapper refMapper;
    private final CapabilityService capabilityService;
    private final ObjectMapper json = new ObjectMapper();
    private final AclService aclService;

    @Override
    public List<RefDomainVO> listDomains(boolean onlyAvailable) {
        List<SysRefDomain> rows = domainMapper.selectList(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getTenantId, TenantContext.get())
                .eq(SysRefDomain::getDeletedAt, 0L)
                .orderByAsc(SysRefDomain::getDomainCode));
        Set<String> effective = capabilityService.effectiveCodes();
        List<RefDomainVO> out = new ArrayList<>(rows.size());
        for (SysRefDomain d : rows) {
            RefDomainVO vo = toDomainVO(d, effective);
            if (onlyAvailable && !Boolean.TRUE.equals(vo.available())) {
                continue;
            }
            out.add(vo);
        }
        return out;
    }

    @Override
    public List<ObjectRefVO> listByOwner(String ownerType, Long ownerId) {
        requireOwnerType(ownerType);
        List<SysObjectRef> rows = refMapper.selectList(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, TenantContext.get())
                .eq(SysObjectRef::getOwnerType, ownerType.toUpperCase())
                .eq(SysObjectRef::getOwnerId, ownerId)
                .eq(SysObjectRef::getDeletedAt, 0L)
                .orderByDesc(SysObjectRef::getIsPrimary)
                .orderByAsc(SysObjectRef::getSortOrder));
        Map<String, String> domainNames = domainNameMap();
        return rows.stream().map(r -> toVO(r, domainNames)).toList();
    }

    @Override
    public Map<Long, List<ObjectRefVO>> mapByOwners(String ownerType, Collection<Long> ownerIds) {
        Map<Long, List<ObjectRefVO>> out = new LinkedHashMap<>();
        if (ownerIds == null || ownerIds.isEmpty()) {
            return out;
        }
        requireOwnerType(ownerType);
        // 一次 IN 取全：BOM 树逐行查引用会让一次打开变成 N 次往返（与闭包反查同理）
        List<SysObjectRef> rows = refMapper.selectList(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, TenantContext.get())
                .eq(SysObjectRef::getOwnerType, ownerType.toUpperCase())
                .in(SysObjectRef::getOwnerId, ownerIds)
                .eq(SysObjectRef::getDeletedAt, 0L)
                .orderByDesc(SysObjectRef::getIsPrimary)
                .orderByAsc(SysObjectRef::getSortOrder));
        Map<String, String> domainNames = domainNameMap();
        for (SysObjectRef r : rows) {
            out.computeIfAbsent(r.getOwnerId(), k -> new ArrayList<>()).add(toVO(r, domainNames));
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ObjectRefVO save(SaveObjectRefCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        String ownerType = requireOwnerType(cmd.ownerType());
        if (cmd.ownerId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "挂载方 id 不能为空");
        }
        String domainCode = cmd.domainCode().trim().toUpperCase();
        SysRefDomain domain = requireDomain(tenantId, domainCode);
        assertRefTypeAllowed(domain, cmd.refType());
        // 能力未启用的域不允许新挂引用。注意**不删历史引用** ——
        // 关掉"工艺引用"能力时，已经挂好的引用要留着：客户是"先不展示"，不是"清空数据"。
        // 若关能力就删数据，那这个开关没人敢按。
        if (StringUtils.hasText(domain.getCapabilityCode())
                && !capabilityService.isEffective(domain.getCapabilityCode())) {
            throw BizException.of(ErrorCode.CAPABILITY_DISABLED,
                    "外部域「" + domain.getName() + "」依赖的能力 "
                            + domain.getCapabilityCode() + " 当前未启用，暂不能新增引用");
        }

        String refCode = cmd.refCode().trim();
        SysObjectRef dup = refMapper.selectOne(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, tenantId)
                .eq(SysObjectRef::getOwnerType, ownerType)
                .eq(SysObjectRef::getOwnerId, cmd.ownerId())
                .eq(SysObjectRef::getDomainCode, domainCode)
                .eq(SysObjectRef::getRefType, cmd.refType().trim().toUpperCase())
                .eq(SysObjectRef::getRefCode, refCode)
                .eq(SysObjectRef::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (dup != null) {
            // 验收 4 的「重复挂同一路线被拒」就在这里。用先查再插而不是直接靠 uk_obj_ref，
            // 是为了给出人话报错；唯一索引仍然是最终防线（并发下先查再插挡不住）。
            throw BizException.of(ErrorCode.REF_DUPLICATED,
                    "该对象已经挂过这条引用：" + domainCode + "/" + refCode
                            + "。重复挂载会让「这张件用了哪张工艺路线」出现两条记录，反查时无法判断哪条为准");
        }

        SysObjectRef e = new SysObjectRef();
        e.setTenantId(tenantId);
        e.setOwnerType(ownerType);
        e.setOwnerId(cmd.ownerId());
        e.setDomainCode(domainCode);
        e.setRefType(cmd.refType().trim().toUpperCase());
        e.setRefCode(refCode);
        e.setRefName(cmd.refName());
        e.setRefRevision(cmd.refRevision());
        e.setRefUrl(cmd.refUrl());
        e.setSyncState("MANUAL");
        e.setSyncedAt(java.time.LocalDateTime.now());
        e.setIsPrimary(Boolean.TRUE.equals(cmd.isPrimary()));
        e.setSortOrder(cmd.sortOrder() == null ? 100 : cmd.sortOrder());
        e.setRemark(cmd.remark());
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        refMapper.insert(e);

        ensureSinglePrimary(tenantId, ownerType, cmd.ownerId(), domainCode, e);
        return toVO(e, domainNameMap());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ObjectRefVO update(Long id, SaveObjectRefCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        SysObjectRef e = requireRef(tenantId, id);
        // 换 refCode / domainCode / refType 等于换了一个被引用对象，
        // 语义上是"删掉旧的、挂上新的"。允许就地改会让反查的历史变得不可解释
        // （同一个 id 昨天指向 A 路线，今天指向 B 路线，日志里却看不出来）。
        if (StringUtils.hasText(cmd.domainCode())
                && !cmd.domainCode().equalsIgnoreCase(e.getDomainCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "不允许修改引用的域；换域请删除后重新挂载（否则反查历史无法解释）");
        }
        if (StringUtils.hasText(cmd.refCode()) && !cmd.refCode().equals(e.getRefCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "不允许直接把引用改到另一个编码；请删除后重新挂载");
        }
        e.setRefName(cmd.refName() == null ? e.getRefName() : cmd.refName());
        e.setRefRevision(cmd.refRevision() == null ? e.getRefRevision() : cmd.refRevision());
        e.setRefUrl(cmd.refUrl() == null ? e.getRefUrl() : cmd.refUrl());
        e.setRemark(cmd.remark() == null ? e.getRemark() : cmd.remark());
        if (cmd.sortOrder() != null) {
            e.setSortOrder(cmd.sortOrder());
        }
        if (cmd.isPrimary() != null) {
            e.setIsPrimary(cmd.isPrimary());
        }
        e.setUpdatedBy(UserContext.get());
        refMapper.updateById(e);
        ensureSinglePrimary(tenantId, e.getOwnerType(), e.getOwnerId(), e.getDomainCode(), e);
        return toVO(e, domainNameMap());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        SysObjectRef e = requireRef(TenantContext.get(), id);
        int n = refMapper.update(null, Wrappers.<SysObjectRef>lambdaUpdate()
                .eq(SysObjectRef::getId, e.getId())
                .eq(SysObjectRef::getDeletedAt, 0L)
                .set(SysObjectRef::getDeletedAt, System.currentTimeMillis())
                .set(SysObjectRef::getUpdatedBy, UserContext.get()));
        if (n == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND, "引用不存在：" + id);
        }
    }

    @Override
    public List<ObjectRefVO> whereUsed(String domainCode, String refCode) {
        List<SysObjectRef> rows = refMapper.selectList(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, TenantContext.get())
                .eq(SysObjectRef::getDomainCode, domainCode.toUpperCase())
                .eq(SysObjectRef::getRefCode, refCode)
                .eq(SysObjectRef::getDeletedAt, 0L)
                .orderByAsc(SysObjectRef::getOwnerType)
                .orderByAsc(SysObjectRef::getOwnerId));
        Map<String, String> names = domainNameMap();
        return rows.stream().map(r -> toVO(r, names)).toList();
    }

    @Override
    public boolean hasRef(String ownerType, Long ownerId, String domainCode) {
        return refMapper.selectCount(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, TenantContext.get())
                .eq(SysObjectRef::getOwnerType, ownerType.toUpperCase())
                .eq(SysObjectRef::getOwnerId, ownerId)
                .eq(SysObjectRef::getDomainCode, domainCode.toUpperCase())
                .eq(SysObjectRef::getDeletedAt, 0L)) > 0;
    }

    // ------------------------------------------------------------------

    /**
     * 同一对象 + 同一域内最多一个"主引用"。
     *
     * <p>没有做数据库约束，因为"主引用唯一"是<b>业务解释</b>而不是数据完整性：
     * 一张件可以挂 3 条工艺路线，但要能回答"主用的是哪条"。
     * 如果不用主引用表达，而是靠 sortOrder 最小者，那么"顺序"与"主次"
     * 就会混成一个概念 —— 用户拖动排序时会无意中改掉主工艺。
     */
    private void ensureSinglePrimary(long tenantId, String ownerType, Long ownerId,
                                     String domainCode, SysObjectRef current) {
        if (!Boolean.TRUE.equals(current.getIsPrimary())) {
            return;
        }
        refMapper.update(null, Wrappers.<SysObjectRef>lambdaUpdate()
                .eq(SysObjectRef::getTenantId, tenantId)
                .eq(SysObjectRef::getOwnerType, ownerType)
                .eq(SysObjectRef::getOwnerId, ownerId)
                .eq(SysObjectRef::getDomainCode, domainCode)
                .eq(SysObjectRef::getDeletedAt, 0L)
                .ne(SysObjectRef::getId, current.getId())
                .set(SysObjectRef::getIsPrimary, false));
    }

    private SysObjectRef requireRef(long tenantId, Long id) {
        SysObjectRef e = refMapper.selectById(id);
        if (e == null || !Objects.equals(e.getTenantId(), tenantId)
                || !Objects.equals(e.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "引用不存在：" + id);
        }
        return e;
    }

    // ------------------------------------------------------------------
    // 外部域登记（P1.5 引用位的管理面）
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RefDomainVO saveDomain(SaveRefDomainCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        String code = cmd.domainCode() == null ? "" : cmd.domainCode().trim().toUpperCase();
        if (code.isBlank()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "域编码不能为空");
        }
        SysRefDomain exists = domainMapper.selectOne(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getTenantId, tenantId)
                .eq(SysRefDomain::getDomainCode, code)
                .eq(SysRefDomain::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (exists != null) {
            // 域编码会被写进每一行 sys_object_ref.domain_code —— 改它就是批量孤儿值，
            // 与字典编码同款限制（80031）。所以这里只能改"展示用"的字段。
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "域编码已存在：" + code + "（域编码一旦被引用就不允许修改，请新建）");
        }
        SysRefDomain d = new SysRefDomain();
        d.setTenantId(tenantId);
        d.setDomainCode(code);
        d.setName(cmd.name());
        d.setIntegrationMode(org.springframework.util.StringUtils.hasText(cmd.integrationMode())
                ? cmd.integrationMode() : "REFERENCE");
        d.setIsLocalAuthority(Boolean.TRUE.equals(cmd.isLocalAuthority()));
        d.setSysCode(cmd.sysCode());
        d.setRefTypesJson(cmd.refTypesJson());
        d.setCapabilityCode(cmd.capabilityCode());
        d.setEnabled(true);
        d.setDescription(cmd.description());
        d.setDeletedAt(0L);
        domainMapper.insert(d);
        log.info("登记外部域 domainCode={} sysCode={} by={}", code, cmd.sysCode(), UserContext.get());
        return listDomains(false).stream()
                .filter(v -> code.equals(v.domainCode()))
                .findFirst().orElse(null);
    }

    @Override
    public RefDomainVO setDomainEnabled(Long id, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        SysRefDomain d = requireDomainById(tenantId, id);
        if (Boolean.TRUE.equals(d.getIsLocalAuthority()) && !enabled) {
            // ★ 主权方在本库的域不能停用：它不是"指到外面的链接"，数据就在本库。
            //   停掉之后这些引用会变成"指到一个看起来禁用了的地方"，
            //   而正确的动作是走数据清理流程，不是一个开关。
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "该域的数据主权在本库（isLocalAuthority=1），不能停用：" + d.getDomainCode());
        }
        domainMapper.update(null, Wrappers.<SysRefDomain>lambdaUpdate()
                .eq(SysRefDomain::getId, id)
                .eq(SysRefDomain::getTenantId, tenantId)
                .set(SysRefDomain::getEnabled, enabled));
        log.info("外部域启停 domainCode={} enabled={} by={}", d.getDomainCode(), enabled, UserContext.get());
        return listDomains(false).stream().filter(v -> id.equals(v.id())).findFirst().orElse(null);
    }

    @Override
    public void deleteDomain(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        SysRefDomain d = requireDomainById(tenantId, id);
        long used = refMapper.selectCount(Wrappers.<SysObjectRef>lambdaQuery()
                .eq(SysObjectRef::getTenantId, tenantId)
                .eq(SysObjectRef::getDomainCode, d.getDomainCode())
                .eq(SysObjectRef::getDeletedAt, 0L));
        if (used > 0) {
            // ★ 有引用就不许删域。删了之后 sys_object_ref.domain_code 全部变成孤儿值 ——
            //   而这类孤儿值的症状要等到"某张 BOM 显示不出工艺路线"才被发现，
            //   那时已经说不清是域被删了还是引用本来就坏。
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "该域下还有 " + used + " 条引用，不能删除：" + d.getDomainCode()
                            + "（要先清理引用，或停用该域）");
        }
        domainMapper.update(null, Wrappers.<SysRefDomain>lambdaUpdate()
                .eq(SysRefDomain::getId, id)
                .eq(SysRefDomain::getTenantId, tenantId)
                .set(SysRefDomain::getDeletedAt, System.currentTimeMillis()));
        log.info("删除外部域 domainCode={} by={}", d.getDomainCode(), UserContext.get());
    }

    private SysRefDomain requireDomainById(long tenantId, Long id) {
        SysRefDomain d = domainMapper.selectOne(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getId, id)
                .eq(SysRefDomain::getTenantId, tenantId)
                .eq(SysRefDomain::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (d == null) {
            throw BizException.of(ErrorCode.REF_DOMAIN_NOT_REGISTERED, "外部域不存在：" + id);
        }
        return d;
    }

    private SysRefDomain requireDomain(long tenantId, String domainCode) {
        SysRefDomain d = domainMapper.selectOne(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getTenantId, tenantId)
                .eq(SysRefDomain::getDomainCode, domainCode)
                .eq(SysRefDomain::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (d == null) {
            // 报"未登记"而不是"找不到"，因为正确的动作是去登记一个域，不是查数据
            throw BizException.of(ErrorCode.REF_DOMAIN_NOT_REGISTERED,
                    "外部域未登记：" + domainCode + "。要引用一个新系统，先往 sys_ref_domain 登记");
        }
        return d;
    }

    /** 引用的对象类型必须在该域声明的清单里 —— 这是"域能提供什么"的唯一真相 */
    private void assertRefTypeAllowed(SysRefDomain domain, String refType) {
        if (!StringUtils.hasText(refType)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "被引用对象类型不能为空");
        }
        String want = refType.trim().toUpperCase();
        JsonNode arr = parseTypes(domain.getRefTypesJson());
        if (arr == null || arr.isEmpty()) {
            // 清单为空 = 该域还没声明能引用什么。此时放行会让前端出现"能填任意类型"的假象
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "外部域「" + domain.getName() + "」还没有声明可引用的对象类型"
                            + "（sys_ref_domain.ref_types_json 为空）");
        }
        for (JsonNode n : arr) {
            if (n.hasNonNull("code") && want.equalsIgnoreCase(n.get("code").asText())) {
                return;
            }
        }
        throw BizException.of(ErrorCode.PARAM_INVALID,
                "域「" + domain.getName() + "」不支持引用类型 " + refType
                        + "；它支持的是 " + typesToString(arr));
    }

    private JsonNode parseTypes(String jsonText) {
        if (!StringUtils.hasText(jsonText)) {
            return null;
        }
        try {
            JsonNode n = json.readTree(jsonText);
            return n.isArray() ? n : null;
        } catch (Exception e) {
            // 清单 JSON 坏了必须报错而不是当成空 —— 当成空的症状是"突然不能挂引用了"，
            // 用户完全联想不到是配置里少了一个括号
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "sys_ref_domain.ref_types_json 不是合法 JSON：" + e.getMessage());
        }
    }

    private String typesToString(JsonNode arr) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode n : arr) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(n.hasNonNull("code") ? n.get("code").asText() : "?");
        }
        return sb.toString();
    }

    private String requireOwnerType(String ownerType) {
        if (!StringUtils.hasText(ownerType)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "挂载方类型不能为空");
        }
        String t = ownerType.trim().toUpperCase();
        if (!OWNER_TYPES.contains(t)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "不支持的挂载方类型：" + ownerType + "，允许的是 " + OWNER_TYPES);
        }
        return t;
    }

    private Map<String, String> domainNameMap() {
        Map<String, String> m = new HashMap<>();
        for (SysRefDomain d : domainMapper.selectList(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getTenantId, TenantContext.get())
                .eq(SysRefDomain::getDeletedAt, 0L))) {
            m.put(d.getDomainCode(), d.getName());
        }
        return m;
    }

    /** Adds availability and the reason when a domain cannot be used. */
    private RefDomainVO toDomainVO(SysRefDomain d, Set<String> effectiveCaps) {
        boolean capOk = !StringUtils.hasText(d.getCapabilityCode())
                || effectiveCaps.contains(d.getCapabilityCode());
        boolean enabled = Boolean.TRUE.equals(d.getEnabled());
        boolean available = enabled && capOk;
        String reason = null;
        if (!enabled) {
            reason = "该域已被停用";
        } else if (!capOk) {
            reason = "依赖的能力 " + d.getCapabilityCode() + " 未启用";
        }
        return new RefDomainVO(
                d.getId(), d.getDomainCode(), d.getName(), d.getIntegrationMode(),
                d.getIsLocalAuthority(), d.getSysCode(), d.getRefTypesJson(),
                d.getCapabilityCode(), capOk, d.getEnabled(), available, reason,
                d.getDescription());
    }

    private ObjectRefVO toVO(SysObjectRef r, Map<String, String> domainNames) {
        return new ObjectRefVO(
                r.getId(), r.getOwnerType(), r.getOwnerId(), r.getDomainCode(),
                domainNames.get(r.getDomainCode()),
                r.getRefType(), r.getRefCode(), r.getRefName(), r.getRefRevision(),
                r.getRefUrl(), r.getSyncState(), r.getSyncedAt(),
                r.getIsPrimary(), r.getSortOrder(), r.getRemark());
    }
}
