package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdAccessPolicy;
import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.PolicyVO;
import com.aiplm.plm.core.dto.SavePolicyCmd;
import com.aiplm.plm.core.mapper.MdAccessPolicyMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.service.AccessPolicyService;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Stores access policies and evaluates them: matching conditions are merged into one decision,
 * in priority order.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccessPolicyServiceImpl implements AccessPolicyService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<>() {
            };

    private final MdAccessPolicyMapper policyMapper;
    private final CapabilityService capabilityService;
    private final PluginRegistry pluginRegistry;
    private final AclService aclService;
    private final ObjectMapper json = new ObjectMapper();

    // ------------------------------------------------------------------
    // 维护
    // ------------------------------------------------------------------

    @Override
    public List<PolicyVO> list(String policyType) {
        List<MdAccessPolicy> rows = policyMapper.selectList(Wrappers.<MdAccessPolicy>lambdaQuery()
                .eq(MdAccessPolicy::getTenantId, TenantContext.get())
                .eq(MdAccessPolicy::getDeletedAt, 0L)
                .eq(StringUtils.hasText(policyType), MdAccessPolicy::getPolicyType,
                        policyType == null ? null : policyType.toUpperCase())
                .orderByAsc(MdAccessPolicy::getPolicyType)
                .orderByAsc(MdAccessPolicy::getPriority));
        return rows.stream().map(this::toVO).toList();
    }

    @Override
    public PolicyVO get(Long id) {
        return toVO(require(id));
    }

    /**
     * Policies decide document classification, watermarking and print approval, so changing one is a
     * security-administration action. Evaluation stays open because every document read needs it.
     */
    private void requireManage() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PolicyVO save(SavePolicyCmd cmd) {
        requireManage();
        long tenantId = TenantContext.get();
        assertJson(cmd.conditionJson(), ErrorCode.POLICY_CONDITION_INVALID, "condition_json");
        assertJson(cmd.actionJson(), ErrorCode.PARAM_INVALID, "action_json");

        String code = StringUtils.hasText(cmd.policyCode()) ? cmd.policyCode().trim() : null;
        if (code == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "策略编码不能为空（它是幂等键与排错锚点）");
        }
        MdAccessPolicy dup = policyMapper.selectOne(Wrappers.<MdAccessPolicy>lambdaQuery()
                .eq(MdAccessPolicy::getTenantId, tenantId)
                .eq(MdAccessPolicy::getPolicyCode, code)
                .eq(MdAccessPolicy::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (dup != null) {
            throw BizException.of(ErrorCode.CONFLICT, "策略编码已存在：" + code);
        }

        MdAccessPolicy e = new MdAccessPolicy();
        e.setTenantId(tenantId);
        e.setPolicyCode(code);
        applyFields(e, cmd);
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        policyMapper.insert(e);
        return toVO(e);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PolicyVO update(Long id, SavePolicyCmd cmd) {
        requireManage();
        MdAccessPolicy e = require(id);
        assertJson(cmd.conditionJson(), ErrorCode.POLICY_CONDITION_INVALID, "condition_json");
        applyFields(e, cmd);
        policyMapper.updateById(e);
        return toVO(e);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        requireManage();
        MdAccessPolicy e = require(id);
        policyMapper.update(null, Wrappers.<MdAccessPolicy>lambdaUpdate()
                .eq(MdAccessPolicy::getId, e.getId())
                .eq(MdAccessPolicy::getDeletedAt, 0L)
                .set(MdAccessPolicy::getDeletedAt, System.currentTimeMillis())
                .set(MdAccessPolicy::getUpdatedBy, UserContext.get()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PolicyVO setEnabled(Long id, boolean enabled) {
        requireManage();
        MdAccessPolicy e = require(id);
        e.setEnabled(enabled);
        e.setUpdatedBy(UserContext.get());
        policyMapper.updateById(e);
        return toVO(e);
    }

    // ------------------------------------------------------------------
    // 求值
    // ------------------------------------------------------------------

    @Override
    public PolicyDecisionVO evaluate(PolicyEvalCmd cmd) {
        String policyType = StringUtils.hasText(cmd.policyType())
                ? cmd.policyType().toUpperCase() : null;
        String scope = cmd.targetScope();
        Map<String, Object> context = cmd.context() == null ? Map.of() : cmd.context();

        List<MdAccessPolicy> all = policyMapper.selectList(Wrappers.<MdAccessPolicy>lambdaQuery()
                .eq(MdAccessPolicy::getTenantId, TenantContext.get())
                .eq(MdAccessPolicy::getDeletedAt, 0L)
                .eq(MdAccessPolicy::getEnabled, true)
                .eq(policyType != null, MdAccessPolicy::getPolicyType, policyType)
                .eq(StringUtils.hasText(scope), MdAccessPolicy::getTargetScope, scope)
                .orderByAsc(MdAccessPolicy::getPriority));

        List<String> notes = new ArrayList<>();
        List<PolicyDecisionVO.Hit> hits = new ArrayList<>();
        Map<String, Object> merged = new LinkedHashMap<>();
        boolean requireApproval = false;
        boolean stoppedEarly = false;

        // 环境前提：整类策略共用的能力/插件条件。
        // 这里**只记原因、不抛异常** —— 验收 2 要求"启用电子签章但没签名插件时给出提示，
        // 页面照常打开"。抛异常会让文档页面 500，用户看到"打不开"，
        // 完全想不到原因是少装了一个插件。
        Set<String> caps = new LinkedHashSet<>();
        for (MdAccessPolicy p : all) {
            if (StringUtils.hasText(p.getCapabilityCode())) {
                caps.add(p.getCapabilityCode());
            }
        }
        Set<String> blockedCaps = new LinkedHashSet<>();
        Set<String> envMissing = new LinkedHashSet<>();
        for (String cap : caps) {
            if (!capabilityService.isEffective(cap)) {
                blockedCaps.add(cap);
                String reason = capabilityService.runtimeBlockReason(cap);
                if (StringUtils.hasText(reason)) {
                    envMissing.add(reason);
                }
            }
        }
        for (String r : envMissing) {
            notes.add(r);
        }

        for (MdAccessPolicy p : all) {
            // 能力未启用 → 本条策略不生效。**注意没有删除、没有跳过统计**：
            // 它仍然计入 enabledPolicyCount，因为"配置还在"这件事对用户是重要的
            // （他要知道关掉开关只是暂停，不是清空）。
            if (StringUtils.hasText(p.getCapabilityCode())
                    && blockedCaps.contains(p.getCapabilityCode())) {
                continue;
            }
            if (!matches(p.getConditionJson(), context)) {
                continue;
            }
            Map<String, Object> action = readMap(p.getActionJson());
            hits.add(new PolicyDecisionVO.Hit(
                    p.getId(), p.getPolicyCode(), p.getName(), p.getPriority(),
                    p.getRequireApproval(), p.getStopOnHit(), action));
            merged.putAll(action);
            if (Boolean.TRUE.equals(p.getRequireApproval())) {
                requireApproval = true;
            }
            // stopOnHit 默认 1：管控策略要的是"确定的结论"。
            // 让后面的策略覆盖前面的结论在安全场景下是危险行为，
            // 需要叠加时（水印 + 密级）显式设 0。
            if (!Boolean.FALSE.equals(p.getStopOnHit())) {
                stoppedEarly = true;
                break;
            }
        }

        int enabledCount = 0;
        for (MdAccessPolicy p : all) {
            if (Boolean.TRUE.equals(p.getEnabled())) {
                enabledCount++;
            }
        }
        // "被暂停了几条"要作为**数字**回出去，不能只写进 notes 的中文串 ——
        // 调用方（前端、AI 助手）需要可编程的字段来判断"是没配还是被按住了"。
        long paused = all.stream()
                .filter(p -> StringUtils.hasText(p.getCapabilityCode())
                        && blockedCaps.contains(p.getCapabilityCode()))
                .count();
        if (!blockedCaps.isEmpty()) {
            // 把"有几条策略因为能力关闭而暂停"说清楚。
            // 只说"无水印"会让用户以为策略被删了，于是去重建策略 —— 而重开开关就会恢复。
            notes.add("能力 " + blockedCaps + " 当前未启用，相关 " + paused
                    + " 条策略已暂停（配置保留，重新启用能力后自动恢复）");
        }
        if (hits.isEmpty() && all.isEmpty()) {
            notes.add("没有匹配的已启用策略（该类型下没有配置）");
        }

        return new PolicyDecisionVO(policyType, scope, hits, merged,
                requireApproval, stoppedEarly, enabledCount, (int) paused, notes);
    }

    // ------------------------------------------------------------------

    /**
     * 条件匹配。
     *
     * <p><b>条件为空 = 无条件命中</b>，这是必须明确的语义：
     * 种子数据里 {@code DOC_WM_DEFAULT}（默认浏览水印）与 {@code DOC_SEC_DEFAULT}
     * （密级兜底）的 {@code condition_json} 都是 NULL，靠的正是"无条件命中 + 优先级排最后"。
     * 如果把空条件解释成"不命中"，兜底策略永远不会生效，
     * 而且症状是"大部分文档没有密级"，很难联想到是条件语义的问题。
     *
     * <p>匹配规则：条件里的每个键，在上下文里必须存在，且两者取值有交集
     * （字符串按等值，数组按交集）。条件里<b>没写的键不参与判断</b> ——
     * 这样"只想约束密级"的策略不必知道上下文里还有什么。
     */
    private boolean matches(String conditionJson, Map<String, Object> context) {
        Map<String, Object> cond = readMap(conditionJson);
        if (cond.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, Object> e : cond.entrySet()) {
            Object ctxVal = lookup(context, e.getKey());
            if (ctxVal == null) {
                return false;
            }
            if (!intersects(e.getValue(), ctxVal)) {
                return false;
            }
        }
        return true;
    }

    /** 上下文的键查两次：原样 + 去下划线驼峰化，容忍调用方用 docCategory / doc_category */
    private Object lookup(Map<String, Object> context, String key) {
        if (context.containsKey(key)) {
            return context.get(key);
        }
        String alt = key.indexOf('_') >= 0
                ? underlineToCamel(key) : camelToUnderline(key);
        return context.get(alt);
    }

    private String underlineToCamel(String s) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char c : s.toCharArray()) {
            if (c == '_') {
                up = true;
                continue;
            }
            sb.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return sb.toString();
    }

    private String camelToUnderline(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isUpperCase(c) && i > 0) {
                sb.append('_');
            }
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /**
     * 两侧"有交集"判断。数组与数组按集合交集，单值与单值按等值，
     * 单值与数组按"单值是否在数组里"。一律按字符串比较 ——
     * 策略条件里的值都是编码（DRAWING / SECRET / RELEASED），
     * 不做类型推断反而少一类"是数字还是字符串"的争论。
     */
    private boolean intersects(Object condVal, Object ctxVal) {
        Set<String> a = flatten(condVal);
        Set<String> b = flatten(ctxVal);
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        for (String s : a) {
            if (b.contains(s)) {
                return true;
            }
        }
        return false;
    }

    /** Normalises a condition value (scalar, collection or array) to a set of strings. */
    private Set<String> flatten(Object v) {
        Set<String> out = new LinkedHashSet<>();
        if (v == null) {
            return out;
        }
        if (v instanceof Collection<?> c) {
            for (Object o : c) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
            return out;
        }
        if (v.getClass().isArray()) {
            int n = java.lang.reflect.Array.getLength(v);
            for (int i = 0; i < n; i++) {
                Object o = java.lang.reflect.Array.get(v, i);
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
            return out;
        }
        out.add(String.valueOf(v));
        return out;
    }

    private void applyFields(MdAccessPolicy e, SavePolicyCmd cmd) {
        e.setName(cmd.name());
        e.setPolicyType(cmd.policyType().toUpperCase());
        e.setTargetScope(StringUtils.hasText(cmd.targetScope())
                ? cmd.targetScope().toUpperCase() : "DOCUMENT");
        e.setConditionJson(cmd.conditionJson());
        e.setActionJson(cmd.actionJson());
        e.setPriority(cmd.priority() == null ? 100 : cmd.priority());
        e.setRequireApproval(Boolean.TRUE.equals(cmd.requireApproval()));
        e.setStopOnHit(cmd.stopOnHit() == null || cmd.stopOnHit());
        e.setEnabled(cmd.enabled() == null || cmd.enabled());
        e.setDescription(cmd.description());
        e.setUpdatedBy(UserContext.get());
    }

    private MdAccessPolicy require(Long id) {
        MdAccessPolicy e = policyMapper.selectById(id);
        if (e == null || !Objects.equals(e.getTenantId(), TenantContext.get())
                || !Objects.equals(e.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.POLICY_NOT_FOUND, "策略不存在：" + id);
        }
        return e;
    }

    /**
     * 条件/动作 JSON 的合法性在<b>写入时</b>校验。
     * 等到求值时才发现 JSON 坏了，症状是"这条策略从来没生效过"，
     * 而没人会想到去检查一个看起来填了东西的输入框。
     */
    private void assertJson(String text, ErrorCode code, String field) {
        if (!StringUtils.hasText(text)) {
            return;
        }
        try {
            json.readTree(text);
        } catch (Exception ex) {
            throw BizException.of(code, field + " 不是合法 JSON：" + ex.getMessage());
        }
    }

    private Map<String, Object> readMap(String text) {
        if (!StringUtils.hasText(text)) {
            return Map.of();
        }
        try {
            Map<String, Object> m = json.readValue(text, MAP_TYPE);
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            log.warn("策略 JSON 解析失败，按空处理：{}", e.toString());
            return Map.of();
        }
    }

    private PolicyVO toVO(MdAccessPolicy p) {
        return new PolicyVO(
                p.getId(), p.getPolicyCode(), p.getName(), p.getPolicyType(),
                p.getTargetScope(), p.getConditionJson(), p.getActionJson(),
                p.getPriority(), p.getRequireApproval(), p.getStopOnHit(),
                p.getEnabled(), p.getDescription());
    }
}
