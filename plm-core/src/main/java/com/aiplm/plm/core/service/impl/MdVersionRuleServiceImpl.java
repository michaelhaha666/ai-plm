package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.domain.MdVersionRule;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.mapper.MdVersionRuleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.MdVersionRuleService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 版本规则配置（P1）。
 *
 * <p>两个"必须挡住"的点：
 *
 * <p><b>① sequenceJson 必须是合法 JSON。</b>
 * 这一列是规则的<em>全部内容</em>，写坏了等于这条规则不存在。
 * 而读的一方（取下一个版本号）解析失败时最容易的写法就是吞异常、返回"无序列"，
 * 于是升版静默失败：用户点了升版、界面也没报错，但版本号纹丝不动。
 * 这种故障要几周后才被发现（有人注意到"怎么全是 A 版"），
 * 而那时已经攒了一堆本该升版却没升的数据。所以写的时候就拦。
 *
 * <p><b>② 被类型策略引用则不许删。</b>
 * {@code md_type_policy.version_rule_id} 指向它；删掉之后，
 * 该类型下新建物料时取版本规则会取到空 —— 于是"建不出物料"，
 * 而报错信息只会说"版本规则不存在"，完全指向不了"是谁把它删了"。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MdVersionRuleServiceImpl implements MdVersionRuleService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final MdVersionRuleMapper ruleMapper;
    private final MdTypePolicyMapper typePolicyMapper;
    private final AclService aclService;

    @Override
    public List<MdVersionRule> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return ruleMapper.selectList(Wrappers.<MdVersionRule>lambdaQuery()
                .eq(MdVersionRule::getTenantId, TenantContext.get())
                .eq(MdVersionRule::getDeletedAt, 0L)
                .orderByAsc(MdVersionRule::getId));
    }

    @Override
    public MdVersionRule detail(Long ruleId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return requireRule(ruleId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdVersionRule create(MdVersionRule rule) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        if (rule == null || !StringUtils.hasText(rule.getRuleCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "规则编码不能为空");
        }
        Long dup = ruleMapper.selectCount(Wrappers.<MdVersionRule>lambdaQuery()
                .eq(MdVersionRule::getTenantId, tenantId)
                .eq(MdVersionRule::getRuleCode, rule.getRuleCode())
                .eq(MdVersionRule::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.VERSION_RULE_DUPLICATED, "版本规则编码已存在：" + rule.getRuleCode());
        }
        requireValidSequence(rule.getSequenceJson());

        rule.setId(null);
        rule.setTenantId(tenantId);
        if (rule.getEnabled() == null) {
            rule.setEnabled(Boolean.TRUE);
        }
        rule.setCreatedBy(userId);
        rule.setUpdatedBy(userId);
        rule.setDeletedAt(0L);
        ruleMapper.insert(rule);
        return rule;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MdVersionRule update(Long ruleId, MdVersionRule patch) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        MdVersionRule r = requireRule(ruleId);

        if (StringUtils.hasText(patch.getName())) {
            r.setName(patch.getName());
        }
        if (StringUtils.hasText(patch.getApplicableType())) {
            r.setApplicableType(patch.getApplicableType());
        }
        if (patch.getEnabled() != null) {
            r.setEnabled(patch.getEnabled());
        }
        // ★ 改序列等于改"下一个版本是什么"，必须重新校验合法性
        if (StringUtils.hasText(patch.getSequenceJson())
                && !patch.getSequenceJson().equals(r.getSequenceJson())) {
            requireValidSequence(patch.getSequenceJson());
            r.setSequenceJson(patch.getSequenceJson());
        }
        r.setUpdatedBy(UserContext.get());
        ruleMapper.updateById(r);
        return r;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long ruleId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        requireRule(ruleId);

        Long used = typePolicyMapper.selectCount(Wrappers.<MdTypePolicy>lambdaQuery()
                .eq(MdTypePolicy::getTenantId, TenantContext.get())
                .eq(MdTypePolicy::getVersionRuleId, ruleId));
        if (used != null && used > 0) {
            throw BizException.of(ErrorCode.CONFLICT,
                    "有 " + used + " 个软类型正在使用该版本规则，不能删除。"
                            + "请先在这些类型上改用其他规则，再删除本规则");
        }
        MdVersionRule r = requireRule(ruleId);
        r.setDeletedAt(System.currentTimeMillis());
        ruleMapper.updateById(r);
    }

    // ---------------- 内部 ----------------

    private MdVersionRule requireRule(Long ruleId) {
        MdVersionRule r = ruleMapper.selectOne(Wrappers.<MdVersionRule>lambdaQuery()
                .eq(MdVersionRule::getTenantId, TenantContext.get())
                .eq(MdVersionRule::getId, ruleId)
                .eq(MdVersionRule::getDeletedAt, 0L));
        if (r == null) {
            throw BizException.of(ErrorCode.VERSION_RULE_NOT_FOUND, "版本规则不存在：" + ruleId);
        }
        return r;
    }

    /**
     * ★ 写的时候就校验序列 JSON 合法。
     *
     * <p>这里只校验"是合法 JSON"，不校验"是不是我们认识的形态" ——
     * 后者由读取方（取版本号）负责，且它遇到不认识的形态必须报错而不是沉默。
     * 分层的原因：写侧拦不住所有语义问题（比如 ["A","A"] 重复），
     * 但"连 JSON 都不是"这种必须在入库前挡掉，否则整条规则就是一串不可解析的字符。
     */
    private void requireValidSequence(String sequenceJson) {
        if (!StringUtils.hasText(sequenceJson)) {
            throw BizException.of(ErrorCode.VERSION_RULE_SEQUENCE_INVALID,
                    "版本序列不能为空：空序列等于这条规则不存在，会导致升版静默失败");
        }
        try {
            MAPPER.readTree(sequenceJson);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.VERSION_RULE_SEQUENCE_INVALID,
                    "版本序列不是合法 JSON：" + sequenceJson + "（原因：" + e.getMessage() + "）");
        }
    }
}
