package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocPartLink;
import com.aiplm.plm.core.domain.Folder;
import com.aiplm.plm.core.domain.SysAclEntry;
import com.aiplm.plm.core.domain.SysOrg;
import com.aiplm.plm.core.domain.SysRole;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocPartLinkMapper;
import com.aiplm.plm.core.mapper.FolderMapper;
import com.aiplm.plm.core.mapper.SysAclEntryMapper;
import com.aiplm.plm.core.mapper.SysOrgMapper;
import com.aiplm.plm.core.mapper.SysRoleMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Recycle bin of documents and folders, and the permissions granted on folders. */
@Service
@RequiredArgsConstructor
public class FolderAdminService {

    private static final Set<String> GRANTEE_TYPES = Set.of("USER", "ROLE", "ORG");
    private static final int BIN_LIMIT = 500;

    private final FolderMapper folderMapper;
    private final DocMapper docMapper;
    private final DocPartLinkMapper linkMapper;
    private final SysAclEntryMapper aclMapper;
    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysOrgMapper orgMapper;
    private final DirectoryService directory;
    private final AclService aclService;
    private final AuditService auditService;

    /** @param kind DOC or FOLDER; {@code location} is the folder it was in, when that still exists */
    public record BinItem(String kind, Long id, String code, String name, String location,
                          LocalDateTime deletedAt, String deletedBy) {
    }

    /** @param inheritedFrom name of the folder above that holds the entry; null for an entry of this folder */
    public record AclRow(String granteeType, Long granteeId, String granteeName, long permBits,
                         List<String> permissions, String inheritedFrom) {
    }

    public record GrantCmd(String granteeType, Long granteeId, Long permBits) {
    }

    public record Grantee(String type, Long id, String name) {
    }

    // ------------------------------------------------------------------ recycle bin

