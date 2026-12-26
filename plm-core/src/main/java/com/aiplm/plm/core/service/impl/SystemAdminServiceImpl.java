package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.SysAclEntry;
import com.aiplm.plm.core.domain.SysAuditLog;
import com.aiplm.plm.core.domain.SysOrg;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.SysUserRole;
import com.aiplm.plm.core.mapper.SysAclEntryMapper;
import com.aiplm.plm.core.mapper.SysAuditLogMapper;
import com.aiplm.plm.core.mapper.SysOrgMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.SystemAdminService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Administration of organisations, users, roles and permissions. */
@Service
@RequiredArgsConstructor
public class SystemAdminServiceImpl implements SystemAdminService {

    private static final String PLATFORM = "PLATFORM";
    private static final String BUSINESS = "BUSINESS";
    private static final String CONTAINER = AclTargets.CONTAINER;
    private static final String GRANTEE_ROLE = "ROLE";
    private static final Pattern CODE = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{1,49}");
    private static final int MIN_PASSWORD = 8;
    private static final int MAX_PAGE = 200;

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysOrgMapper orgMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysAclEntryMapper aclMapper;
    private final SysAuditLogMapper auditLogMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    // =================================================================== 用户

    @Override
    public PageResult<UserVO> pageUsers(long current, long size, String keyword, Long orgId) {
        requireAdmin();
        long tenantId = TenantContext.get();
        Page<SysUser> page = userMapper.selectPage(new Page<>(Math.max(1, current), clampSize(size)),
                Wrappers.<SysUser>lambdaQuery()
                        .eq(SysUser::getTenantId, tenantId)
                        .eq(SysUser::getDeletedAt, 0L)
                        .eq(orgId != null, SysUser::getOrgId, orgId)
                        .and(StringUtils.hasText(keyword), w -> w.like(SysUser::getUsername, keyword.trim())
                                .or().like(SysUser::getDisplayName, keyword.trim()))
                        .orderByAsc(SysUser::getUsername));
        return new PageResult<>(page.getTotal(), page.getPages(), page.getCurrent(), page.getSize(),
                toUserVOs(page.getRecords()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO createUser(CreateUserCmd cmd) {
        requireAdmin();
        long tenantId = TenantContext.get();
        String username = cmd.username() == null ? null : cmd.username().trim();
        if (username == null || !CODE.matcher(username).matches()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "用户名需以字母开头，2~50 位字母 / 数字 / _ . -");
        }
        checkPassword(cmd.password());
        if (userMapper.findByUsername(tenantId, username) != null) {
            throw BizException.of(ErrorCode.USERNAME_DUPLICATED, "用户名已存在：" + username);
        }
        requireOrgOrNull(cmd.orgId());
        try (var scope = auditService.scope()) {
            SysUser u = new SysUser();
            u.setId(IdWorker.getId());
            u.setTenantId(tenantId);
            u.setUsername(username);
            u.setDisplayName(blankToNull(cmd.displayName()));
            u.setEmail(blankToNull(cmd.email()));
            u.setPhone(blankToNull(cmd.phone()));
            u.setOrgId(cmd.orgId());
            u.setEnabled(true);
            u.setLocked(false);
            u.setDeletedAt(0L);
            u.setCreatedBy(UserContext.get());
            // password：插入时随实体写（insertStrategy=NOT_NULL），之后任何 updateById 都带不上它
            // （updateStrategy=NEVER），改口令只能走 resetPassword 的显式 set
            u.setPassword(encoder.encode(cmd.password()));
            userMapper.insert(u);
            replaceRoles(u.getId(), cmd.roleIds() == null ? List.of() : cmd.roleIds());
            auditService.human("USER_CREATE", AclTargets.SYS, u.getId(), username,
                    kv("orgId", cmd.orgId(), "roleIds", cmd.roleIds()));
            return toUserVO(userMapper.selectById(u.getId()));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO updateUser(Long id, UpdateUserCmd cmd) {
        requireAdmin();
        SysUser u = requireUser(id);
        boolean disabling = Boolean.FALSE.equals(cmd.enabled()) || Boolean.TRUE.equals(cmd.locked());
        if (disabling && Objects.equals(id, UserContext.get())) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "不能停用或锁定自己（会把自己锁在门外）");
        }
        if (disabling && holdsPlatformRole(id)) {
            ensureAnotherActiveAdmin(id, "停用 / 锁定");
        }
        requireOrgOrNull(cmd.orgId());
        try (var scope = auditService.scope()) {
            SysUser patch = new SysUser();
            patch.setId(id);
            patch.setDisplayName(cmd.displayName() == null ? null : cmd.displayName().trim());
            patch.setEmail(cmd.email());
            patch.setPhone(cmd.phone());
            patch.setOrgId(cmd.orgId());
            patch.setEnabled(cmd.enabled());
            patch.setLocked(cmd.locked());
            patch.setUpdatedBy(UserContext.get());
            userMapper.updateById(patch);
            auditService.human("USER_UPDATE", AclTargets.SYS, id, u.getUsername(),
                    kv("before", kv("orgId", u.getOrgId(), "enabled", u.getEnabled(), "locked", u.getLocked()),
                            "after", kv("orgId", cmd.orgId(), "enabled", cmd.enabled(), "locked", cmd.locked())));
            return toUserVO(userMapper.selectById(id));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO setUserRoles(Long id, List<Long> roleIds) {
        requireAdmin();
        SysUser u = requireUser(id);
        List<Long> next = roleIds == null ? List.of() : roleIds;
        Set<Long> platform = platformRoleIds();
        boolean losesPlatform = holdsPlatformRole(id) && next.stream().noneMatch(platform::contains);
        if (losesPlatform) {
            if (Objects.equals(id, UserContext.get())) {
                throw BizException.of(ErrorCode.OPERATION_REJECTED, "不能撤掉自己的系统管理员角色（会把自己锁在门外）");
            }
            ensureAnotherActiveAdmin(id, "撤掉系统管理员角色");
        }
        try (var scope = auditService.scope()) {
            List<Long> before = userRoleMapper.findRoleIdsByUserId(id);
            replaceRoles(id, next);
            auditService.human("USER_ROLES", AclTargets.SYS, id, u.getUsername(),
                    kv("before", before, "after", next));
            return toUserVO(userMapper.selectById(id));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(Long id, String newPassword) {
        requireAdmin();
        SysUser u = requireUser(id);
        checkPassword(newPassword);
        try (var scope = auditService.scope()) {
            userMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                    .eq(SysUser::getId, id)
                    .set(SysUser::getPassword, encoder.encode(newPassword))
                    .set(SysUser::getUpdatedBy, UserContext.get()));
            // 审计只记"重置过"，绝不记口令或散列
            auditService.human("USER_PASSWORD_RESET", AclTargets.SYS, id, u.getUsername(), null);
        }
    }

    // =================================================================== 组织

    @Override
    public List<OrgVO> listOrgs() {
        requireAdmin();
        long tenantId = TenantContext.get();
        List<SysOrg> orgs = orgMapper.selectList(Wrappers.<SysOrg>lambdaQuery()
                .eq(SysOrg::getTenantId, tenantId).eq(SysOrg::getDeletedAt, 0L)
                .orderByAsc(SysOrg::getOrgPath).orderByAsc(SysOrg::getSortOrder));
        Map<Long, Long> counts = userMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                        .select(SysUser::getOrgId)
                        .eq(SysUser::getTenantId, tenantId).eq(SysUser::getDeletedAt, 0L).isNotNull(SysUser::getOrgId))
                .stream().collect(Collectors.groupingBy(SysUser::getOrgId, Collectors.counting()));
        return orgs.stream().map(o -> toOrgVO(o, counts.getOrDefault(o.getId(), 0L))).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrgVO createOrg(String orgCode, String name, Long parentId, Integer sortOrder) {
        requireAdmin();
        long tenantId = TenantContext.get();
        if (orgCode == null || !CODE.matcher(orgCode.trim()).matches() || !StringUtils.hasText(name)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "组织编码（字母开头）与名称必填");
        }
        if (orgMapper.selectCount(Wrappers.<SysOrg>lambdaQuery().eq(SysOrg::getTenantId, tenantId)
                .eq(SysOrg::getOrgCode, orgCode.trim()).eq(SysOrg::getDeletedAt, 0L)) > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "组织编码已存在：" + orgCode);
        }
        SysOrg parent = parentId == null ? null : requireOrg(parentId);
        try (var scope = auditService.scope()) {
            SysOrg o = new SysOrg();
            o.setId(IdWorker.getId());
            o.setTenantId(tenantId);
            o.setOrgCode(orgCode.trim());
            o.setName(name.trim());
            o.setParentId(parentId);
            // org_path 是"沿组织链向上生效"的 ACL 判定依据，必须与父链一致
            o.setOrgPath((parent == null ? "/" : parent.getOrgPath()) + o.getId() + "/");
            o.setSortOrder(sortOrder == null ? 0 : sortOrder);
            o.setEnabled(true);
            o.setDeletedAt(0L);
            o.setCreatedBy(UserContext.get());
            orgMapper.insert(o);
            auditService.human("ORG_CREATE", AclTargets.SYS, o.getId(), o.getName(),
                    kv("orgCode", o.getOrgCode(), "parentId", parentId));
            return toOrgVO(orgMapper.selectById(o.getId()), 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrgVO updateOrg(Long id, String name, Integer sortOrder, Boolean enabled) {
        requireAdmin();
        SysOrg o = requireOrg(id);
        try (var scope = auditService.scope()) {
            SysOrg patch = new SysOrg();
            patch.setId(id);
            patch.setName(StringUtils.hasText(name) ? name.trim() : null);
            patch.setSortOrder(sortOrder);
            patch.setEnabled(enabled);
            patch.setUpdatedBy(UserContext.get());
            orgMapper.updateById(patch);
            auditService.human("ORG_UPDATE", AclTargets.SYS, id, o.getName(),
                    kv("name", name, "sortOrder", sortOrder, "enabled", enabled));
            return toOrgVO(orgMapper.selectById(id), 0);
        }
    }

    // =================================================================== 角色

    @Override
    public List<RoleVO> listRoles() {
        requireAdmin();
        long tenantId = TenantContext.get();
        List<SysRole> roles = roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                .eq(SysRole::getTenantId, tenantId).eq(SysRole::getDeletedAt, 0L)
                .orderByAsc(SysRole::getRoleType).orderByAsc(SysRole::getRoleCode));
        Map<Long, Long> bits = containerBitsByRole();
        Map<Long, Long> counts = userRoleMapper.selectList(Wrappers.<SysUserRole>lambdaQuery()
                        .eq(SysUserRole::getTenantId, tenantId))
                .stream().collect(Collectors.groupingBy(SysUserRole::getRoleId, Collectors.counting()));
        return roles.stream().map(r -> toRoleVO(r, bits.getOrDefault(r.getId(), 0L), counts.getOrDefault(r.getId(), 0L)))
                .toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleVO createRole(String roleCode, String name, String description, long permBits) {
        requireAdmin();
        long tenantId = TenantContext.get();
        String code = roleCode == null ? null : roleCode.trim().toUpperCase();
        if (code == null || !CODE.matcher(code).matches() || !StringUtils.hasText(name)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "角色编码（字母开头）与名称必填");
        }
        checkBits(permBits);
        if (roleMapper.selectCount(Wrappers.<SysRole>lambdaQuery().eq(SysRole::getTenantId, tenantId)
                .eq(SysRole::getRoleCode, code).eq(SysRole::getDeletedAt, 0L)) > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "角色编码已存在：" + code);
        }
        try (var scope = auditService.scope()) {
            SysRole r = new SysRole();
            r.setId(IdWorker.getId());
            r.setTenantId(tenantId);
            r.setRoleCode(code);
            r.setName(name.trim());
            // 新建的一律是业务角色：PLATFORM 只来自种子（改坏了没人能再配权限）
            r.setRoleType(BUSINESS);
            r.setDescription(blankToNull(description));
            r.setDeletedAt(0L);
            r.setCreatedBy(UserContext.get());
            roleMapper.insert(r);
            writeContainerBits(r.getId(), permBits);
            auditService.human("ROLE_CREATE", AclTargets.SYS, r.getId(), code,
                    kv("permBits", permBits, "perms", aclService.permissionNames(permBits)));
            return toRoleVO(roleMapper.selectById(r.getId()), permBits, 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleVO updateRole(Long id, String name, String description) {
        requireAdmin();
        SysRole r = requireRole(id);
        try (var scope = auditService.scope()) {
            SysRole patch = new SysRole();
            patch.setId(id);
            patch.setName(StringUtils.hasText(name) ? name.trim() : null);
            patch.setDescription(description);
            patch.setUpdatedBy(UserContext.get());
            roleMapper.updateById(patch);
            auditService.human("ROLE_UPDATE", AclTargets.SYS, id, r.getRoleCode(), kv("name", name));
            return toRoleVO(roleMapper.selectById(id), containerBitsByRole().getOrDefault(id, 0L), 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RoleVO setRolePerms(Long id, long permBits) {
        requireAdmin();
        SysRole r = requireRole(id);
        if (PLATFORM.equals(r.getRoleType())) {
            throw BizException.of(ErrorCode.ROLE_BUILTIN_IMMUTABLE,
                    "系统内置角色 " + r.getRoleCode() + " 的授权不可修改（改坏了会导致没人能再配权限）");
        }
        checkBits(permBits);
        long before = containerBitsByRole().getOrDefault(id, 0L);
        try (var scope = auditService.scope()) {
            writeContainerBits(id, permBits);
            auditService.human("ROLE_PERMS", AclTargets.SYS, id, r.getRoleCode(),
                    kv("before", aclService.permissionNames(before), "after", aclService.permissionNames(permBits)));
            return toRoleVO(roleMapper.selectById(id), permBits, 0);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteRole(Long id) {
        requireAdmin();
        SysRole r = requireRole(id);
        if (PLATFORM.equals(r.getRoleType())) {
            throw BizException.of(ErrorCode.ROLE_BUILTIN_IMMUTABLE, "系统内置角色不可删除：" + r.getRoleCode());
        }
        long holders = userRoleMapper.selectCount(Wrappers.<SysUserRole>lambdaQuery().eq(SysUserRole::getRoleId, id));
        if (holders > 0) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED,
                    "角色 " + r.getRoleCode() + " 仍有 " + holders + " 个用户持有，先在用户上撤掉它再删");
        }
        try (var scope = auditService.scope()) {
            roleMapper.update(null, Wrappers.<SysRole>lambdaUpdate()
                    .eq(SysRole::getId, id)
                    .set(SysRole::getDeletedAt, System.currentTimeMillis())
                    .set(SysRole::getUpdatedBy, UserContext.get()));
            // 角色没了，挂在它上面的授权条目必须一起清：留着的话，将来新建一个同 id 的主体
            // 不可能（雪花 id），但它们会污染"谁有什么权限"的盘点
            aclMapper.delete(Wrappers.<SysAclEntry>lambdaQuery()
                    .eq(SysAclEntry::getTenantId, TenantContext.get())
                    .eq(SysAclEntry::getGranteeType, GRANTEE_ROLE)
                    .eq(SysAclEntry::getGranteeId, id));
            auditService.human("ROLE_DELETE", AclTargets.SYS, id, r.getRoleCode(), null);
        }
    }

    // =================================================================== 审计查询

    @Override
    public PageResult<AuditVO> pageAudit(AuditQuery q) {
        requireAdmin();
        long tenantId = TenantContext.get();
        Long operatorId = null;
        if (StringUtils.hasText(q.username())) {
            SysUser u = userMapper.findByUsername(tenantId, q.username().trim());
            if (u == null) {
                return new PageResult<>(0, 0, q.current(), q.size(), List.of());
            }
            operatorId = u.getId();
        }
        Page<SysAuditLog> page = auditLogMapper.selectPage(new Page<>(Math.max(1, q.current()), clampSize(q.size())),
                Wrappers.<SysAuditLog>lambdaQuery()
                        .eq(SysAuditLog::getTenantId, tenantId)
                        .eq(StringUtils.hasText(q.actorType()), SysAuditLog::getActorType, q.actorType())
                        .eq(StringUtils.hasText(q.targetType()), SysAuditLog::getTargetType, q.targetType())
                        .eq(StringUtils.hasText(q.action()), SysAuditLog::getAction, q.action())
                        .eq(operatorId != null, SysAuditLog::getOperatorId, operatorId)
                        .ge(q.from() != null, SysAuditLog::getCreatedAt, q.from())
                        .lt(q.to() != null, SysAuditLog::getCreatedAt, q.to())
                        .like(StringUtils.hasText(q.keyword()), SysAuditLog::getTargetName, q.keyword())
                        .orderByDesc(SysAuditLog::getCreatedAt)
                        .orderByDesc(SysAuditLog::getId));
        Set<Long> ids = new LinkedHashSet<>();
        page.getRecords().forEach(a -> {
            if (a.getOperatorId() != null) ids.add(a.getOperatorId());
            if (a.getConfirmedBy() != null) ids.add(a.getConfirmedBy());
        });
        Map<Long, String> names = userNames(ids);
        List<AuditVO> out = page.getRecords().stream().map(a -> new AuditVO(a.getId(), a.getCreatedAt(),
                a.getOperatorId(), names.get(a.getOperatorId()), a.getActorType(), a.getAiMode(), a.getConfirmedBy(),
                names.get(a.getConfirmedBy()), a.getAction(), a.getTargetType(), a.getTargetId(), a.getTargetName(),
                a.getResult(), a.getErrorMessage(), a.getModelRef(), a.getApiKeyId(), a.getBeforeJson(),
                a.getAfterJson(), a.getDurationMs())).toList();
        return new PageResult<>(page.getTotal(), page.getPages(), page.getCurrent(), page.getSize(), out);
    }

    // =================================================================== 内部

    private void requireAdmin() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
    }

    private SysUser requireUser(Long id) {
        SysUser u = id == null ? null : userMapper.selectById(id);
        if (u == null || !Objects.equals(u.getTenantId(), TenantContext.get()) || !Long.valueOf(0L).equals(u.getDeletedAt())) {
            throw BizException.of(ErrorCode.USER_NOT_FOUND, "用户不存在：" + id);
        }
        return u;
    }

    private SysRole requireRole(Long id) {
        SysRole r = id == null ? null : roleMapper.selectById(id);
        if (r == null || !Objects.equals(r.getTenantId(), TenantContext.get()) || !Long.valueOf(0L).equals(r.getDeletedAt())) {
            throw BizException.of(ErrorCode.ROLE_NOT_FOUND, "角色不存在：" + id);
        }
        return r;
    }

    private SysOrg requireOrg(Long id) {
        SysOrg o = orgMapper.selectById(id);
        if (o == null || !Objects.equals(o.getTenantId(), TenantContext.get()) || !Long.valueOf(0L).equals(o.getDeletedAt())) {
            throw BizException.of(ErrorCode.NOT_FOUND, "组织不存在：" + id);
        }
        return o;
    }

    private void requireOrgOrNull(Long orgId) {
        if (orgId != null) {
            requireOrg(orgId);
        }
    }

    private void replaceRoles(Long userId, Collection<Long> roleIds) {
        Set<Long> wanted = new LinkedHashSet<>(roleIds);
        for (Long rid : wanted) {
            requireRole(rid);
        }
        userRoleMapper.delete(Wrappers.<SysUserRole>lambdaQuery().eq(SysUserRole::getUserId, userId));
        for (Long rid : wanted) {
            SysUserRole ur = new SysUserRole();
            ur.setId(IdWorker.getId());
            ur.setTenantId(TenantContext.get());
            ur.setUserId(userId);
            ur.setRoleId(rid);
            userRoleMapper.insert(ur);
        }
    }

    private Set<Long> platformRoleIds() {
        return roleMapper.selectList(Wrappers.<SysRole>lambdaQuery()
                        .eq(SysRole::getTenantId, TenantContext.get()).eq(SysRole::getDeletedAt, 0L)
                        .eq(SysRole::getRoleType, PLATFORM))
                .stream().map(SysRole::getId).collect(Collectors.toSet());
    }

    private boolean holdsPlatformRole(Long userId) {
        Set<Long> platform = platformRoleIds();
        return userRoleMapper.findRoleIdsByUserId(userId).stream().anyMatch(platform::contains);
    }

    /** 除 {@code exceptUserId} 外，还得至少有一个启用、未锁定、未删除的 PLATFORM 角色持有人 */
    private void ensureAnotherActiveAdmin(Long exceptUserId, String what) {
        Set<Long> platform = platformRoleIds();
        if (platform.isEmpty()) {
            return;
        }
        Set<Long> holders = userRoleMapper.selectList(Wrappers.<SysUserRole>lambdaQuery()
                        .in(SysUserRole::getRoleId, platform))
                .stream().map(SysUserRole::getUserId).filter(u -> !u.equals(exceptUserId)).collect(Collectors.toSet());
        long active = holders.isEmpty() ? 0 : userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .in(SysUser::getId, holders).eq(SysUser::getDeletedAt, 0L)
                .eq(SysUser::getEnabled, true).eq(SysUser::getLocked, false));
        if (active == 0) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED,
                    "不能" + what + "：这是租户里最后一个可用的系统管理员，操作后将没人能再配权限");
        }
    }

    /** role_id → CONTAINER/0 上的授权位 */
    private Map<Long, Long> containerBitsByRole() {
        return aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                        .eq(SysAclEntry::getTenantId, TenantContext.get())
                        .eq(SysAclEntry::getTargetType, CONTAINER).eq(SysAclEntry::getTargetId, 0L)
                        .eq(SysAclEntry::getGranteeType, GRANTEE_ROLE))
                .stream().collect(Collectors.toMap(SysAclEntry::getGranteeId,
                        e -> e.getPermBits() == null ? 0L : e.getPermBits(), (a, b) -> a | b));
    }

    /** 角色在 CONTAINER/0 上只保留一条授权：先删后插（0 位 = 不留条目） */
    private void writeContainerBits(Long roleId, long bits) {
        aclMapper.delete(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, TenantContext.get())
                .eq(SysAclEntry::getTargetType, CONTAINER).eq(SysAclEntry::getTargetId, 0L)
                .eq(SysAclEntry::getGranteeType, GRANTEE_ROLE).eq(SysAclEntry::getGranteeId, roleId));
        if (bits == 0) {
            return;
        }
        SysAclEntry e = new SysAclEntry();
        e.setId(IdWorker.getId());
        e.setTenantId(TenantContext.get());
        e.setTargetType(CONTAINER);
        e.setTargetId(0L);
        e.setGranteeType(GRANTEE_ROLE);
        e.setGranteeId(roleId);
        e.setPermBits(bits);
        e.setCreatedBy(UserContext.get());
        aclMapper.insert(e);
    }

    private static void checkBits(long bits) {
        if (bits < 0 || (bits & ~PermBits.ALL) != 0) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "权限位只能是 0~" + PermBits.ALL + " 的组合");
        }
    }

    private static void checkPassword(String p) {
        if (p == null || p.length() < MIN_PASSWORD) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "口令至少 " + MIN_PASSWORD + " 位");
        }
    }

