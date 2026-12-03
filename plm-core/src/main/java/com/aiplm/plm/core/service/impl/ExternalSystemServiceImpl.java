package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysExternalSystem;
import com.aiplm.plm.core.dto.ExternalSystemVO;
import com.aiplm.plm.core.mapper.SysExternalSystemMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.ExternalSystemService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 外部系统注册（P1.5）。
 *
 * <p>★ 这个服务里最容易写错、且错了之后最难查的一行是
 * {@code authSecret} 的更新语义 —— 详见接口注释：
 * 界面上那个框永远是空的（值不下发），把 null 当"清空"来实现，
 * 结果是每次改个名称都把密钥抹掉，而故障表现为"集成突然 401"，
 * 排查方向一路指向"对方系统的口令是不是改了"。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExternalSystemServiceImpl implements ExternalSystemService {

    private static final List<String> AUTH_TYPES = List.of("NONE", "BASIC", "TOKEN", "OAUTH2");

    /** API = 接口直连；FILE = 文件级交换（接口未开放时的降级，UC-INT-01 AC-5） */
    private static final List<String> EXCHANGE_TYPES = List.of("API", "FILE");

    private static final List<String> OUTBOUND_TYPES = List.of("PART_MASTER", "BOM");

    private final SysExternalSystemMapper systemMapper;
    private final AclService aclService;

    @Override
    public List<ExternalSystemVO> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return systemMapper.selectList(Wrappers.<SysExternalSystem>lambdaQuery()
                        .eq(SysExternalSystem::getTenantId, TenantContext.get())
                        .eq(SysExternalSystem::getDeletedAt, 0L)
                        .orderByAsc(SysExternalSystem::getId))
                .stream().map(this::toVO).toList();
    }

    @Override
    public ExternalSystemVO detail(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return toVO(requireSystem(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExternalSystemVO create(CreateExternalSystemCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        if (cmd == null || !StringUtils.hasText(cmd.sysCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "系统编码不能为空");
        }
        String exchangeType = normExchangeType(cmd.exchangeType());
        // ★ 文件级交换没有服务地址（它的"地址"是交换目录），API 模式才必须给
        if ("API".equals(exchangeType) && !StringUtils.hasText(cmd.baseUrl())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "服务地址不能为空");
        }
        requireKnownAuthType(cmd.authType());
        Long dup = systemMapper.selectCount(Wrappers.<SysExternalSystem>lambdaQuery()
                .eq(SysExternalSystem::getTenantId, tenantId)
                .eq(SysExternalSystem::getSysCode, cmd.sysCode().trim())
                .eq(SysExternalSystem::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.REF_DUPLICATED, "外部系统编码已存在：" + cmd.sysCode());
        }

        SysExternalSystem s = new SysExternalSystem();
        s.setTenantId(tenantId);
        s.setSysCode(cmd.sysCode().trim());
        s.setName(StringUtils.hasText(cmd.name()) ? cmd.name().trim() : cmd.sysCode().trim());
        s.setBaseUrl(StringUtils.hasText(cmd.baseUrl()) ? cmd.baseUrl().trim() : "file://exchange");
        s.setExchangeType(exchangeType);
        s.setExchangeDir(StringUtils.hasText(cmd.exchangeDir()) ? cmd.exchangeDir().trim() : null);
        s.setOutboundBizTypes(normOutbound(cmd.outboundBizTypes()));
        s.setInboundEnabled(Boolean.TRUE.equals(cmd.inboundEnabled()));
        s.setAuthType(StringUtils.hasText(cmd.authType()) ? cmd.authType().trim().toUpperCase() : "NONE");
        s.setAuthUsername(cmd.authUsername());
        // ★ 非 NONE 的认证方式必须有凭证：没有凭证的注册只会让"为什么连不上"更晚被发现，
        //   而那时的报错是 401，指向不到"你当初就没配密钥"
        if (!"NONE".equals(s.getAuthType()) && !StringUtils.hasText(cmd.authSecret())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "认证方式为 " + s.getAuthType() + " 时必须给出凭证（authSecret）");
        }
        s.setAuthSecret(cmd.authSecret());
        s.setDescription(cmd.description());
        s.setEnabled(Boolean.TRUE);
        s.setCreatedBy(userId);
        s.setUpdatedBy(userId);
        s.setDeletedAt(0L);
        systemMapper.insert(s);
        return toVO(s);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExternalSystemVO update(Long id, UpdateExternalSystemCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        SysExternalSystem s = requireSystem(id);

        if (StringUtils.hasText(cmd.name())) {
            s.setName(cmd.name().trim());
        }
        if (StringUtils.hasText(cmd.baseUrl())) {
            s.setBaseUrl(cmd.baseUrl().trim());
        }
        if (StringUtils.hasText(cmd.authType())) {
            requireKnownAuthType(cmd.authType());
            s.setAuthType(cmd.authType().trim().toUpperCase());
        }
        if (cmd.authUsername() != null) {
            s.setAuthUsername(cmd.authUsername());
        }
        // ★★ null = 不改；空串 = 显式清空。这一行写反就会"改个名称把密钥抹掉"
        if (cmd.authSecret() != null) {
            s.setAuthSecret(cmd.authSecret().isEmpty() ? null : cmd.authSecret());
        }
        if (!"NONE".equalsIgnoreCase(s.getAuthType()) && !StringUtils.hasText(s.getAuthSecret())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "认证方式为 " + s.getAuthType() + " 时不能把凭证清掉");
        }
        if (cmd.description() != null) {
            s.setDescription(cmd.description());
        }
        if (StringUtils.hasText(cmd.exchangeType())) {
            s.setExchangeType(normExchangeType(cmd.exchangeType()));
        }
        if (cmd.exchangeDir() != null) {
            s.setExchangeDir(cmd.exchangeDir().isBlank() ? null : cmd.exchangeDir().trim());
        }
        if (cmd.outboundBizTypes() != null) {
            s.setOutboundBizTypes(normOutbound(cmd.outboundBizTypes()));
        }
        if (cmd.inboundEnabled() != null) {
            s.setInboundEnabled(cmd.inboundEnabled());
        }
        if ("API".equals(s.getExchangeType()) && !String.valueOf(s.getBaseUrl()).matches("(?i)^https?://.+")) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "接口直连（API）模式需要 http(s) 服务地址：" + s.getBaseUrl());
        }
        // ★ sysCode 刻意不接受修改：integration_log 记着它，改名等于让历史日志指向不存在的编码
        s.setUpdatedBy(UserContext.get());
        systemMapper.updateById(s);
        // updateById 跳过 null 字段 —— "清空交换目录 / 不再接收下发"必须显式 SET（同 delete 里的说明）
        systemMapper.update(null, Wrappers.<SysExternalSystem>lambdaUpdate()
                .eq(SysExternalSystem::getId, s.getId())
                .set(SysExternalSystem::getExchangeDir, s.getExchangeDir())
                .set(SysExternalSystem::getOutboundBizTypes, s.getOutboundBizTypes()));
        return toVO(s);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        requireSystem(id);
        // ★ 连凭证一起抹掉再软删：留着一台"已删除系统"的密钥在库里没有任何用途，
        //   而它仍然是一次拖库就能拿到的东西。
        //
        // ★★ 必须用 UpdateWrapper 显式 SET，不能用 updateById(entity)：
        //   MyBatis-Plus 默认的字段策略是 NOT_NULL，updateById 会**跳过值为 null 的字段**，
        //   于是 setAuthSecret(null) 根本不进 SQL —— 写完之后密钥还在库里，
        //   而接口那一侧已经查不到这台系统了，看起来删得很干净。
        //   这是本项目第二次撞上"置 null 不生效"（第一次是 IBA 三态覆写），
        //   凡是"要把一列改成 NULL"都必须走显式 SET。
        systemMapper.update(null, Wrappers.<SysExternalSystem>lambdaUpdate()
                .eq(SysExternalSystem::getId, id)
                .set(SysExternalSystem::getAuthSecret, null)
                .set(SysExternalSystem::getDeletedAt, System.currentTimeMillis()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ExternalSystemVO setEnabled(Long id, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        SysExternalSystem s = requireSystem(id);
        s.setEnabled(enabled);
        s.setUpdatedBy(UserContext.get());
        systemMapper.updateById(s);
        return toVO(s);
    }

    // ==================== 内部 ====================

    private SysExternalSystem requireSystem(Long id) {
        SysExternalSystem s = systemMapper.selectOne(Wrappers.<SysExternalSystem>lambdaQuery()
                .eq(SysExternalSystem::getTenantId, TenantContext.get())
                .eq(SysExternalSystem::getId, id)
                .eq(SysExternalSystem::getDeletedAt, 0L));
        if (s == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "外部系统不存在：" + id);
        }
        return s;
    }

    private static String normExchangeType(String t) {
        String v = StringUtils.hasText(t) ? t.trim().toUpperCase() : "API";
        if (!EXCHANGE_TYPES.contains(v)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "交换方式只能是 " + EXCHANGE_TYPES + "：" + t);
        }
        return v;
    }

    private static String normOutbound(String csv) {
        if (!StringUtils.hasText(csv)) {
            return null;
        }
        List<String> items = java.util.Arrays.stream(csv.split(","))
                .map(String::trim).filter(StringUtils::hasText).map(String::toUpperCase).distinct().toList();
        for (String i : items) {
            if (!OUTBOUND_TYPES.contains(i)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "下发类型只能是 " + OUTBOUND_TYPES + "：" + i);
            }
        }
        return items.isEmpty() ? null : String.join(",", items);
    }

    private void requireKnownAuthType(String authType) {
        if (!StringUtils.hasText(authType)) {
            return;
        }
        if (!AUTH_TYPES.contains(authType.trim().toUpperCase())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "不支持的认证方式：" + authType + "（支持：" + String.join("/", AUTH_TYPES) + "）");
        }
    }

    /**
     * ★ 实体 → VO：**这一层是密钥的唯一出口闸门**。
     * 任何新增的读方法都必须走它，不能图省事直接返回实体。
     */
    private ExternalSystemVO toVO(SysExternalSystem s) {
        boolean has = StringUtils.hasText(s.getAuthSecret());
        String hint = null;
        if (has) {
            String v = s.getAuthSecret();
            hint = "****" + v.substring(Math.max(0, v.length() - 4));
        }
        return new ExternalSystemVO(s.getId(), s.getSysCode(), s.getName(), s.getBaseUrl(),
                s.getAuthType(), s.getAuthUsername(), s.getEnabled(), s.getDescription(), has, hint,
                s.getExchangeType(), s.getExchangeDir(), s.getOutboundBizTypes(), s.getInboundEnabled());
    }
}
