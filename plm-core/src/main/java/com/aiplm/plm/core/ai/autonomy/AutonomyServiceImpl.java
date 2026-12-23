package com.aiplm.plm.core.ai.autonomy;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.AiAutonomyPolicy;
import com.aiplm.plm.core.mapper.AiAutonomyPolicyMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and changes the autonomy level of each AI operation. A level can never exceed the
 * maximum registered for the operation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutonomyServiceImpl implements AutonomyService {

    private static final int SIGNOFF_CAP = L2_DRAFT_CONFIRM;
    private static final int NOT_UNDOABLE_CAP = L2_DRAFT_CONFIRM;

    private final AiAutonomyPolicyMapper policyMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Override
    public List<AutonomyVO> list() {
        return policyMapper.selectList(Wrappers.<AiAutonomyPolicy>lambdaQuery()
                        .eq(AiAutonomyPolicy::getTenantId, TenantContext.get())
                        .eq(AiAutonomyPolicy::getDeletedAt, 0L)
                        .orderByAsc(AiAutonomyPolicy::getModuleCode)
                        .orderByAsc(AiAutonomyPolicy::getOpCode))
                .stream().map(AutonomyServiceImpl::toVO).toList();
    }

    @Override
    public AutonomyVO get(String opCode) {
        return toVO(require(opCode));
    }

    @Override
    public int levelOf(String opCode) {
        return require(opCode).getCurrentLevel();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AutonomyVO setLevel(String opCode, int level, String reason) {
        // 改自治级别 = 改"AI 能不经人确认做多少事"，与改权限同一安全等级
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        AiAutonomyPolicy p = require(opCode);
        if (!StringUtils.hasText(reason)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "调整自治级别必须写原因（升级要附证据，降级要写事由）");
        }
        String violation = violation(p, level);
        if (violation != null) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, violation);
        }
        int before = p.getCurrentLevel();

        AiAutonomyPolicy patch = new AiAutonomyPolicy();
        patch.setId(p.getId());
        patch.setCurrentLevel(level);
        patch.setUpdatedBy(UserContext.get());
        policyMapper.updateById(patch);

        auditService.record(AuditEntry.human("AUTONOMY_SET", AclTargets.SYS, p.getId(), p.getOpCode(),
                json(Map.of("level", before)),
                json(Map.of("level", level, "reason", reason))));
        log.info("自治级别 {}：L{} → L{}（{}）", opCode, before, level, reason);
        return get(opCode);
    }

    @Override
    public java.math.BigDecimal sampleRateOf(String opCode) {
        java.math.BigDecimal r = require(opCode).getSampleRate();
        return r == null ? java.math.BigDecimal.ONE : r;
    }

    @Override
    public String demoteRuleOf(String opCode) {
        return require(opCode).getDemoteRuleJson();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean autoDemote(String opCode, String reason, Map<String, Object> evidence) {
        AiAutonomyPolicy p = require(opCode);
        int before = p.getCurrentLevel();
        if (before <= L2_DRAFT_CONFIRM) {
            return false;
        }
        // CAS：两次撤销同时触发降级时只降一次、只记一条审计
        int n = policyMapper.update(null, Wrappers.<AiAutonomyPolicy>lambdaUpdate()
                .set(AiAutonomyPolicy::getCurrentLevel, L2_DRAFT_CONFIRM)
                .eq(AiAutonomyPolicy::getId, p.getId())
                .eq(AiAutonomyPolicy::getCurrentLevel, before));
        if (n != 1) {
            return false;
        }
        Map<String, Object> after = new LinkedHashMap<>(evidence == null ? Map.of() : evidence);
        after.put("level", L2_DRAFT_CONFIRM);
        after.put("reason", reason);
        auditService.record(new AuditEntry(AuditService.ACTOR_SYSTEM, null, "AUTONOMY_AUTO_DEMOTE", AclTargets.SYS,
                p.getId(), p.getOpCode(), json(Map.of("level", before)), json(after),
                true, null, null, null, null, null, null, L2_DRAFT_CONFIRM, null));
        log.warn("自治级别自动降级 {}：L{} → L2（{}）", opCode, before, reason);
        return true;
    }

    /**
     * 硬规则判定。返回 null = 合法；否则返回给人看的拒绝原因。
     *
     * <p>每条原因都写清"为什么不行"，而不是只报"非法"：看到它的是管理员，
     * 他需要知道这是产品规则（不该绕），不是配置写错（可以改）。
     */
    static String violation(AiAutonomyPolicy p, int level) {
        if (level < 0 || level > 4) {
            return "自治级别只能是 0~4，收到 " + level;
        }
        if ("READ".equalsIgnoreCase(p.getOpKind()) && level != L0_READ) {
            return p.getOpCode() + " 是只读操作，级别恒为 L0（只读谈不上「建议 / 确认 / 执行」）";
        }
        if (Boolean.TRUE.equals(p.getSignoff()) && level > SIGNOFF_CAP) {
            return p.getOpCode() + "（" + p.getName() + "）是签字位，最高 L2：落库那一下必须由具名的人确认。"
                    + "放开签字位上限需要产品负责人与客户共同签字（docs/21 AI-D3），不由技术决定";
        }
        if (!Boolean.TRUE.equals(p.getUndoable()) && level > NOT_UNDOABLE_CAP) {
            return p.getOpCode() + "（" + p.getName() + "）不能一键撤销，最高 L2："
                    + "免确认执行只开放给出错能回到执行前状态的操作（docs/21 §3.6 规则 4）";
        }
        if (p.getMaxLevel() != null && level > p.getMaxLevel()) {
            return p.getOpCode() + " 的上限是 L" + p.getMaxLevel() + "，不能设为 L" + level
                    + "（上限是产品决策，只能随迁移调整）";
        }
        return null;
    }

    private AiAutonomyPolicy require(String opCode) {
        AiAutonomyPolicy p = policyMapper.selectOne(Wrappers.<AiAutonomyPolicy>lambdaQuery()
                .eq(AiAutonomyPolicy::getTenantId, TenantContext.get())
                .eq(AiAutonomyPolicy::getOpCode, opCode)
                .eq(AiAutonomyPolicy::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (p == null) {
            // 未登记 ≠ 默认放行：一个没登记级别的 AI 操作，没人决定过它能做到哪一步
            throw BizException.of(ErrorCode.AI_AUTONOMY_NOT_FOUND, "未登记自治级别的 AI 操作：" + opCode);
        }
        return p;
    }

    private static AutonomyVO toVO(AiAutonomyPolicy p) {
        return new AutonomyVO(p.getOpCode(), p.getName(), p.getModuleCode(), p.getOpKind(),
                p.getCurrentLevel(), p.getMaxLevel(), p.getSignoff(), p.getUndoable(), p.getSampleRate(),
                StringUtils.hasText(p.getPromoteRuleJson()), p.getDescription());
    }

    private String json(Map<String, Object> m) {
        try {
            return objectMapper.writeValueAsString(new LinkedHashMap<>(m));
        } catch (Exception e) {
            return null;
        }
    }
}
