package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdIba;
import com.aiplm.plm.core.domain.MdIbaValue;
import com.aiplm.plm.core.domain.MdTypeIba;
import com.aiplm.plm.core.dto.CreateIbaCmd;
import com.aiplm.plm.core.dto.IbaDefVO;
import com.aiplm.plm.core.iba.IbaProjection;
import com.aiplm.plm.core.mapper.MdIbaMapper;
import com.aiplm.plm.core.mapper.MdIbaValueMapper;
import com.aiplm.plm.core.mapper.MdTypeIbaMapper;
import com.aiplm.plm.core.service.MdIbaService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Definitions of configurable attributes. */
@Slf4j
@Service
@RequiredArgsConstructor
public class MdIbaServiceImpl implements MdIbaService {

    /**
     * 允许的类型。与 {@code md_iba.data_type} 的注释、
     * {@link IbaProjection#project} 的 switch 分支**必须三方一致** ——
     * 这里多一个值就会在写值时炸，少一个值就会在配置时被误拒。
     */
    private static final Set<String> DATA_TYPES = Set.of(
            "STRING", "INTEGER", "DECIMAL", "BOOLEAN", "DATE", "DATETIME", "ENUM", "URL", "REFERENCE");

    private final MdIbaMapper ibaMapper;
    private final AclService aclService;
    private final MdTypeIbaMapper typeIbaMapper;
    private final MdIbaValueMapper valueMapper;
    private final ObjectMapper objectMapper;

    @Override
    public List<IbaDefVO> list(String keyword, Boolean searchableOnly) {
        List<MdIba> rows = ibaMapper.selectList(Wrappers.<MdIba>lambdaQuery()
                .eq(MdIba::getTenantId, TenantContext.get())
                .eq(MdIba::getDeletedAt, 0L)
                .eq(Boolean.TRUE.equals(searchableOnly), MdIba::getSearchable, Boolean.TRUE)
                .and(StringUtils.hasText(keyword), q -> q
                        .like(MdIba::getIbaCode, keyword)
                        .or()
                        .like(MdIba::getName, keyword))
                .orderByAsc(MdIba::getSortOrder)
                .orderByAsc(MdIba::getId));
        return rows.stream().map(MdIbaServiceImpl::toVO).toList();
    }

