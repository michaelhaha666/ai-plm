package com.aiplm.plm.core.ai.suggest;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.domain.AiSuggestion;
import com.aiplm.plm.core.mapper.AiSuggestionMapper;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * L1「建议」的统一框架（docs/21 §3.6：AI 给出候选、人选择采纳）。
 *
 * <p>与 L2 的 {@code DraftService} 分工相同的道理 —— 每类建议只写"候选怎么算"和"采纳做什么"
 * （{@link SuggestionHandler}），其余统一在这里：
 * <ul>
 *   <li><b>级别闸门</b>：操作当前级别 &lt; L1 → 不出建议（管理员把它降到 L0 就是"别给我建议了"）；</li>
 *   <li><b>留痕</b>：每次给出的候选整份存下（{@code ai_suggestion}），人选了第几个、还是一个都没选；</li>
 *   <li><b>采纳 = 人的写操作</b>：采纳者自己要有权限，写入走领域服务、审计记 HUMAN；一份建议只能决定一次。</li>
 * </ul>
 * 采纳率（§3.6 升级证据）只能从这里来：L1 没有草稿，不留痕就永远量不出来。
 */
@Service
public class SuggestionService {

    public static final String ST_PENDING = "PENDING";
    public static final String ST_ADOPTED = "ADOPTED";
    public static final String ST_DISMISSED = "DISMISSED";

    private final AiSuggestionMapper mapper;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Map<String, SuggestionHandler> handlers;

    public SuggestionService(AiSuggestionMapper mapper, AutonomyService autonomyService, AclService aclService,
                             AuditService auditService, ObjectMapper objectMapper, List<SuggestionHandler> handlers) {
        this.mapper = mapper;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.handlers = handlers.stream().collect(Collectors.toMap(SuggestionHandler::opCode, Function.identity()));
    }

    public record SuggestionVO(String id, String opCode, String targetType, String targetId, String targetName,
                               JsonNode candidates, String status, Integer chosenIndex, String modelRef,
                               String promptVersion) {
    }

