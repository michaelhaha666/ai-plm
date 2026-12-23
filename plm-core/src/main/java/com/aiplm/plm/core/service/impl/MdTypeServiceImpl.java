package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.domain.MdIba;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.MdTypeIba;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.dto.BindIbaCmd;
import com.aiplm.plm.core.dto.CreateTypeCmd;
import com.aiplm.plm.core.dto.TypeFieldVO;
import com.aiplm.plm.core.mapper.MdIbaMapper;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.MdTypeIbaMapper;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.service.MdTypeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Object types and the attributes assigned to them; the UI builds its forms from this. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MdTypeServiceImpl implements MdTypeService {

    private static final String DEFAULT_TYPE_KIND = "SOFT";

    private final MdTypeDefinitionMapper typeMapper;
    private final MdTypePolicyMapper typePolicyMapper;
    private final MdTypeIbaMapper typeIbaMapper;
    private final MdIbaMapper ibaMapper;
    private final AclService aclService;

    @Override
    public List<MdTypeDefinition> listTypes() {
        return typeMapper.selectList(Wrappers.<MdTypeDefinition>lambdaQuery()
                .eq(MdTypeDefinition::getTenantId, TenantContext.get())
                .eq(MdTypeDefinition::getEnabled, Boolean.TRUE)
                .eq(MdTypeDefinition::getDeletedAt, 0L)
                .orderByAsc(MdTypeDefinition::getSortOrder)
                .orderByAsc(MdTypeDefinition::getId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdTypeDefinition createType(CreateTypeCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        Long dup = typeMapper.selectCount(Wrappers.<MdTypeDefinition>lambdaQuery()
                .eq(MdTypeDefinition::getTenantId, tenantId)
                .eq(MdTypeDefinition::getTypeCode, cmd.typeCode())
                .eq(MdTypeDefinition::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "类型编码已存在：" + cmd.typeCode());
        }

        MdTypeDefinition type = new MdTypeDefinition();
        type.setTenantId(tenantId);
        type.setTypeCode(cmd.typeCode());
        type.setName(cmd.name());
        type.setTypeKind(StringUtils.hasText(cmd.typeKind()) ? cmd.typeKind() : DEFAULT_TYPE_KIND);
        type.setDescription(cmd.description());
        type.setEnabled(Boolean.TRUE);
        type.setSortOrder(0);
        type.setDeletedAt(0L);
        type.setCreatedBy(userId);
        type.setUpdatedBy(userId);
        typeMapper.insert(type);

        if (cmd.numberRuleId() != null || cmd.lifecycleTemplateId() != null || cmd.versionRuleId() != null) {
            MdTypePolicy policy = new MdTypePolicy();
            policy.setTenantId(tenantId);
            policy.setTypeId(type.getId());
            policy.setNumberRuleId(cmd.numberRuleId());
            policy.setLifecycleTemplateId(cmd.lifecycleTemplateId());
            policy.setVersionRuleId(cmd.versionRuleId());
            typePolicyMapper.insert(policy);
        } else {
            log.warn("类型 {} 未绑定任何策略，该类型下无法取号建物料", cmd.typeCode());
        }
        return type;
    }

    @Override
    public List<TypeFieldVO> fieldsOf(Long typeId) {
        long tenantId = TenantContext.get();
        List<MdTypeIba> links = typeIbaMapper.selectList(Wrappers.<MdTypeIba>lambdaQuery()
                .eq(MdTypeIba::getTenantId, tenantId)
                .eq(MdTypeIba::getTypeId, typeId)
                .orderByAsc(MdTypeIba::getSortOrder));
        if (links.isEmpty()) {
            return List.of();
        }
        List<Long> ibaIds = links.stream().map(MdTypeIba::getIbaId).distinct().toList();
        // 一次取回全部定义，避免逐条查（N+1）
        Map<Long, MdIba> defs = ibaMapper.selectList(Wrappers.<MdIba>lambdaQuery()
                        .in(MdIba::getId, ibaIds)
                        .eq(MdIba::getDeletedAt, 0L)).stream()
                .collect(Collectors.toMap(MdIba::getId, Function.identity(), (a, b) -> a));

        List<TypeFieldVO> result = new ArrayList<>(links.size());
        for (MdTypeIba link : links) {
            MdIba def = defs.get(link.getIbaId());
            if (def == null || !Boolean.TRUE.equals(def.getEnabled())) {
                // 定义被删/停用，挂钩关系悬空 —— 跳过但留日志，
                // 这样"字段莫名消失"能查到原因，而不是静默不见
                log.warn("类型 {} 挂钩的 IBA {} 不存在或已停用，已跳过", typeId, link.getIbaId());
                continue;
            }
            result.add(merge(link, def));
        }
        result.sort(Comparator.comparingInt(TypeFieldVO::sortOrder));
        return result;
    }

    @Override
    public Map<String, TypeFieldVO> fieldMapOf(Long typeId) {
        Map<String, TypeFieldVO> map = new LinkedHashMap<>();
        for (TypeFieldVO f : fieldsOf(typeId)) {
            map.put(f.ibaCode(), f);
        }
        return map;
    }

    /**
     * 合并 md_type_iba（挂钩，可覆写）与 md_iba（定义）。
     *
     * <p>覆写优先级：md_type_iba 的非空值 → md_iba 的值。
     * 这样"同一属性挂不同类型可有不同必填要求"才成立。
     */
    private TypeFieldVO merge(MdTypeIba link, MdIba def) {
        boolean required = link.getRequired() != null
                ? Boolean.TRUE.equals(link.getRequired())
                : Boolean.TRUE.equals(def.getRequired());
        boolean searchable = link.getSearchable() != null
                ? Boolean.TRUE.equals(link.getSearchable())
                : Boolean.TRUE.equals(def.getSearchable());
        String defaultValue = link.getDefaultValue() != null
                ? link.getDefaultValue()
                : def.getDefaultValue();
        return new TypeFieldVO(
                def.getId(),
                def.getIbaCode(),
                def.getName(),
                def.getDataType(),
                required,
                searchable,
                defaultValue,
                def.getConstraintsJson(),
                def.getDescription(),
                link.getSortOrder() == null ? 0 : link.getSortOrder());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TypeFieldVO bindIba(Long typeId, BindIbaCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();

        MdTypeDefinition type = typeMapper.selectById(typeId);
        if (type == null || !Objects.equals(type.getTenantId(), tenantId)
                || !Boolean.TRUE.equals(type.getEnabled())) {
            throw BizException.of(ErrorCode.PART_TYPE_NOT_FOUND, "物料类型不存在或已停用：" + typeId);
        }
        MdIba def = ibaMapper.selectById(cmd.ibaId());
        if (def == null || !Objects.equals(def.getTenantId(), tenantId)
                || !Boolean.TRUE.equals(def.getEnabled())) {
            throw BizException.of(ErrorCode.IBA_NOT_FOUND, "属性定义不存在或已停用：" + cmd.ibaId());
        }

        MdTypeIba existing = typeIbaMapper.selectOne(Wrappers.<MdTypeIba>lambdaQuery()
                .eq(MdTypeIba::getTypeId, typeId)
                .eq(MdTypeIba::getIbaId, cmd.ibaId()));

        int sortOrder = cmd.sortOrder() != null
                ? cmd.sortOrder()
                : (existing == null ? nextSortOrder(typeId)
                                    : (existing.getSortOrder() == null ? 0 : existing.getSortOrder()));

        MdTypeIba saved;
        if (existing == null) {
            MdTypeIba link = new MdTypeIba();
            link.setTenantId(tenantId);
            link.setTypeId(typeId);
            link.setIbaId(cmd.ibaId());
            link.setRequired(cmd.required());
            link.setSearchable(cmd.searchable());
            link.setDefaultValue(cmd.defaultValue());
            link.setSortOrder(sortOrder);
            typeIbaMapper.insert(link);
            saved = link;
        } else {
            // ⚠️ 这里必须用 LambdaUpdateWrapper 显式 set，不能用 updateById。
            //
            // required / searchable 是三态：NULL=继承、0/1=覆写（见 V1_6 迁移）。
            // 而 MyBatis-Plus 默认 FieldStrategy=NOT_NULL 会把实体里的 null 字段
            // 整段从 UPDATE 的 SET 子句里剔掉 —— 于是"把覆写改回继承"
            // （传 null）会静默变成"什么都不改"，用户看到的是"改了没反应"。
            typeIbaMapper.update(null, Wrappers.<MdTypeIba>lambdaUpdate()
                    .eq(MdTypeIba::getId, existing.getId())
                    .set(MdTypeIba::getRequired, cmd.required())
                    .set(MdTypeIba::getSearchable, cmd.searchable())
                    .set(MdTypeIba::getDefaultValue, cmd.defaultValue())
                    .set(MdTypeIba::getSortOrder, sortOrder));
            saved = existing;
        }

        // 一律从库里回读再合并。
        // 之前这里读的是内存对象，导致绑定接口返回 required=true（内存是 null，回落到定义）
        // 而紧接着的 fieldsOf 返回 required=false（库里被写成了 0）——
        // 同一份绑定，两个接口给相反答案。
        MdTypeIba reread = typeIbaMapper.selectById(saved.getId());
        log.info("类型 {} 绑定属性 {}（{}）", type.getTypeCode(), def.getIbaCode(), def.getName());
        return merge(reread == null ? saved : reread, def);
    }

    private int nextSortOrder(Long typeId) {
        List<MdTypeIba> links = typeIbaMapper.selectList(Wrappers.<MdTypeIba>lambdaQuery()
                .eq(MdTypeIba::getTypeId, typeId));
        return links.stream()
                .map(MdTypeIba::getSortOrder)
                .filter(Objects::nonNull)
                .max(Integer::compareTo)
                .orElse(0) + 10;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unbindIba(Long typeId, Long ibaId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        typeIbaMapper.delete(Wrappers.<MdTypeIba>lambdaQuery()
                .eq(MdTypeIba::getTypeId, typeId)
                .eq(MdTypeIba::getIbaId, ibaId));
    }
}