    @Override
    public IbaDefVO get(Long id) {
        return toVO(requireIba(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IbaDefVO create(CreateIbaCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        String code = cmd.ibaCode() == null ? null : cmd.ibaCode().trim();
        if (!StringUtils.hasText(code)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "属性编码不能为空");
        }

        Long dup = ibaMapper.selectCount(Wrappers.<MdIba>lambdaQuery()
                .eq(MdIba::getTenantId, tenantId)
                .eq(MdIba::getIbaCode, code)
                .eq(MdIba::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "属性编码已存在：" + code);
        }

        String dataType = normalizeDataType(cmd.dataType());
        validateConstraints(dataType, cmd.constraintsJson());

        MdIba def = new MdIba();
        def.setTenantId(tenantId);
        def.setIbaCode(code);
        def.setName(StringUtils.hasText(cmd.name()) ? cmd.name() : code);
        def.setDataType(dataType);
        def.setDefaultValue(cmd.defaultValue());
        def.setConstraintsJson(cmd.constraintsJson());
        def.setSearchable(Boolean.TRUE.equals(cmd.searchable()));
        def.setRequired(Boolean.TRUE.equals(cmd.required()));
        def.setDescription(cmd.description());
        def.setSortOrder(cmd.sortOrder() == null ? 0 : cmd.sortOrder());
        def.setEnabled(Boolean.TRUE);
        def.setDeletedAt(0L);
        def.setCreatedBy(UserContext.get());
        def.setUpdatedBy(UserContext.get());
        ibaMapper.insert(def);
        log.info("新建 IBA 属性 {}（{}，{}，searchable={}）",
                code, def.getName(), dataType, def.getSearchable());
        return toVO(def);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public IbaDefVO update(Long id, CreateIbaCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        MdIba def = requireIba(id);

        String dataType = cmd.dataType() == null
                ? def.getDataType()
                : normalizeDataType(cmd.dataType());

        // 改类型是最危险的一次配置变更：老值是按老类型投影的。
        // 典型的坏结果：STRING→DECIMAL 后，老值的 value_text 是 "40Cr" 这种原文，
        // 而新查询会把输入编码成定宽 26 位数字串去比 —— 一条也匹配不上，
        // 用户看到的是"改完类型后按这个属性搜不出任何东西"。
        // 所以有值就直接拒绝，把"要么清干净、要么新建属性"这个选择交回给配置人。
        if (!Objects.equals(dataType, def.getDataType())) {
            long valueCount = countValues(def.getIbaCode());
            if (valueCount > 0) {
                throw BizException.of(ErrorCode.IBA_TYPE_MISMATCH,
                        "属性 " + def.getIbaCode() + " 已有 " + valueCount + " 条值，"
                                + "不能把类型从 " + def.getDataType() + " 改为 " + dataType
                                + "。请新建一个属性，或先清理这些值");
            }
        }
        validateConstraints(dataType, cmd.constraintsJson());

        boolean turningSearchableOn = Boolean.TRUE.equals(cmd.searchable())
                && !Boolean.TRUE.equals(def.getSearchable());

        // 用 LambdaUpdateWrapper 显式 set，而不是 update 实体 + updateById：
        // constraintsJson / defaultValue / description 都可能要改成 null，
        // 而 MyBatis-Plus 默认 FieldStrategy=NOT_NULL 会把 null 字段整段丢掉，
        // 于是"清空约束"这个操作会静默不生效。
        ibaMapper.update(null, Wrappers.<MdIba>lambdaUpdate()
                .eq(MdIba::getId, def.getId())
                .eq(MdIba::getTenantId, tenantId)
                .set(cmd.name() != null, MdIba::getName, cmd.name())
                .set(MdIba::getDataType, dataType)
                .set(MdIba::getDefaultValue, cmd.defaultValue())
                .set(cmd.constraintsJson() != null, MdIba::getConstraintsJson, cmd.constraintsJson())
                .set(cmd.searchable() != null, MdIba::getSearchable, Boolean.TRUE.equals(cmd.searchable()))
                .set(cmd.required() != null, MdIba::getRequired, Boolean.TRUE.equals(cmd.required()))
                .set(MdIba::getDescription, cmd.description())
                .set(cmd.sortOrder() != null, MdIba::getSortOrder, cmd.sortOrder())
                .set(MdIba::getUpdatedBy, UserContext.get()));

        // 0 → 1 时立刻重算，否则"能检索"是假的：
        // 老值的 value_text 是 NULL，索引 idx_iba_search(iba_code, value_text) 里根本没它们。
        if (turningSearchableOn) {
            int n = reindex(def.getIbaCode());
            log.info("属性 {} 打开检索，已重算 {} 条历史值的投影", def.getIbaCode(), n);
        }
        return toVO(requireIba(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setEnabled(Long id, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdIba def = requireIba(id);
        ibaMapper.update(null, Wrappers.<MdIba>lambdaUpdate()
                .eq(MdIba::getId, def.getId())
                .set(MdIba::getEnabled, enabled)
                .set(MdIba::getUpdatedBy, UserContext.get()));
        log.info("属性 {} 已{}", def.getIbaCode(), enabled ? "启用" : "停用");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void softDelete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        MdIba def = requireIba(id);

        // 摘挂钩：不摘的话，类型表单会一直试图渲染一个已删的字段
        // （fieldsOf 里会 WARN 并跳过，但每次列表都刷一条日志，且语义混乱）
        int unbound = typeIbaMapper.delete(Wrappers.<MdTypeIba>lambdaQuery()
                .eq(MdTypeIba::getIbaId, def.getId()));

        ibaMapper.update(null, Wrappers.<MdIba>lambdaUpdate()
                .eq(MdIba::getId, def.getId())
                .set(MdIba::getDeletedAt, System.currentTimeMillis())
                .set(MdIba::getEnabled, Boolean.FALSE)
                .set(MdIba::getUpdatedBy, UserContext.get()));

        long orphan = countValues(def.getIbaCode());
        if (orphan > 0) {
            log.warn("属性 {} 已删除，但有 {} 条历史属性值被保留（历史版本仍可查，但不再有字段定义）",
                    def.getIbaCode(), orphan);
        }
        log.info("删除 IBA 属性 {}，同时解除 {} 个类型上的挂钩", def.getIbaCode(), unbound);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int reindex(String ibaCode) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long tenantId = TenantContext.get();
        MdIba def = ibaMapper.selectOne(Wrappers.<MdIba>lambdaQuery()
                .eq(MdIba::getTenantId, tenantId)
                .eq(MdIba::getIbaCode, ibaCode)
                .eq(MdIba::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (def == null) {
            throw BizException.of(ErrorCode.IBA_NOT_FOUND, "属性不存在：" + ibaCode);
        }

        List<MdIbaValue> rows = valueMapper.selectList(Wrappers.<MdIbaValue>lambdaQuery()
                .eq(MdIbaValue::getTenantId, tenantId)
                .eq(MdIbaValue::getIbaCode, ibaCode));
        int done = 0;
        for (MdIbaValue row : rows) {
            if (row.getValueJson() == null) {
                continue;
            }
            Object raw = IbaProjection.parseRaw(row.getValueJson(), objectMapper);
            IbaProjection.Projection p = IbaProjection.project(
                    def.getDataType(), raw, def.getConstraintsJson(),
                    Boolean.TRUE.equals(def.getSearchable()), objectMapper);
            // 同样用显式 set：searchable 关掉时要把投影列**写回 NULL**，
            // 用 updateById 是写不回去的（null 被 FieldStrategy 吃掉），
            // 结果就是"关了检索但索引里还留着旧值"，查得到不该查到的数据。
            valueMapper.update(null, Wrappers.<MdIbaValue>lambdaUpdate()
                    .eq(MdIbaValue::getId, row.getId())
                    .set(MdIbaValue::getValueText, p.text())
                    .set(MdIbaValue::getValueNum, p.num()));
            done++;
        }
        return done;
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    /**
     * 取定义（不限启用状态）。
     *
     * <p>刻意<b>不</b>过滤 {@code enabled}：停用的属性必须还能被查出来、
     * 还能被重新启用。只在真删掉（{@code deleted_at > 0}）时才当作不存在。
     */
    private MdIba requireIba(Long id) {
        MdIba def = id == null ? null : ibaMapper.selectById(id);
        if (def == null || !Objects.equals(def.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.IBA_NOT_FOUND, "属性定义不存在：" + id);
        }
        if (def.getDeletedAt() != null && def.getDeletedAt() > 0) {
            throw BizException.of(ErrorCode.IBA_NOT_FOUND, "属性定义已删除：" + id);
        }
        return def;
    }

    private long countValues(String ibaCode) {
        Long n = valueMapper.selectCount(Wrappers.<MdIbaValue>lambdaQuery()
                .eq(MdIbaValue::getTenantId, TenantContext.get())
                .eq(MdIbaValue::getIbaCode, ibaCode));
        return n == null ? 0L : n;
    }

    private String normalizeDataType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "STRING";
        }
        String t = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (!DATA_TYPES.contains(t)) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "不支持的属性类型：" + raw + "，可用：" + DATA_TYPES);
        }
        return t;
    }

    /**
     * 约束配置是 JSON，配置时就要校验。
     *
     * <p>不校验的话，写坏一个正则要到**用户填那个字段时**才炸，
     * 而那时错误信息会落在业务操作上（"保存物料失败"），
     * 排查方向会指向物料而不是属性配置。
     */
    private void validateConstraints(String dataType, String constraintsJson) {
        if (!StringUtils.hasText(constraintsJson)) {
            return;
        }
        try {
            objectMapper.readTree(constraintsJson);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "约束配置不是合法 JSON：" + constraintsJson);
        }
        if ("ENUM".equals(dataType)) {
            // ENUM 没给枚举列表 = 该类型退化成无限自由文本，
            // 与 STRING 无区别但语义上被当成"有受控值" —— 明确提示而不是放行
            log.warn("属性类型为 ENUM 但约束里没有枚举列表，将不做取值校验：{}", constraintsJson);
        }
    }

    static IbaDefVO toVO(MdIba d) {
        return new IbaDefVO(
                d.getId(),
                d.getIbaCode(),
                d.getName(),
                d.getDataType(),
                d.getDefaultValue(),
                d.getConstraintsJson(),
                Boolean.TRUE.equals(d.getSearchable()),
                Boolean.TRUE.equals(d.getRequired()),
                d.getDescription(),
                d.getSortOrder() == null ? 0 : d.getSortOrder(),
                Boolean.TRUE.equals(d.getEnabled()));
    }
}