    /** Deleted documents and folders, latest first. Needs the right to delete, as only deleters look for them. */
    public List<BinItem> bin(String keyword) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.DELETE);
        long tenant = TenantContext.get();
        String k = StringUtils.hasText(keyword) ? keyword.trim() : null;
        List<Doc> docs = docMapper.selectList(Wrappers.<Doc>lambdaQuery()
                .eq(Doc::getTenantId, tenant).gt(Doc::getDeletedAt, 0L)
                .and(k != null, w -> w.like(Doc::getName, k).or().like(Doc::getDocNumber, k))
                .orderByDesc(Doc::getDeletedAt).last("LIMIT " + BIN_LIMIT));
        List<Folder> folders = folderMapper.selectList(Wrappers.<Folder>lambdaQuery()
                .eq(Folder::getTenantId, tenant).gt(Folder::getDeletedAt, 0L)
                .like(k != null, Folder::getName, k)
                .orderByDesc(Folder::getDeletedAt).last("LIMIT " + BIN_LIMIT));
        Map<Long, String> folderNames = new HashMap<>();
        alive().forEach(f -> folderNames.put(f.getId(), f.getName()));
        Set<Long> people = new HashSet<>();
        docs.forEach(d -> people.add(d.getUpdatedBy()));
        folders.forEach(f -> people.add(f.getUpdatedBy()));
        Map<Long, String> names = directory.names(people);

        List<BinItem> out = new ArrayList<>();
        docs.forEach(d -> out.add(new BinItem("DOC", d.getId(), d.getDocNumber(), d.getName(),
                folderNames.get(d.getFolderId()), at(d.getDeletedAt()), names.get(d.getUpdatedBy()))));
        folders.forEach(f -> out.add(new BinItem("FOLDER", f.getId(), null, f.getName(),
                folderNames.get(f.getParentId()), at(f.getDeletedAt()), names.get(f.getUpdatedBy()))));
        out.sort(Comparator.comparing(BinItem::deletedAt).reversed());
        return out;
    }

    /**
     * Brings a document back, together with the part links that were removed with it. If its folder is
     * gone the document returns without one.
     */
    @Transactional(rollbackFor = Exception.class)
    public void restoreDoc(Long docId) {
        long me = UserContext.get();
        aclService.requireDomainPerm(me, AclTargets.DOC, PermBits.DELETE);
        Doc d = docMapper.selectById(docId);
        if (d == null || !Objects.equals(d.getTenantId(), TenantContext.get()) || Objects.equals(d.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "回收站里没有这份文档：" + docId);
        }
        long taken = docMapper.selectCount(Wrappers.<Doc>lambdaQuery().eq(Doc::getTenantId, d.getTenantId())
                .eq(Doc::getDocNumber, d.getDocNumber()).eq(Doc::getDeletedAt, 0L));
        if (taken > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "文档编号 " + d.getDocNumber() + " 已被另一份文档使用，不能还原");
        }
        Long folderId = d.getFolderId() != null && find(d.getFolderId()) != null ? d.getFolderId() : null;
        try (var scope = auditService.scope()) {
            int n = docMapper.update(null, Wrappers.<Doc>lambdaUpdate()
                    .set(Doc::getDeletedAt, 0L).set(Doc::getFolderId, folderId).set(Doc::getUpdatedBy, me)
                    .eq(Doc::getId, docId).eq(Doc::getDeletedAt, d.getDeletedAt()));
            if (n == 0) {
                throw BizException.of(ErrorCode.CONFLICT, "文档刚被别人还原，请刷新");
            }
            // The deletion stamped document and links with the same time, which tells them from older ones.
            int links = linkMapper.update(null, Wrappers.<DocPartLink>lambdaUpdate()
                    .set(DocPartLink::getDeletedAt, 0L).set(DocPartLink::getUpdatedBy, me)
                    .eq(DocPartLink::getDocId, docId).eq(DocPartLink::getDeletedAt, d.getDeletedAt()));
            auditService.human("RESTORE", AclTargets.DOC, docId, d.getDocNumber(), kv("links", links, "folderId", folderId));
        }
    }

    /** Brings an (always empty) folder back below its old parent, or at the top if that is gone. */
    @Transactional(rollbackFor = Exception.class)
    public void restoreFolder(Long folderId) {
        long me = UserContext.get();
        aclService.requireDomainPerm(me, AclTargets.FOLDER, PermBits.DELETE);
        Folder f = folderMapper.selectById(folderId);
        if (f == null || !Objects.equals(f.getTenantId(), TenantContext.get()) || Objects.equals(f.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.FOLDER_NOT_FOUND, "回收站里没有这个目录：" + folderId);
        }
        Long parentId = f.getParentId() != null && find(f.getParentId()) != null ? f.getParentId() : null;
        long dup = folderMapper.selectCount(Wrappers.<Folder>lambdaQuery()
                .eq(Folder::getTenantId, f.getTenantId()).eq(Folder::getDeletedAt, 0L).eq(Folder::getName, f.getName())
                .isNull(parentId == null, Folder::getParentId).eq(parentId != null, Folder::getParentId, parentId));
        if (dup > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "同一层级下已有目录「" + f.getName() + "」，请先改名再还原");
        }
        try (var scope = auditService.scope()) {
            folderMapper.update(null, Wrappers.<Folder>lambdaUpdate()
                    .set(Folder::getDeletedAt, 0L).set(Folder::getParentId, parentId).set(Folder::getUpdatedBy, me)
                    .eq(Folder::getId, folderId).eq(Folder::getDeletedAt, f.getDeletedAt()));
            auditService.human("RESTORE", AclTargets.FOLDER, folderId, f.getName(), kv("parentId", parentId));
        }
    }

    /** Moves a document to another folder; null takes it out of its folder. */
    @Transactional(rollbackFor = Exception.class)
    public void moveDoc(Long docId, Long folderId) {
        long me = UserContext.get();
        aclService.require(me, AclTargets.DOC, docId, PermBits.UPDATE);
        // Rights are inherited from the folder, so the target must accept new documents from this user.
        aclService.require(me, AclTargets.FOLDER, folderId == null ? 0L : folderId, PermBits.CREATE);
        Doc d = docMapper.selectById(docId);
        if (d == null || !Objects.equals(d.getTenantId(), TenantContext.get()) || !Objects.equals(d.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + docId);
        }
        if (folderId != null) {
            require(folderId);
        }
        try (var scope = auditService.scope()) {
            docMapper.update(null, Wrappers.<Doc>lambdaUpdate()
                    .set(Doc::getFolderId, folderId).set(Doc::getUpdatedBy, me).eq(Doc::getId, docId));
            auditService.human("MOVE", AclTargets.DOC, docId, d.getDocNumber(),
                    kv("oldFolderId", d.getFolderId(), "newFolderId", folderId));
        }
    }

    // ------------------------------------------------------------------ folder permissions

    /** Entries of the folder itself first, then the ones it inherits from the folders above. */
    public List<AclRow> acl(Long folderId) {
        aclService.require(UserContext.get(), AclTargets.FOLDER, folderId, PermBits.MANAGE_PERM);
        Folder folder = require(folderId);
        List<AclRow> out = new ArrayList<>(rows(folder, null));
        Set<Long> seen = new HashSet<>(Set.of(folderId));
        Folder up = folder;
        while (up.getParentId() != null && seen.add(up.getParentId()) && (up = find(up.getParentId())) != null) {
            out.addAll(rows(up, up.getName()));
        }
        return out;
    }

    /** Replaces the entries of the folder itself. Inherited entries are changed on the folder that holds them. */
    @Transactional(rollbackFor = Exception.class)
    public List<AclRow> saveAcl(Long folderId, List<GrantCmd> grants) {
        long me = UserContext.get();
        aclService.require(me, AclTargets.FOLDER, folderId, PermBits.MANAGE_PERM);
        Folder folder = require(folderId);
        long own = aclService.resolvePermBits(me, AclTargets.FOLDER, folderId);
        Set<String> seen = new HashSet<>();
        for (GrantCmd g : grants) {
            if (g.granteeType() == null || !GRANTEE_TYPES.contains(g.granteeType()) || g.granteeId() == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "授权对象不完整：需要类型（用户 / 角色 / 组织）和对象");
            }
            long bits = g.permBits() == null ? 0L : g.permBits();
            if (bits <= 0 || (bits & ~PermBits.ALL) != 0) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "请至少勾选一项权限");
            }
            if (!PermBits.has(own, bits)) {
                throw BizException.of(ErrorCode.ACL_DENIED, "不能授出你自己没有的权限：" + PermBits.describe(bits & ~own));
            }
            if (!seen.add(g.granteeType() + ":" + g.granteeId())) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "同一个授权对象出现了两次");
            }
            if (granteeName(g.granteeType(), g.granteeId()) == null) {
                throw BizException.of(ErrorCode.NOT_FOUND, "授权对象不存在：" + g.granteeType() + " " + g.granteeId());
            }
        }
        try (var scope = auditService.scope()) {
            aclMapper.delete(Wrappers.<SysAclEntry>lambdaQuery().eq(SysAclEntry::getTenantId, TenantContext.get())
                    .eq(SysAclEntry::getTargetType, AclTargets.FOLDER).eq(SysAclEntry::getTargetId, folderId));
            for (GrantCmd g : grants) {
                SysAclEntry e = new SysAclEntry();
                e.setTenantId(TenantContext.get());
                e.setTargetType(AclTargets.FOLDER);
                e.setTargetId(folderId);
                e.setGranteeType(g.granteeType());
                e.setGranteeId(g.granteeId());
                e.setPermBits(g.permBits());
                e.setCreatedBy(me);
                aclMapper.insert(e);
            }
            auditService.human("FOLDER_ACL", AclTargets.FOLDER, folderId, folder.getName(), kv("grants", grants));
        }
        return acl(folderId);
    }

    /** People, roles and organisations that can be granted a right on the folder. */
    public List<Grantee> grantees(Long folderId, String keyword) {
        aclService.require(UserContext.get(), AclTargets.FOLDER, folderId, PermBits.MANAGE_PERM);
        long tenant = TenantContext.get();
        String k = StringUtils.hasText(keyword) ? keyword.trim() : null;
        List<Grantee> out = new ArrayList<>();
        roleMapper.selectList(Wrappers.<SysRole>lambdaQuery().eq(SysRole::getTenantId, tenant).eq(SysRole::getDeletedAt, 0L)
                        .like(k != null, SysRole::getName, k).last("LIMIT 50"))
                .forEach(r -> out.add(new Grantee("ROLE", r.getId(), r.getName())));
        orgMapper.selectList(Wrappers.<SysOrg>lambdaQuery().eq(SysOrg::getTenantId, tenant).eq(SysOrg::getDeletedAt, 0L)
                        .like(k != null, SysOrg::getName, k).last("LIMIT 50"))
                .forEach(o -> out.add(new Grantee("ORG", o.getId(), o.getName())));
        userMapper.selectList(Wrappers.<SysUser>lambdaQuery().eq(SysUser::getTenantId, tenant).eq(SysUser::getDeletedAt, 0L)
                        .eq(SysUser::getEnabled, true)
                        .and(k != null, w -> w.like(SysUser::getDisplayName, k).or().like(SysUser::getUsername, k))
                        .last("LIMIT 50"))
                .forEach(u -> out.add(new Grantee("USER", u.getId(),
                        (StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : "") + "（" + u.getUsername() + "）")));
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private List<AclRow> rows(Folder f, String inheritedFrom) {
        return aclMapper.selectList(Wrappers.<SysAclEntry>lambdaQuery()
                        .eq(SysAclEntry::getTenantId, TenantContext.get())
                        .eq(SysAclEntry::getTargetType, AclTargets.FOLDER).eq(SysAclEntry::getTargetId, f.getId()))
                .stream().map(e -> {
                    long bits = e.getPermBits() == null ? 0L : e.getPermBits();
                    return new AclRow(e.getGranteeType(), e.getGranteeId(), granteeName(e.getGranteeType(), e.getGranteeId()),
                            bits, aclService.permissionNames(bits), inheritedFrom);
                }).toList();
    }

    private String granteeName(String type, Long id) {
        return switch (type) {
            case "USER" -> directory.name(id);
            case "ROLE" -> {
                SysRole r = roleMapper.selectById(id);
                yield r == null || !Objects.equals(r.getTenantId(), TenantContext.get()) ? null : r.getName();
            }
            default -> {
                SysOrg o = orgMapper.selectById(id);
                yield o == null || !Objects.equals(o.getTenantId(), TenantContext.get()) ? null : o.getName();
            }
        };
    }

    private List<Folder> alive() {
        return folderMapper.selectList(Wrappers.<Folder>lambdaQuery()
                .eq(Folder::getTenantId, TenantContext.get()).eq(Folder::getDeletedAt, 0L));
    }

    private Folder find(Long id) {
        return folderMapper.selectOne(Wrappers.<Folder>lambdaQuery().eq(Folder::getId, id)
                .eq(Folder::getTenantId, TenantContext.get()).eq(Folder::getDeletedAt, 0L));
    }

    private Folder require(Long id) {
        Folder f = find(id);
        if (f == null) {
            throw BizException.of(ErrorCode.FOLDER_NOT_FOUND, "目录不存在：" + id);
        }
        return f;
    }

    private static LocalDateTime at(Long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault());
    }
}