    /** 出建议前调用：级别 &lt; L1 直接拒绝（不白花模型额度） */
    public void requireSuggestLevel(String opCode) {
        int level = autonomyService.levelOf(opCode);
        if (level < AutonomyService.L1_SUGGEST) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, opCode + " 当前为 L" + level + "，AI 不出建议");
        }
    }

    /** 记一份建议。候选为空也记（"AI 给不出建议"同样是要统计的事实） */
    public SuggestionVO record(String opCode, String targetType, Long targetId, String targetName,
                               List<Map<String, Object>> candidates, String modelRef, String promptVersion,
                               String sessionId) {
        AiSuggestion s = new AiSuggestion();
        s.setTenantId(TenantContext.get());
        s.setOpCode(opCode);
        s.setTargetType(targetType);
        s.setTargetId(targetId);
        s.setTargetName(targetName == null ? null : targetName.length() > 250 ? targetName.substring(0, 250) : targetName);
        s.setCandidatesJson(json(candidates));
        s.setStatus(ST_PENDING);
        s.setModelRef(modelRef);
        s.setPromptVersion(promptVersion);
        s.setAiSessionId(sessionId);
        s.setCreatedBy(UserContext.get());
        mapper.insert(s);
        return toVO(mapper.selectById(s.getId()));
    }

    /** 采纳第 {@code index} 个候选（单选） */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> adopt(Long id, int index) {
        return adopt(id, List.of(index)).get(0);
    }

    /**
     * 采纳一个或多个候选（如发放对象可多选）：采纳者权限 → 逐个走领域服务（审计记人）→ 标 ADOPTED。
     * {@code chosen_index} 记第一个（"有没有选 AI 排第一的那个"的统计口径），{@code chosen_json} 记全部。
     */
    @Transactional(rollbackFor = Exception.class)
    public List<Map<String, Object>> adopt(Long id, List<Integer> indices) {
        AiSuggestion s = requirePending(id);
        SuggestionHandler h = handlers.get(s.getOpCode());
        if (h == null) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "建议类型 " + s.getOpCode() + " 没有对应的采纳处理");
        }
        if (indices == null || indices.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "至少选一个候选");
        }
        long userId = UserContext.get();
        aclService.require(userId, h.aclTarget(), s.getTargetId() == null ? 0L : s.getTargetId(), h.requiredPerm());
        JsonNode cands = readTree(s.getCandidatesJson());
        List<Integer> uniq = indices.stream().distinct().toList();
        java.util.List<Map<String, Object>> receipts = new java.util.ArrayList<>();
        for (int index : uniq) {
            if (index < 0 || index >= cands.size()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "候选序号越界：共 " + cands.size() + " 个，选了第 " + (index + 1) + " 个");
            }
            Map<String, Object> r = h.adopt(s.getTargetId(), cands.get(index));
            receipts.add(r == null ? Map.of() : r);
        }
        decide(s, ST_ADOPTED, uniq.get(0), json(uniq));
        auditService.record(AuditService.AuditEntry.human("AI_SUGGESTION_ADOPT", s.getTargetType(), s.getTargetId(),
                s.getTargetName(), null, "{\"op\":\"" + s.getOpCode() + "\",\"suggestionId\":\"" + s.getId()
                        + "\",\"indices\":" + json(uniq) + "}"));
        return receipts;
    }

    /** 一个都不采纳。理由可空（L1 不强求写理由：不选本身就是信号） */
    @Transactional(rollbackFor = Exception.class)
    public SuggestionVO dismiss(Long id, String reason) {
        AiSuggestion s = requirePending(id);
        SuggestionHandler h = handlers.get(s.getOpCode());
        if (h != null) {
            aclService.require(UserContext.get(), h.aclTarget(), s.getTargetId() == null ? 0L : s.getTargetId(),
                    h.requiredPerm());
        }
        decide(s, ST_DISMISSED, null, null);
        auditService.record(AuditService.AuditEntry.human("AI_SUGGESTION_DISMISS", s.getTargetType(), s.getTargetId(),
                s.getTargetName(), null, "{\"op\":\"" + s.getOpCode() + "\",\"reason\":"
                        + json(StringUtils.hasText(reason) ? reason.trim() : null) + "}"));
        return toVO(mapper.selectById(id));
    }

    public SuggestionVO get(Long id) {
        AiSuggestion s = mapper.selectById(id);
        if (s == null || !s.getTenantId().equals(TenantContext.get())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "建议 " + id + " 不存在");
        }
        return toVO(s);
    }

    // ------------------------------------------------------------------

    private AiSuggestion requirePending(Long id) {
        AiSuggestion s = mapper.selectById(id);
        if (s == null || !s.getTenantId().equals(TenantContext.get())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "建议 " + id + " 不存在");
        }
        if (!ST_PENDING.equals(s.getStatus())) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "这份建议已处理过（" + s.getStatus() + "），不能重复决定");
        }
        return s;
    }

    private void decide(AiSuggestion s, String status, Integer index, String chosenJson) {
        // CAS：两个人同时点，只有一个成功
        int n = mapper.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers.<AiSuggestion>lambdaUpdate()
                .eq(AiSuggestion::getId, s.getId())
                .eq(AiSuggestion::getStatus, ST_PENDING)
                .set(AiSuggestion::getStatus, status)
                .set(AiSuggestion::getChosenIndex, index)
                .set(AiSuggestion::getChosenJson, chosenJson)
                .set(AiSuggestion::getDecidedBy, UserContext.get())
                .set(AiSuggestion::getDecidedAt, LocalDateTime.now()));
        if (n != 1) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "这份建议刚被别人处理了");
        }
    }

    private SuggestionVO toVO(AiSuggestion s) {
        return new SuggestionVO(String.valueOf(s.getId()), s.getOpCode(), s.getTargetType(),
                s.getTargetId() == null ? null : String.valueOf(s.getTargetId()), s.getTargetName(),
                readTree(s.getCandidatesJson()), s.getStatus(), s.getChosenIndex(), s.getModelRef(), s.getPromptVersion());
    }

    private JsonNode readTree(String s) {
        try {
            return objectMapper.readTree(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