    private List<UserVO> toUserVOs(List<SysUser> users) {
        return users.stream().map(this::toUserVO).toList();
    }

    private UserVO toUserVO(SysUser u) {
        List<Long> rids = userRoleMapper.findRoleIdsByUserId(u.getId());
        List<RoleBrief> roles = rids.isEmpty() ? List.of() : roleMapper.selectBatchIds(rids).stream()
                .filter(r -> Long.valueOf(0L).equals(r.getDeletedAt()))
                .map(r -> new RoleBrief(r.getId(), r.getRoleCode(), r.getName())).toList();
        String orgName = null;
        if (u.getOrgId() != null) {
            SysOrg o = orgMapper.selectById(u.getOrgId());
            orgName = o == null ? null : o.getName();
        }
        return new UserVO(u.getId(), u.getUsername(), u.getDisplayName(), u.getEmail(), u.getPhone(), u.getOrgId(),
                orgName, u.getEnabled(), u.getLocked(), roles, u.getCreatedAt());
    }

    private OrgVO toOrgVO(SysOrg o, long userCount) {
        return new OrgVO(o.getId(), o.getOrgCode(), o.getName(), o.getParentId(), o.getOrgPath(), o.getSortOrder(),
                o.getEnabled(), userCount);
    }

    private RoleVO toRoleVO(SysRole r, long bits, long userCount) {
        return new RoleVO(r.getId(), r.getRoleCode(), r.getName(), r.getRoleType(), r.getDescription(), bits,
                aclService.permissionNames(bits), userCount);
    }

    private Map<Long, String> userNames(Set<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectBatchIds(ids).stream().collect(Collectors.toMap(SysUser::getId,
                u -> StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() + "（" + u.getUsername() + "）"
                        : u.getUsername(), (a, b) -> a));
    }

    private static long clampSize(long size) {
        return Math.max(1, Math.min(size <= 0 ? 20 : size, MAX_PAGE));
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
