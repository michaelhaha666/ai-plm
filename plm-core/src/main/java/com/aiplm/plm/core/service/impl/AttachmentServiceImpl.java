package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Attachment;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.dto.AttachmentVO;
import com.aiplm.plm.core.mapper.AttachmentMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.service.AttachmentService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.ChangeService;
import com.aiplm.plm.core.service.VaultFileService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 附件。见 {@link AttachmentService} 关于"通用表 + 白名单"的说明。
 *
 * <p><b>权限判定不在这里写第二遍</b>：附件本身没有"谁能看"的语义，
 * 它继承宿主对象的可见性 —— 问题的附件能不能看，取决于这个问题能不能看
 * （{@code ChangeService#requireVisibleIssue}）。在附件侧另写一套
 * "作者可见"的判断，两处规则迟早不一致，而不一致的方向总是"附件比宿主更宽松"。
 */
@Service
@RequiredArgsConstructor
public class AttachmentServiceImpl implements AttachmentService {

    /** 已定义归属规则的 ownerType。见 {@link AttachmentService} 的类注释 */
    private static final Set<String> OWNERS = Set.of(OWNER_CHANGE_ISSUE);

    private final AttachmentMapper attachmentMapper;
    private final SysUserMapper userMapper;
    private final VaultFileService vaultFileService;
    private final ChangeService changeService;
    private final AuditService auditService;

    @Override
    public List<AttachmentVO> list(String ownerType, Long ownerId) {
        requireOwner(ownerType, ownerId);
        long tenantId = TenantContext.get();
        List<Attachment> rows = attachmentMapper.selectList(Wrappers.<Attachment>lambdaQuery()
                .eq(Attachment::getTenantId, tenantId)
                .eq(Attachment::getOwnerType, ownerType)
                .eq(Attachment::getOwnerId, ownerId)
                .eq(Attachment::getDeletedAt, 0L)
                .orderByAsc(Attachment::getSortOrder, Attachment::getId));
        Map<Long, String> names = displayNames(rows.stream().map(Attachment::getCreatedBy).toList());
        Map<Long, VaultFile> files = filesOf(rows.stream().map(Attachment::getFileId).toList());
        return rows.stream().map(a -> toVO(a, names, files)).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AttachmentVO attach(String ownerType, Long ownerId, Long fileId, String purpose) {
        requireOwner(ownerType, ownerId);
        if (fileId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定 fileId（先上传文件，再挂附件）");
        }
        VaultFile file = vaultFileService.require(fileId);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        int next = safeInt(attachmentMapper.selectCount(Wrappers.<Attachment>lambdaQuery()
                .eq(Attachment::getTenantId, tenantId)
                .eq(Attachment::getOwnerType, ownerType)
                .eq(Attachment::getOwnerId, ownerId)
                .eq(Attachment::getDeletedAt, 0L)));
        try (var scope = auditService.scope()) {
            Attachment a = new Attachment();
            a.setTenantId(tenantId);
            a.setOwnerType(ownerType);
            a.setOwnerId(ownerId);
            a.setFileId(file.getId());
            a.setPurpose(StringUtils.hasText(purpose) ? purpose.trim() : null);
            a.setSortOrder(next);
            a.setCreatedBy(userId);
            a.setDeletedAt(0L);
            attachmentMapper.insert(a);
            auditService.human("ATTACHMENT_ATTACH", ownerType, ownerId, null,
                    kv("fileId", file.getId(), "fileName", file.getFileName(), "purpose", purpose));
            return toVO(a, Map.of(), Map.of(file.getId(), file));
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void detach(String ownerType, Long ownerId, Long attachmentId) {
        requireOwner(ownerType, ownerId);
        if (attachmentId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定附件 id");
        }
        long tenantId = TenantContext.get();
        Attachment a = attachmentMapper.selectOne(Wrappers.<Attachment>lambdaQuery()
                .eq(Attachment::getId, attachmentId)
                .eq(Attachment::getTenantId, tenantId)
                .eq(Attachment::getDeletedAt, 0L));
        if (a == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "附件不存在：" + attachmentId);
        }
        // ★ 必须回查归属：只按 id 删的话，一个"知道别人附件 id"的调用方
        //   可以拿任意 ownerId 进来把那个附件摘掉 —— 权限判的是宿主，删的却是别人家的附件
        if (!ownerType.equals(a.getOwnerType()) || !Objects.equals(ownerId, a.getOwnerId())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "附件 " + attachmentId + " 属于 " + a.getOwnerType() + "/" + a.getOwnerId()
                            + "，与本次操作的 " + ownerType + "/" + ownerId + " 不一致");
        }
        a.setDeletedAt(System.currentTimeMillis());
        attachmentMapper.updateById(a);
        try (var scope = auditService.scope()) {
            auditService.human("ATTACHMENT_DETACH", ownerType, ownerId, null,
                    kv("attachmentId", a.getId(), "fileId", a.getFileId()));
        }
    }

    // ------------------------------------------------------------------
    // 归属判定
    // ------------------------------------------------------------------

    /**
     * 宿主存在且对当前用户可见。
     *
     * <p>先过白名单再过宿主：白名单拦的是"这个 ownerType 我根本没定义规则"，
     * 宿主判定拦的是"这个对象你看不到"。顺序反了会先泄露对象是否存在。
     */
    private void requireOwner(String ownerType, Long ownerId) {
        if (!StringUtils.hasText(ownerType) || !OWNERS.contains(ownerType.trim().toUpperCase())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "attachment 暂不开放挂到 " + ownerType + "（已开放：" + OWNERS + "）");
        }
        if (ownerId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "必须指定 ownerId");
        }
        String type = ownerType.trim().toUpperCase();
        switch (type) {
            case OWNER_CHANGE_ISSUE -> changeService.requireVisibleIssue(ownerId);
            default -> throw BizException.of(ErrorCode.PARAM_INVALID, "未实现的 ownerType：" + type);
        }
    }

    /** selectCount 返回 Long；一个对象的附件数不会超过 int，超了说明数据已经坏了，显式炸比静默截断好 */
    private static int safeInt(Long n) {
        return Math.toIntExact(n == null ? 0L : n);
    }

    private AttachmentVO toVO(Attachment a, Map<Long, String> names, Map<Long, VaultFile> files) {
        VaultFile f = files.get(a.getFileId());
        return new AttachmentVO(a.getId(), a.getOwnerType(), a.getOwnerId(), a.getFileId(),
                f == null ? null : f.getFileName(), f == null ? null : f.getFileSize(),
                a.getPurpose(), a.getSortOrder(), a.getCreatedBy(),
                a.getCreatedBy() == null ? null : names.get(a.getCreatedBy()), a.getCreatedAt());
    }

    private Map<Long, VaultFile> filesOf(List<Long> fileIds) {
        // VaultFileService 没有批量接口，这里只查库读元数据（不下文件内容），逐条取即可：
        // 一个对象的附件通常是几个到十几个，不值得为它先加一个批量方法
        return fileIds.stream().filter(Objects::nonNull).distinct()
                .map(id -> {
                    try {
                        return vaultFileService.require(id);
                    } catch (RuntimeException e) {
                        return null;   // 文件已被清理：附件行还在，显示时留空而不是整个列表 500
                    }
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(VaultFile::getId, v -> v, (x, y) -> x));
    }

    private Map<Long, String> displayNames(List<Long> ids) {
        List<Long> uniq = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (uniq.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectList(Wrappers.<SysUser>lambdaQuery().in(SysUser::getId, uniq))
                .stream()
                .collect(Collectors.toMap(SysUser::getId,
                        u -> StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername(),
                        (a, b) -> a));
    }

}
