package com.aiplm.plm.core.ai.mcp;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.domain.SysApiKey;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.mapper.SysApiKeyMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * API Key 的签发、吊销与鉴权（PLM-MCP 用；docs/03 §3.4、docs/07 UC-AI-01/02）。
 *
 * <ul>
 *   <li>签发要 SYS 域 MANAGE_PERM（UC-AI-02 "ADMIN 签发 Key"）：给别人签 Key = 让一个程序以他的身份运行；</li>
 *   <li>明文只在签发响应里出现<b>一次</b>，库里只存 SHA-256；</li>
 *   <li>鉴权按顺序判：存在 → 未删 → 未吊销 → 未过期 → 绑定用户存在且启用、未锁定。
 *       任何一条不过都是同一个对外结果（401），具体原因只进日志 —— 不告诉外部调用方"这把 Key 曾经有效"。</li>
 * </ul>
 */
@Service
public class ApiKeyService {

    public static final String TOKEN_PREFIX = "sk-plm-";
    /** 界面展示用的前缀长度（含 sk-plm-）。与 uk_apikey_prefix 一起保证可检索、不泄露 */
    private static final int SHOWN_PREFIX = TOKEN_PREFIX.length() + 6;
    private static final int TOKEN_BYTES = 32;
    private static final int MAX_EXPIRE_DAYS = 366;

    private final SecureRandom random = new SecureRandom();
    private final SysApiKeyMapper keyMapper;
    private final SysUserMapper userMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final AiToolRegistry toolRegistry;

    public ApiKeyService(SysApiKeyMapper keyMapper, SysUserMapper userMapper, AclService aclService,
                         AuditService auditService, AiToolRegistry toolRegistry) {
        this.keyMapper = keyMapper;
        this.userMapper = userMapper;
        this.aclService = aclService;
        this.auditService = auditService;
        this.toolRegistry = toolRegistry;
    }

    /** 签发结果。{@code token} 是明文，只此一次 */
    public record IssuedKey(Long id, String keyName, Long userId, String token, String tokenPrefix,
                            String scopes, LocalDateTime expiresAt) {
    }

    public record KeyView(Long id, String keyName, Long userId, String username, String tokenPrefix, String scopes,
                          String purpose, LocalDateTime expiresAt, LocalDateTime revokedAt,
                          LocalDateTime lastUsedAt, String lastUsedIp, Long callCount, LocalDateTime createdAt,
                          boolean active) {
    }

    /** 鉴权通过的主体：以 {@code userId} 的身份、在 {@code tenantId} 里运行；{@code scopes} 为空 = 不额外裁剪 */
    public record Principal(Long keyId, Long tenantId, Long userId, Set<String> scopes) {
    }

