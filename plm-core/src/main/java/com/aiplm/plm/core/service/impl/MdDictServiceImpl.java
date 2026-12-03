package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.dto.DictTypeVO;
import com.aiplm.plm.core.mapper.MdDictMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.MdDictService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 字典：查询 + 维护（P1）。
 *
 * <p>查询这一半从项目第一天就在（前端所有下拉框、AI 的"探字典"工具都靠它）。
 * 这一轮补的是<b>维护</b>那一半 —— 在此之前要加一个材质、改一个变更类别，
 * 只能写 SQL 直接改库。而"能写 SQL 才能改配置"等于没有配置。
 *
 * <p>★ 但字典不能做成"随便 CRUD 的一张表"，因为它里面有两类截然不同的行：
 *
 * <pre>
 *   用户数据（MATERIAL / HEAT_TREATMENT …）   随便加、随便删、随便停用
 *   系统内置（CHANGE_TRANSITION / CHANGE_IMPACT_STRATEGY …）  只能改显示名与排序
 * </pre>
 *
 * 后者是"流程即数据"的载体（docs/21）：{@code ChangeServiceImpl} 直接读
 * {@code md_dict(CHANGE_TRANSITION)} 决定"这个动作能不能走、走完到哪"，
 * {@code ImpactStrategy} 注册表按 {@code md_dict(CHANGE_IMPACT_STRATEGY)} 的 code 分派执行器。
 * 删掉一行 = 审批链断一节，而故障现象会伪装成"这个动作不支持"，
 * 完全指向不到"是谁把字典项删了"。
 *
 * <p>★ 第二件必须挡住的事：<b>{@code ext_json} 必须是合法 JSON</b>。
 * 审批链的 {@code to} / {@code needComment} 就存在这一列里。写坏了，
 * 读的一方（{@code TransitionRule}）解析失败 —— 而解析失败最容易的写法是
 * 吞异常、当成"没有这条规则"，于是某个审批动作<b>静默地不可执行</b>。
 * 所以写的时候就拦，不让它有机会变成一个坏掉的流程。
 */
