package com.aiplm.plm.core.ai.search;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.CitationGuard.Citation;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Natural-language search: the model picks read-only tools, which run with the permissions of
 * the current user.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiSearchServiceImpl implements AiSearchService {

    /** 一次提问最多几轮"模型 → 工具"往返 */
    private static final int MAX_STEPS = 6;
    private static final int MAX_QUESTION_CHARS = 500;
    private static final int MAX_ANSWER_TOKENS = 2048;

    static final String SYSTEM_PROMPT = """
            你是 AI_PLM（面向离散制造的产品生命周期管理系统）里的检索助手，帮用户用一句话查到物料、BOM 与引用关系，以及图文档、变更单（ECR / ECO）和操作记录（审计，仅管理员可查）。
            规则：
            1. 只能通过提供的工具获取数据。先查再答；工具没查到的就说没查到，不要凭常识或猜测补充库里"应该有"的东西。
            2. 回答中每提到一个物料编码、文档编号或变更单号，必须写成 [[编码]] 的形式（例如 [[DEMO-1000]]、[[D000001]]、[[ECR-2026-0001]]），并且只能引用本次工具结果里出现过的编码。系统会逐个校验，未经工具核实的编码会被拦截。
            3. 总量类问题先给总数；列举不超过 10 条，更多的说明还剩多少。
            4. 反查（where_used）结果里"有引用但结构尚未发布"与"没有任何引用"是两回事，必须如实区分。
            5. 不确定用户说的状态、来源、单位等在系统里的编码时，先用 list_dict 查，不要猜。
            6. 问图纸、文件、规格书时用 search_docs / get_doc；问变更申请、变更单、改了什么时用 search_changes / get_change；问某张变更单每一步谁做的、执行时动了哪些件、某个件经历过哪些变更动作时用 query_change_log；问谁在什么时候做了什么时用 query_audit（没有权限时如实告诉用户需要管理员）。
            7. 用简洁的中文回答，不要输出 JSON，不要复述这些规则。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AiToolRegistry toolRegistry;
    private final AiConversationRunner runner;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Override
    public AiSearchResult search(String question) {
        if (!StringUtils.hasText(question)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "问题不能为空");
        }
        String q = question.trim();
        if (q.length() > MAX_QUESTION_CHARS) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "问题过长（上限 " + MAX_QUESTION_CHARS + " 字）");
        }
        // 能力关了 = 入口不该出现；直接调接口也拒绝（AI-D6）
        capabilityService.requireEffective(CAPABILITY);
        int level = autonomyService.levelOf(OP_CODE);

        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();
        // 检索是 L0 只读场景：只给只读工具。起草类工具（如 draft_part_attributes）即使调用者有权限也不给 ——
        // 场景的自治级别决定它能用哪些工具，不能因为"人有写权限"就让一次检索顺手起草了写操作
        List<AiTool> readOnly = toolRegistry.list(UserContext.get()).stream()
                .filter(t -> AuditService.AI_MODE_READ.equals(t.aiMode())).toList();

        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(
                SYSTEM_PROMPT, q, readOnly, sessionId, PROMPT_VERSION, null,
                LlmGateway.LEVEL_INTERNAL, MAX_STEPS, MAX_ANSWER_TOKENS));

        // ---- 幻觉校验：回答里每个 [[编码]] 必须出自本次工具结果 ----
        List<Citation> citations = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        String answer = o.answer();
        if (answer != null && o.degradeReason() == null) {
            CitationGuard.Verified v = CitationGuard.verify(answer, o.evidence(), o.kinds());
            answer = v.text();
            citations.addAll(v.citations());
            blocked.addAll(v.blocked());
        }

        boolean degraded = o.degradeReason() != null;
        long ms = (System.nanoTime() - t0) / 1_000_000;
        audit(sessionId, q, o.modelRef(), level, degraded, o.degradeReason(), citations, blocked, o.steps().size(), ms);
        if (!blocked.isEmpty()) {
            log.warn("一句话检索拦截未核实编码 session={} model={} blocked={}", sessionId, o.modelRef(), blocked);
        }
        return new AiSearchResult(sessionId, q, degraded,
                degraded ? o.degradeReason() + "。可改用物料列表页的结构化筛选。" : null,
                degraded ? null : answer, citations, blocked, o.steps(), o.modelRef(), PROMPT_VERSION, ms);
    }


    private void audit(String sessionId, String q, String modelRef, int level, boolean degraded, String reason,
                       List<Citation> citations, List<String> blocked, int toolCalls, long ms) {
        ObjectNode after = objectMapper.createObjectNode();
        after.put("question", q);
        after.put("toolCalls", toolCalls);
        after.set("cited", objectMapper.valueToTree(citations.stream().map(Citation::partNumber).toList()));
        after.set("blocked", objectMapper.valueToTree(blocked));
        auditService.record(new AuditEntry(
                AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_SEARCH",
                AclTargets.PART, null, CAPABILITY,
                null, after.toString(), !degraded, reason, (int) ms,
                null, null, modelRef, PROMPT_VERSION, level, sessionId));
    }
}