    /** Issues a key for a user. The plain key is returned only here; the database keeps its hash. */
    public IssuedKey issue(String keyName, Long userId, Integer expiresInDays, String scopes, String purpose) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        if (!StringUtils.hasText(keyName)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "Key 名称必填（写清用途与使用人，如「张三-只读检索」）");
        }
        if (userId == null) {
            // UC-AI-02 AC-3：只绑租户不绑用户的 Key 不允许 —— 它会以"谁都不是"的身份运行
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定 Key 以哪个用户的身份运行（userId）");
        }
        SysUser u = userMapper.selectById(userId);
        if (u == null || !Objects.equals(u.getTenantId(), TenantContext.get()) || !Long.valueOf(0L).equals(u.getDeletedAt())
                || !Boolean.TRUE.equals(u.getEnabled()) || Boolean.TRUE.equals(u.getLocked())) {
            throw BizException.of(ErrorCode.USER_NOT_FOUND, "用户不存在或已停用 / 锁定：" + userId);
        }
        String normalizedScopes = normalizeScopes(scopes);
        LocalDateTime expiresAt = null;
        if (expiresInDays != null) {
            if (expiresInDays < 1 || expiresInDays > MAX_EXPIRE_DAYS) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "有效期只能是 1~" + MAX_EXPIRE_DAYS + " 天");
            }
            expiresAt = LocalDateTime.now().plusDays(expiresInDays);
        }

        byte[] raw = new byte[TOKEN_BYTES];
        random.nextBytes(raw);
        String token = TOKEN_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

        SysApiKey k = new SysApiKey();
        k.setTenantId(TenantContext.get());
        k.setKeyName(keyName.trim());
        k.setUserId(userId);
        k.setTokenPrefix(token.substring(0, SHOWN_PREFIX));
        k.setTokenDigest(sha256(token));
        k.setScopes(normalizedScopes);
        k.setPurpose(StringUtils.hasText(purpose) ? purpose.trim() : "MCP_AGENT");
        k.setExpiresAt(expiresAt);
        k.setCallCount(0L);
        k.setDeletedAt(0L);
        k.setCreatedBy(UserContext.get());
        keyMapper.insert(k);

        // 审计里只有前缀，没有明文、没有摘要
        auditService.record(AuditService.AuditEntry.human("API_KEY_ISSUE", AclTargets.SYS, k.getId(), k.getKeyName(),
                null, "{\"userId\":\"" + userId + "\",\"tokenPrefix\":\"" + k.getTokenPrefix() + "\",\"scopes\":"
                        + (normalizedScopes == null ? "null" : "\"" + normalizedScopes + "\"") + "}"));
        return new IssuedKey(k.getId(), k.getKeyName(), userId, token, k.getTokenPrefix(), normalizedScopes, expiresAt);
    }

    /** All keys of the tenant, without any secret material. */
    public List<KeyView> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        List<SysApiKey> rows = keyMapper.selectList(Wrappers.<SysApiKey>lambdaQuery()
                .eq(SysApiKey::getTenantId, TenantContext.get())
                .eq(SysApiKey::getDeletedAt, 0L)
                .orderByDesc(SysApiKey::getCreatedAt));
        List<KeyView> out = new ArrayList<>(rows.size());
        LocalDateTime now = LocalDateTime.now();
        for (SysApiKey k : rows) {
            SysUser u = userMapper.selectById(k.getUserId());
            boolean active = k.getRevokedAt() == null && (k.getExpiresAt() == null || k.getExpiresAt().isAfter(now));
            out.add(new KeyView(k.getId(), k.getKeyName(), k.getUserId(), u == null ? null : u.getUsername(),
                    k.getTokenPrefix(), k.getScopes(), k.getPurpose(), k.getExpiresAt(), k.getRevokedAt(),
                    k.getLastUsedAt(), k.getLastUsedIp(), k.getCallCount(), k.getCreatedAt(), active));
        }
        return out;
    }

    /** 签发 Key 时可选的"以谁的身份运行"：本租户内启用、未锁定的用户。与签发同一权限 */
    public record UserOption(Long id, String username, String displayName) {
    }

    public List<UserOption> userOptions() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        return userMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getTenantId, TenantContext.get())
                        .eq(SysUser::getDeletedAt, 0L)
                        .eq(SysUser::getEnabled, true)
                        .eq(SysUser::getLocked, false)
                        .orderByAsc(SysUser::getUsername))
                .stream().map(u -> new UserOption(u.getId(), u.getUsername(), u.getDisplayName())).toList();
    }

    /** Revokes a key at once. The row is kept for the audit trail. */
    public void revoke(Long id, String reason) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        SysApiKey k = id == null ? null : keyMapper.selectById(id);
        if (k == null || !Objects.equals(k.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.NOT_FOUND, "API Key 不存在：" + id);
        }
        if (k.getRevokedAt() != null) {
            return;
        }
        keyMapper.update(null, Wrappers.<SysApiKey>lambdaUpdate()
                .set(SysApiKey::getRevokedAt, LocalDateTime.now())
                .set(SysApiKey::getUpdatedBy, UserContext.get())
                .eq(SysApiKey::getId, id)
                .isNull(SysApiKey::getRevokedAt));
        auditService.record(AuditService.AuditEntry.human("API_KEY_REVOKE", AclTargets.SYS, k.getId(), k.getKeyName(),
                null, "{\"reason\":" + (reason == null ? "null" : "\"" + reason.replace("\"", "'") + "\"") + "}"));
    }

    /**
     * 鉴权。不需要已有的租户 / 用户上下文 —— Key 自己决定"哪个租户里的哪个人"。
     *
     * @return 通过返回主体；不通过返回 null（原因由调用方只记日志，对外一律 401）
     */
    public Principal authenticate(String token, String ip, StringBuilder whyNot) {
        if (!StringUtils.hasText(token) || !token.startsWith(TOKEN_PREFIX)) {
            whyNot.append("缺少或格式不对的 Key");
            return null;
        }
        SysApiKey k = keyMapper.selectOne(Wrappers.<SysApiKey>lambdaQuery()
                .eq(SysApiKey::getTokenDigest, sha256(token.trim()))
                .last("LIMIT 1"));
        if (k == null || !Long.valueOf(0L).equals(k.getDeletedAt())) {
            whyNot.append("Key 不存在");
            return null;
        }
        if (k.getRevokedAt() != null) {
            whyNot.append("Key 已吊销 id=").append(k.getId());
            return null;
        }
        if (k.getExpiresAt() != null && !k.getExpiresAt().isAfter(LocalDateTime.now())) {
            whyNot.append("Key 已过期 id=").append(k.getId());
            return null;
        }
        SysUser u = userMapper.selectById(k.getUserId());
        if (u == null || !Long.valueOf(0L).equals(u.getDeletedAt()) || !Boolean.TRUE.equals(u.getEnabled())
                || Boolean.TRUE.equals(u.getLocked())) {
            // 人走了 / 被停用，Key 立刻失效（docs/03 §3.4）
            whyNot.append("Key 绑定的用户不存在或已停用 / 锁定 id=").append(k.getId());
            return null;
        }
        keyMapper.touch(k.getId(), ip);
        return new Principal(k.getId(), k.getTenantId(), k.getUserId(), parseScopes(k.getScopes()));
    }

    // ------------------------------------------------------------------

    private String normalizeScopes(String scopes) {
        Set<String> s = parseScopes(scopes);
        if (s.isEmpty()) {
            return null;
        }
        Set<String> known = toolRegistry.allNames();
        List<String> unknown = s.stream().filter(n -> !known.contains(n)).toList();
        if (!unknown.isEmpty()) {
            // 白名单里写错一个工具名不报错 = 那个工具永远用不了，且没人知道为什么
            throw BizException.of(ErrorCode.PARAM_INVALID, "scopes 里有不存在的工具：" + unknown + "；可用：" + known);
        }
        return String.join(",", s);
    }

    static Set<String> parseScopes(String csv) {
        Set<String> out = new LinkedHashSet<>();
        if (!StringUtils.hasText(csv)) {
            return out;
        }
        for (String p : csv.split(",")) {
            if (!p.isBlank()) {
                out.add(p.trim());
            }
        }
        return out;
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
