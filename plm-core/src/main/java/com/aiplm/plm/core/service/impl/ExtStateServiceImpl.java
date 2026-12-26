package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.domain.SysObjectExtState;
import com.aiplm.plm.core.domain.SysRefDomain;
import com.aiplm.plm.core.dto.ExtStateVO;
import com.aiplm.plm.core.dto.SaveExtStateCmd;
import com.aiplm.plm.core.mapper.SysObjectExtStateMapper;
import com.aiplm.plm.core.mapper.SysRefDomainMapper;
import com.aiplm.plm.core.service.ExtStateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * State of our objects as reported by external systems. It is stored next to our own state and
 * never overwrites it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExtStateServiceImpl implements ExtStateService {

    private static final Set<String> OWNER_TYPES = Set.of(
            "PART", "PART_REVISION", "PART_ITERATION", "DOC_REVISION", "SUPPLIER");

    private final SysObjectExtStateMapper stateMapper;
    private final SysRefDomainMapper domainMapper;
    private final AclService aclService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExtStateVO upsert(SaveExtStateCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        String ownerType = requireOwnerType(cmd.ownerType());
        if (cmd.ownerId() == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "挂载方 id 不能为空");
        }
        String domainCode = cmd.domainCode().trim().toUpperCase();
        SysRefDomain domain = domainMapper.selectOne(Wrappers.<SysRefDomain>lambdaQuery()
                .eq(SysRefDomain::getTenantId, tenantId)
                .eq(SysRefDomain::getDomainCode, domainCode)
                .eq(SysRefDomain::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (domain == null) {
            throw BizException.of(ErrorCode.REF_DOMAIN_NOT_REGISTERED,
                    "外部域未登记：" + domainCode);
        }

        SysObjectExtState exist = stateMapper.selectOne(Wrappers.<SysObjectExtState>lambdaQuery()
                .eq(SysObjectExtState::getTenantId, tenantId)
                .eq(SysObjectExtState::getOwnerType, ownerType)
                .eq(SysObjectExtState::getOwnerId, cmd.ownerId())
                .eq(SysObjectExtState::getDomainCode, domainCode)
                .last("LIMIT 1"));

        if (exist == null) {
            SysObjectExtState e = new SysObjectExtState();
            e.setTenantId(tenantId);
            e.setOwnerType(ownerType);
            e.setOwnerId(cmd.ownerId());
            e.setDomainCode(domainCode);
            applyFields(e, cmd);
            e.setCreatedBy(UserContext.get());
            e.setUpdatedBy(UserContext.get());
            stateMapper.insert(e);
            return toVO(e, domain.getName());
        }
        // 覆盖式更新：外部事实只有当前值。注意**只动本域这一行** ——
        // 这就是"两个事实并存"的技术落点：ERP 的同步只写 domain_code='ERP' 那条，
        // 质量域的投影、以及 PLM 自己状态列，都不会被碰。
        applyFields(exist, cmd);
        exist.setUpdatedBy(UserContext.get());
        stateMapper.updateById(exist);
        return toVO(exist, domain.getName());
    }

    @Override
    public List<ExtStateVO> listByOwner(String ownerType, Long ownerId) {
        String t = requireOwnerType(ownerType);
        List<SysObjectExtState> rows = stateMapper.selectList(Wrappers
                .<SysObjectExtState>lambdaQuery()
                .eq(SysObjectExtState::getTenantId, TenantContext.get())
                .eq(SysObjectExtState::getOwnerType, t)
                .eq(SysObjectExtState::getOwnerId, ownerId)
                .orderByAsc(SysObjectExtState::getDomainCode));
        Map<String, String> names = domainNameMap();
        return rows.stream().map(r -> toVO(r, names.get(r.getDomainCode()))).toList();
    }

    @Override
    public Map<Long, List<ExtStateVO>> mapByOwners(String ownerType, Collection<Long> ownerIds) {
        Map<Long, List<ExtStateVO>> out = new LinkedHashMap<>();
        if (ownerIds == null || ownerIds.isEmpty()) {
            return out;
        }
        String t = requireOwnerType(ownerType);
        List<SysObjectExtState> rows = stateMapper.selectList(Wrappers
                .<SysObjectExtState>lambdaQuery()
                .eq(SysObjectExtState::getTenantId, TenantContext.get())
                .eq(SysObjectExtState::getOwnerType, t)
                .in(SysObjectExtState::getOwnerId, ownerIds)
                .orderByAsc(SysObjectExtState::getDomainCode));
        Map<String, String> names = domainNameMap();
        for (SysObjectExtState r : rows) {
            out.computeIfAbsent(r.getOwnerId(), k -> new ArrayList<>())
                    .add(toVO(r, names.get(r.getDomainCode())));
        }
        return out;
    }

    @Override
    public Map<Long, List<ExtStateVO>> blockingStates(String ownerType, Collection<Long> ownerIds) {
        Map<Long, List<ExtStateVO>> out = new LinkedHashMap<>();
        if (ownerIds == null || ownerIds.isEmpty()) {
            return out;
        }
        String t = requireOwnerType(ownerType);
        List<SysObjectExtState> rows = stateMapper.selectList(Wrappers
                .<SysObjectExtState>lambdaQuery()
                .eq(SysObjectExtState::getTenantId, TenantContext.get())
                .eq(SysObjectExtState::getOwnerType, t)
                .in(SysObjectExtState::getOwnerId, ownerIds)
                .eq(SysObjectExtState::getIsBlocking, true));
        Map<String, String> names = domainNameMap();
        for (SysObjectExtState r : rows) {
            // 有效期也参与判断：外部状态常有起止（"从 2026-06-01 起停用"）。
            // 只按 is_blocking 过滤会让未来的停用提前生效。
            if (!inValidPeriod(r, LocalDateTime.now())) {
                continue;
            }
            out.computeIfAbsent(r.getOwnerId(), k -> new ArrayList<>())
                    .add(toVO(r, names.get(r.getDomainCode())));
        }
        return out;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String ownerType, Long ownerId, String domainCode) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        int n = stateMapper.delete(Wrappers.<SysObjectExtState>lambdaQuery()
                .eq(SysObjectExtState::getTenantId, TenantContext.get())
                .eq(SysObjectExtState::getOwnerType, requireOwnerType(ownerType))
                .eq(SysObjectExtState::getOwnerId, ownerId)
                .eq(SysObjectExtState::getDomainCode, domainCode.toUpperCase()));
        if (n == 0) {
            throw BizException.of(ErrorCode.EXT_STATE_NOT_FOUND,
                    "外部状态投影不存在：" + ownerType + "/" + ownerId + "/" + domainCode);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        SysObjectExtState e = stateMapper.selectById(id);
        if (e == null || !Objects.equals(e.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.EXT_STATE_NOT_FOUND, "外部状态投影不存在：" + id);
        }
        stateMapper.deleteById(id);
    }

    // ------------------------------------------------------------------

    private void applyFields(SysObjectExtState e, SaveExtStateCmd cmd) {
        e.setStateCode(cmd.stateCode().trim());
        e.setStateLabel(cmd.stateLabel());
        e.setIsBlocking(Boolean.TRUE.equals(cmd.isBlocking()));
        e.setValidFrom(cmd.validFrom());
        e.setValidTo(cmd.validTo());
        e.setSyncedAt(LocalDateTime.now());
        e.setRemark(cmd.remark());
    }

    /**
     * 有效期判断。边界取闭区间：{@code validFrom} 当天就算生效 ——
     * 这与生效性（EffectivityRules）的口径一致，避免同一个系统里两种时间语义。
     * 两个端点都为 null 表示"长期有效"。
     */
    private boolean inValidPeriod(SysObjectExtState r, LocalDateTime now) {
        if (r.getValidFrom() != null && now.isBefore(r.getValidFrom())) {
            return false;
        }
        return r.getValidTo() == null || !now.isAfter(r.getValidTo());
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

    private ExtStateVO toVO(SysObjectExtState e, String domainName) {
        return new ExtStateVO(
                e.getId(), e.getOwnerType(), e.getOwnerId(), e.getDomainCode(), domainName,
                e.getStateCode(), e.getStateLabel(), e.getIsBlocking(),
                e.getValidFrom(), e.getValidTo(), e.getSyncedAt(), e.getRemark());
    }
}
