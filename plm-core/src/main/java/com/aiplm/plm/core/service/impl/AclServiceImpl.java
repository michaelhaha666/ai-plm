package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.Folder;
import com.aiplm.plm.core.domain.SysAclEntry;
import com.aiplm.plm.core.domain.SysOrg;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.FolderMapper;
import com.aiplm.plm.core.mapper.SysAclEntryMapper;
import com.aiplm.plm.core.mapper.SysOrgMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.SysUserRoleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.security.SecurityProperties;
import com.aiplm.plm.core.service.AclService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Permission checks. The effective bits of a user come from entries for the user, their roles
 * and their organisations, on the object and on the tenant-wide container. Documents and folders also
 * inherit the entries of the folders above them.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AclServiceImpl implements AclService {

    /** 租户级默认权限挂在哪个"对象"上 */
    private static final String CONTAINER = "CONTAINER";
    private static final long CONTAINER_ID = 0L;

    private final SysAclEntryMapper aclMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysUserMapper userMapper;
    private final SysOrgMapper orgMapper;
    private final SecurityProperties props;
    private final FolderMapper folderMapper;
    private final DocMapper docMapper;

    /**
     * 主体的全部"身份"：userId 本身 + 其角色 + 其组织链。
     *
     * <p>组织链取<b>祖先</b>而不是子孙：把权限授给"示例组织"应当覆盖其下的"设计部"，
     * 所以判定时要把用户所属组织的所有祖先都算作主体。
     *
     * <p><b>刻意不做跨请求缓存。</b>曾经想用 Map 做缓存，但 Spring 的 Service 是单例，
     * 那个 Map 就成了跨用户、跨租户的全局状态 —— 既是内存泄漏（只增不删），
     * 也是权限错乱（A 的权限被 B 命中）。要缓存应当用请求作用域的 bean 或
     * 显式传参的对象，而不是往单例里塞 Map。
     */
    private record Principals(long userId, List<Long> roleIds, List<Long> orgIds) {
    }

    /** Collects the user id, role ids and the organisation chain that ACL entries can match. */
    private Principals loadPrincipals(long userId) {
        List<Long> roleIds = userRoleMapper.findRoleIdsByUserId(userId);
        if (roleIds == null) {
            roleIds = List.of();
        }
        List<Long> orgIds = new ArrayList<>();
        SysUser user = userMapper.selectById(userId);
        if (user != null && user.getOrgId() != null) {
            orgIds.add(user.getOrgId());
            SysOrg org = orgMapper.selectById(user.getOrgId());
            if (org != null && org.getOrgPath() != null) {
                orgIds.addAll(ancestorOrgIds(org.getOrgPath(), user.getOrgId()));
            }
        }
        return new Principals(userId, roleIds, orgIds);
    }

    /**
     * 从路径枚举解析祖先组织 id。
     *
     * <p>{@code org_path} 形如 {@code /1/12/135/}，去掉自己后前缀分别是 {@code /1/}、{@code /1/12/}。
     * 用路径匹配反查，而不是把路径里的数字当 id 直接解析 —— 路径里存的到底是 id 还是 code
     * 取决于写入方，靠匹配查是唯一不依赖该假设的做法。
     */
    private List<Long> ancestorOrgIds(String orgPath, long selfId) {
        List<Long> result = new ArrayList<>();
        // Starts with "/" and grows by "<segment>/", so it always matches the stored "/1/12/" form.
        StringBuilder prefix = new StringBuilder("/");
        for (String part : orgPath.split("/")) {
            if (part.isBlank()) {
                continue;
            }
            prefix.append(part).append('/');
            SysOrg ancestor = orgMapper.selectOne(Wrappers.<SysOrg>lambdaQuery()
                    .eq(SysOrg::getOrgPath, prefix.toString())
                    .eq(SysOrg::getDeletedAt, 0L)
                    .last("LIMIT 1"));
            if (ancestor != null && !Objects.equals(ancestor.getId(), selfId)) {
                result.add(ancestor.getId());
            }
        }
        return result;
    }

    private boolean matches(SysAclEntry e, Principals p) {
        return switch (e.getGranteeType()) {
            case "USER" -> Objects.equals(e.getGranteeId(), p.userId());
            case "ROLE" -> p.roleIds().contains(e.getGranteeId());
            case "ORG" -> p.orgIds().contains(e.getGranteeId());
            default -> false;
        };
    }

    private long union(List<SysAclEntry> entries, Principals p) {
        long bits = 0L;
        for (SysAclEntry e : entries) {
            if (matches(e, p)) {
                bits |= e.getPermBits() == null ? 0L : e.getPermBits();
            }
        }
        return bits;
    }

    @Override
    public long containerPermBits(long userId) {
        long tenantId = TenantContext.get();
        Principals p = loadPrincipals(userId);

        List<SysAclEntry> entries = aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, tenantId)
                .eq(SysAclEntry::getTargetType, CONTAINER)
                .eq(SysAclEntry::getTargetId, CONTAINER_ID));

        if (!entries.isEmpty()) {
            return union(entries, p);
        }

        // 容器级没有条目：区分"系统还没开始配权限"与"配了但这个人没份"
        Long total = aclMapper.selectCount(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, tenantId));
        if (total == null || total == 0) {
            if (props.isAclBootstrapAllow()) {
                log.warn("租户 {} 尚无任何 ACL 配置，按 plm.security.acl-bootstrap-allow=true 放行全部权限；"
                        + "正式启用权限体系前应改为 false", tenantId);
                return PermBits.ALL;
            }
            return 0L;
        }
        return 0L;
    }

    @Override
    public long resolvePermBits(long userId, String targetType, Long targetId) {
        long base = containerPermBits(userId);
        long tenantId = TenantContext.get();
        Principals p = loadPrincipals(userId);

        List<SysAclEntry> entries = aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, tenantId)
                .eq(SysAclEntry::getTargetType, targetType)
                .eq(SysAclEntry::getTargetId, targetId));

        return base | union(entries, p) | folderBits(targetType, List.of(targetId), p).getOrDefault(targetId, 0L);
    }

    /**
     * Permissions that documents and folders inherit. An entry on a folder applies to everything below
     * it: its subfolders and the documents in all of them. Like every other entry it can only add rights.
     *
     * @return bits per target id; targets without an inherited right are missing
     */
    private Map<Long, Long> folderBits(String targetType, Collection<Long> targetIds, Principals p) {
        boolean doc = AclTargets.DOC.equals(targetType);
        if (!doc && !AclTargets.FOLDER.equals(targetType)) {
            return Map.of();
        }
        Map<Long, Long> granted = folderGrants(p);
        List<Long> ids = targetIds.stream().filter(id -> id != null && id != 0L).distinct().toList();
        if (granted.isEmpty() || ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, Long> folderOf = new HashMap<>();
        if (doc) {
            docMapper.selectBatchIds(ids).forEach(d -> folderOf.put(d.getId(), d.getFolderId()));
        } else {
            ids.forEach(id -> folderOf.put(id, id));
        }
        Map<Long, Long> parents = folderParents();
        Map<Long, Long> out = new HashMap<>();
        folderOf.forEach((target, folderId) -> {
            long bits = inherited(folderId, parents, granted);
            if (bits != 0) {
                out.put(target, bits);
            }
        });
        return out;
    }

    /** Bits the user holds directly on folders: folder id to bits. */
    private Map<Long, Long> folderGrants(Principals p) {
        Map<Long, Long> out = new HashMap<>();
        for (SysAclEntry e : aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, TenantContext.get())
                .eq(SysAclEntry::getTargetType, AclTargets.FOLDER)
                .ne(SysAclEntry::getTargetId, CONTAINER_ID))) {
            if (matches(e, p) && e.getPermBits() != null && e.getPermBits() != 0) {
                out.merge(e.getTargetId(), e.getPermBits(), (a, b) -> a | b);
            }
        }
        return out;
    }

    /** Folder id to parent id for the whole tenant; folder trees are small. */
    private Map<Long, Long> folderParents() {
        Map<Long, Long> out = new HashMap<>();
        folderMapper.selectList(Wrappers.<Folder>lambdaQuery()
                        .select(Folder::getId, Folder::getParentId)
                        .eq(Folder::getTenantId, TenantContext.get()).eq(Folder::getDeletedAt, 0L))
                .forEach(f -> out.put(f.getId(), f.getParentId()));
        return out;
    }

    private static long inherited(Long folderId, Map<Long, Long> parents, Map<Long, Long> granted) {
        long bits = 0L;
        Set<Long> seen = new HashSet<>();
        for (Long f = folderId; f != null && parents.containsKey(f) && seen.add(f); f = parents.get(f)) {
            bits |= granted.getOrDefault(f, 0L);
        }
        return bits;
    }

    @Override
    public Map<Long, Long> resolvePermBitsBatch(long userId, String targetType, List<Long> targetIds) {
        Map<Long, Long> result = new LinkedHashMap<>();
        if (targetIds == null || targetIds.isEmpty()) {
            return result;
        }
        long base = containerPermBits(userId);
        long tenantId = TenantContext.get();
        Principals p = loadPrincipals(userId);

        // 一条查询取回整页的对象级条目，避免 N+1
        List<SysAclEntry> entries = aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, tenantId)
                .eq(SysAclEntry::getTargetType, targetType)
                .in(SysAclEntry::getTargetId, new LinkedHashSet<>(targetIds)));

        Map<Long, Long> objectBits = new HashMap<>();
        for (SysAclEntry e : entries) {
            if (matches(e, p)) {
                objectBits.merge(e.getTargetId(), e.getPermBits() == null ? 0L : e.getPermBits(),
                        (a, b) -> a | b);
            }
        }
        Map<Long, Long> inherited = folderBits(targetType, targetIds, p);
        for (Long id : targetIds) {
            result.put(id, base | objectBits.getOrDefault(id, 0L) | inherited.getOrDefault(id, 0L));
        }
        return result;
    }

    @Override
    public boolean can(long userId, String targetType, Long targetId, long required) {
        return PermBits.has(resolvePermBits(userId, targetType, targetId), required);
    }

    @Override
    public void require(long userId, String targetType, Long targetId, long required) {
        long bits = resolvePermBits(userId, targetType, targetId);
        if (!PermBits.has(bits, required)) {
            throw BizException.of(ErrorCode.ACL_DENIED, String.format(
                    "没有操作该对象的权限：需要 %s，当前 %s",
                    PermBits.describe(required), PermBits.describe(bits)));
        }
    }

    @Override
    public List<Long> grantedTargetIds(long userId, String targetType, long requiredBit) {
        long tenantId = TenantContext.get();
        Principals p = loadPrincipals(userId);
        List<SysAclEntry> entries = aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                .eq(SysAclEntry::getTenantId, tenantId)
                .eq(SysAclEntry::getTargetType, targetType));
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (SysAclEntry e : entries) {
            if (matches(e, p) && PermBits.hasAny(e.getPermBits() == null ? 0L : e.getPermBits(), requiredBit)) {
                ids.add(e.getTargetId());
            }
        }
        addInheritedTargets(ids, targetType, requiredBit, p);
        return new ArrayList<>(ids);
    }

    /** Adds the documents and subfolders below every folder on which the user holds the right. */
    private void addInheritedTargets(Set<Long> ids, String targetType, long requiredBit, Principals p) {
        boolean doc = AclTargets.DOC.equals(targetType);
        if (!doc && !AclTargets.FOLDER.equals(targetType)) {
            return;
        }
        Map<Long, Long> granted = folderGrants(p);
        if (granted.isEmpty()) {
            return;
        }
        Map<Long, Long> parents = folderParents();
        List<Long> folders = parents.keySet().stream()
                .filter(f -> PermBits.hasAny(inherited(f, parents, granted), requiredBit)).toList();
        if (!doc) {
            ids.addAll(folders);
        } else if (!folders.isEmpty()) {
            docMapper.selectList(Wrappers.<Doc>lambdaQuery().select(Doc::getId)
                            .eq(Doc::getTenantId, TenantContext.get()).eq(Doc::getDeletedAt, 0L)
                            .in(Doc::getFolderId, folders))
                    .forEach(d -> ids.add(d.getId()));
        }
    }

    @Override
    public List<String> permissionNames(long bits) {
        List<String> names = new ArrayList<>();
        addIf(names, bits, PermBits.READ, "READ");
        addIf(names, bits, PermBits.UPDATE, "UPDATE");
        addIf(names, bits, PermBits.DELETE, "DELETE");
        addIf(names, bits, PermBits.CHECKOUT, "CHECKOUT");
        addIf(names, bits, PermBits.CHANGE_STATE, "CHANGE_STATE");
        addIf(names, bits, PermBits.MANAGE_PERM, "MANAGE_PERM");
        addIf(names, bits, PermBits.CREATE_REVISION, "CREATE_REVISION");
        addIf(names, bits, PermBits.CREATE, "CREATE");
        return names;
    }

    private void addIf(List<String> names, long bits, long bit, String name) {
        if ((bits & bit) != 0) {
            names.add(name);
        }
    }
}