@Slf4j
@Service
public class MdDictServiceImpl implements MdDictService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MdDictMapper dictMapper;
    private final AclService aclService;

    public MdDictServiceImpl(MdDictMapper dictMapper, AclService aclService) {
        this.dictMapper = dictMapper;
        this.aclService = aclService;
    }

    // ==================== 查询 ====================

    @Override
    public List<MdDict> listByType(String dictType) {
        return dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                .eq(MdDict::getTenantId, TenantContext.get())
                .eq(MdDict::getDictType, dictType)
                .eq(MdDict::getEnabled, Boolean.TRUE)
                .eq(MdDict::getDeletedAt, 0L)
                .orderByAsc(MdDict::getSortOrder)
                .orderByAsc(MdDict::getId));
    }

    @Override
    public Map<String, List<MdDict>> listByTypes(List<String> dictTypes) {
        if (dictTypes == null || dictTypes.isEmpty()) {
            return Map.of();
        }
        List<MdDict> all = dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                .eq(MdDict::getTenantId, TenantContext.get())
                .in(MdDict::getDictType, dictTypes)
                .eq(MdDict::getEnabled, Boolean.TRUE)
                .eq(MdDict::getDeletedAt, 0L)
                .orderByAsc(MdDict::getSortOrder)
                .orderByAsc(MdDict::getId));

        // LinkedHashMap 保住 sql 里的排序；分组后组内顺序不变
        return all.stream().collect(Collectors.groupingBy(
                MdDict::getDictType, LinkedHashMap::new, Collectors.toList()));
    }

    @Override
    public List<DictTypeVO> listTypes() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        List<MdDict> all = dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                .eq(MdDict::getTenantId, TenantContext.get())
                .eq(MdDict::getDeletedAt, 0L));

        Map<String, List<MdDict>> byType = all.stream()
                .collect(Collectors.groupingBy(MdDict::getDictType, LinkedHashMap::new,
                        Collectors.toList()));

        List<DictTypeVO> out = new ArrayList<>();
        byType.forEach((type, items) -> out.add(new DictTypeVO(
                type,
                items.size(),
                items.stream().filter(i -> Boolean.TRUE.equals(i.getIsSystem())).count(),
                items.stream().filter(i -> !Boolean.TRUE.equals(i.getEnabled())).count())));
        // 按类型名排：类型清单是给人扫一眼找东西用的，不该跟着插入顺序飘
        out.sort((a, b) -> a.dictType().compareToIgnoreCase(b.dictType()));
        return out;
    }

    @Override
    public List<MdDict> listAllByType(String dictType) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                .eq(MdDict::getTenantId, TenantContext.get())
                .eq(MdDict::getDictType, dictType)
                .eq(MdDict::getDeletedAt, 0L)
                .orderByAsc(MdDict::getSortOrder)
                .orderByAsc(MdDict::getId));
    }

    // ==================== 维护 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdDict create(MdDict item) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        if (item == null || !StringUtils.hasText(item.getDictType())
                || !StringUtils.hasText(item.getDictCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "字典类型与字典编码都不能为空");
        }
        requireValidExtJson(item.getExtJson());

        Long dup = dictMapper.selectCount(Wrappers.<MdDict>lambdaQuery()
                .eq(MdDict::getTenantId, tenantId)
                .eq(MdDict::getDictType, item.getDictType().trim())
                .eq(MdDict::getDictCode, item.getDictCode().trim())
                .eq(MdDict::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.DICT_CODE_DUPLICATED,
                    "该字典类型下已存在同名编码：" + item.getDictType() + "/" + item.getDictCode());
        }

        item.setId(null);
        item.setTenantId(tenantId);
        item.setDictType(item.getDictType().trim());
        item.setDictCode(item.getDictCode().trim());
        if (!StringUtils.hasText(item.getDictLabel())) {
            item.setDictLabel(item.getDictCode());
        }
        if (item.getSortOrder() == null) {
            item.setSortOrder(nextSortOrder(tenantId, item.getDictType()));
        }
        if (item.getEnabled() == null) {
            item.setEnabled(Boolean.TRUE);
        }
        // ★ 新建的一律不是系统内置：系统内置是流程契约，
        //   只能由迁移（V1_25）授予，不能由界面点出来 —— 否则"想删掉保护"只要重建一行
        item.setIsSystem(Boolean.FALSE);
        item.setCreatedBy(userId);
        item.setUpdatedBy(userId);
        item.setDeletedAt(0L);
        dictMapper.insert(item);
        return item;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdDict update(Long id, MdDict patch) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdDict d = requireItem(id);
        boolean sys = Boolean.TRUE.equals(d.getIsSystem());

        if (StringUtils.hasText(patch.getDictLabel())) {
            d.setDictLabel(patch.getDictLabel());
        }
        if (patch.getSortOrder() != null) {
            d.setSortOrder(patch.getSortOrder());
        }
        if (patch.getExtJson() != null
                && !patch.getExtJson().equals(d.getExtJson())) {
            requireValidExtJson(patch.getExtJson());
            d.setExtJson(patch.getExtJson());
        }
        if (patch.getEnabled() != null && !patch.getEnabled().equals(d.getEnabled())) {
            // ★ 停用一条 CHANGE_TRANSITION = 把审批链上的一节拆掉。
            //   故障现象是"这个动作不支持"，指向不到"是谁停用了字典项"
            if (sys && !patch.getEnabled()) {
                throw BizException.of(ErrorCode.DICT_SYSTEM_IMMUTABLE,
                        "系统内置字典项不能停用：" + d.getDictType() + "/" + d.getDictCode()
                                + "（它被流程直接依赖，停用等于把审批链上的一节拆掉）");
            }
            d.setEnabled(patch.getEnabled());
        }
        // ★ dictType / dictCode 刻意不接受修改：
        //   code 会被写进业务行的列值，改了 = 老数据指向一个不存在的字典项（孤儿值）。
        //   要换 code 就"删旧的 + 建新的"，语义清楚、可审计。
        d.setUpdatedBy(UserContext.get());
        dictMapper.updateById(d);
        return d;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        MdDict d = requireItem(id);
        if (Boolean.TRUE.equals(d.getIsSystem())) {
            throw BizException.of(ErrorCode.DICT_SYSTEM_IMMUTABLE,
                    "系统内置字典项不能删除：" + d.getDictType() + "/" + d.getDictCode()
                            + "（它被流程直接依赖，删掉等于把审批链上的一节拆掉。"
                            + "如果只是不想让它出现在下拉框里，请改用「停用」—— 但系统内置项连停用也不允许）");
        }
        d.setDeletedAt(System.currentTimeMillis());
        dictMapper.updateById(d);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reorder(String dictType, List<Long> idsInOrder) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        if (!StringUtils.hasText(dictType) || idsInOrder == null || idsInOrder.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "字典类型与排序清单都不能为空");
        }
        long tenantId = TenantContext.get();
        for (int i = 0; i < idsInOrder.size(); i++) {
            MdDict d = dictMapper.selectOne(Wrappers.<MdDict>lambdaQuery()
                    .eq(MdDict::getTenantId, tenantId)
                    .eq(MdDict::getId, idsInOrder.get(i))
                    .eq(MdDict::getDictType, dictType)
                    .eq(MdDict::getDeletedAt, 0L));
            if (d == null) {
                throw BizException.of(ErrorCode.DICT_NOT_FOUND,
                        "第 " + (i + 1) + " 个 id 不属于该字典类型（或不存在）：" + idsInOrder.get(i));
            }
            d.setSortOrder((i + 1) * 10);
            d.setUpdatedBy(UserContext.get());
            dictMapper.updateById(d);
        }
    }

    // ==================== 内部 ====================

    private MdDict requireItem(Long id) {
        MdDict d = dictMapper.selectOne(Wrappers.<MdDict>lambdaQuery()
                .eq(MdDict::getTenantId, TenantContext.get())
                .eq(MdDict::getId, id)
                .eq(MdDict::getDeletedAt, 0L));
        if (d == null) {
            throw BizException.of(ErrorCode.DICT_NOT_FOUND, "字典项不存在：" + id);
        }
        return d;
    }

    private int nextSortOrder(long tenantId, String dictType) {
        Integer max = dictMapper.selectList(Wrappers.<MdDict>lambdaQuery()
                        .eq(MdDict::getTenantId, tenantId)
                        .eq(MdDict::getDictType, dictType)
                        .eq(MdDict::getDeletedAt, 0L))
                .stream().map(MdDict::getSortOrder)
                .filter(java.util.Objects::nonNull)
                .max(Integer::compareTo).orElse(0);
        return max + 10;
    }

    /**
     * ★ 写的时候就校验 ext_json 合法。
     *
     * <p>审批链的 to / needComment 就在这一列里。写坏了，读的一方解析失败时
     * 最容易的写法是吞异常、当"没有这条规则"，于是某个审批动作<b>静默地不可执行</b>
     * —— 界面上那个按钮还在，点了才说"不支持"，而没人会把这跟"上周改了一次字典"联系起来。
     */
    private void requireValidExtJson(String extJson) {
        if (!StringUtils.hasText(extJson)) {
            return;
        }
        try {
            MAPPER.readTree(extJson);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "扩展属性不是合法 JSON：" + extJson + "（原因：" + e.getMessage() + "）");
        }
    }
}
