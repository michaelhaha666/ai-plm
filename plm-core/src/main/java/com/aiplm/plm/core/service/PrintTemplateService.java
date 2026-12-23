package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysPrintTemplate;
import com.aiplm.plm.core.mapper.SysPrintTemplateMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Print layouts: which title, sections and signature columns a printed form has. The page does the drawing. */
@Service
@RequiredArgsConstructor
public class PrintTemplateService {

    private static final Set<String> BIZ_TYPES = Set.of("CHANGE_NOTICE");
    private static final Set<String> PAPERS = Set.of("A4", "A5", "A3");

    private final SysPrintTemplateMapper mapper;
    private final ObjectMapper json;
    private final AclService aclService;
    private final AuditService auditService;

    public record TemplateVO(Long id, String bizType, String name, JsonNode layout, boolean isDefault, boolean enabled) {
    }

    /** Usable layouts, the default first. {@code all} includes disabled ones, for administration. */
    public List<TemplateVO> list(String bizType, boolean all) {
        requireBizType(bizType);
        return mapper.selectList(Wrappers.<SysPrintTemplate>lambdaQuery()
                        .eq(SysPrintTemplate::getTenantId, TenantContext.get()).eq(SysPrintTemplate::getDeletedAt, 0L)
                        .eq(SysPrintTemplate::getBizType, bizType).eq(!all, SysPrintTemplate::getEnabled, true)
                        .orderByDesc(SysPrintTemplate::getIsDefault).orderByAsc(SysPrintTemplate::getId))
                .stream().map(this::toVO).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public TemplateVO save(Long id, String bizType, String name, JsonNode layout, boolean isDefault, boolean enabled) {
        requireAdmin();
        requireBizType(bizType);
        if (!StringUtils.hasText(name) || name.trim().length() > 100) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "模板名称必填，最多 100 字");
        }
        checkLayout(layout);
        if (isDefault && !enabled) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "默认模板不能停用");
        }
        long dup = mapper.selectCount(Wrappers.<SysPrintTemplate>lambdaQuery()
                .eq(SysPrintTemplate::getTenantId, TenantContext.get()).eq(SysPrintTemplate::getDeletedAt, 0L)
                .eq(SysPrintTemplate::getBizType, bizType).eq(SysPrintTemplate::getName, name.trim())
                .ne(id != null, SysPrintTemplate::getId, id));
        if (dup > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "已有同名模板：" + name.trim());
        }
        SysPrintTemplate t = id == null ? new SysPrintTemplate() : require(id);
        t.setBizType(bizType);
        t.setName(name.trim());
        t.setLayoutJson(layout.toString());
        t.setIsDefault(isDefault);
        t.setEnabled(enabled);
        t.setUpdatedBy(UserContext.get());
        try (var scope = auditService.scope()) {
            if (isDefault) {
                mapper.update(null, Wrappers.<SysPrintTemplate>lambdaUpdate().set(SysPrintTemplate::getIsDefault, false)
                        .eq(SysPrintTemplate::getTenantId, TenantContext.get()).eq(SysPrintTemplate::getBizType, bizType));
            }
            if (id == null) {
                t.setTenantId(TenantContext.get());
                t.setDeletedAt(0L);
                t.setCreatedBy(UserContext.get());
                mapper.insert(t);
            } else {
                mapper.updateById(t);
            }
            auditService.human("PRINT_TEMPLATE_SAVE", AclTargets.SYS, t.getId(), t.getName(), kv("bizType", bizType));
        }
        return toVO(t);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        requireAdmin();
        SysPrintTemplate t = require(id);
        if (Boolean.TRUE.equals(t.getIsDefault())) {
            throw BizException.of(ErrorCode.CONFLICT, "默认模板不能删除，请先把另一个模板设为默认");
        }
        try (var scope = auditService.scope()) {
            mapper.update(null, Wrappers.<SysPrintTemplate>lambdaUpdate()
                    .set(SysPrintTemplate::getDeletedAt, System.currentTimeMillis())
                    .set(SysPrintTemplate::getUpdatedBy, UserContext.get()).eq(SysPrintTemplate::getId, id));
            auditService.human("PRINT_TEMPLATE_DELETE", AclTargets.SYS, id, t.getName(), kv("bizType", t.getBizType()));
        }
    }

    private static void checkLayout(JsonNode l) {
        if (l == null || !l.isObject() || !StringUtils.hasText(l.path("title").asText(null))) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "版式缺少标题");
        }
        if (!PAPERS.contains(l.path("paper").asText("A4"))) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "纸张只支持 A3 / A4 / A5");
        }
        if (!l.path("sections").isArray() || !l.path("signatures").isArray() || l.path("signatures").size() > 8) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "版式的打印区块或签字栏不合法（签字栏最多 8 个）");
        }
    }

    private void requireAdmin() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
    }

    private static void requireBizType(String bizType) {
        if (bizType == null || !BIZ_TYPES.contains(bizType)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "不支持的打印单据：" + bizType);
        }
    }

    private SysPrintTemplate require(Long id) {
        SysPrintTemplate t = mapper.selectById(id);
        if (t == null || !Objects.equals(t.getTenantId(), TenantContext.get()) || !Objects.equals(t.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "打印模板不存在：" + id);
        }
        return t;
    }

    private TemplateVO toVO(SysPrintTemplate t) {
        try {
            return new TemplateVO(t.getId(), t.getBizType(), t.getName(), json.readTree(t.getLayoutJson()),
                    Boolean.TRUE.equals(t.getIsDefault()), Boolean.TRUE.equals(t.getEnabled()));
        } catch (JsonProcessingException e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "打印模板 " + t.getName() + " 的版式已损坏");
        }
    }
}
