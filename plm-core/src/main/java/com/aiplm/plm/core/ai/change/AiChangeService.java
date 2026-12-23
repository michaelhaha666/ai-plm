package com.aiplm.plm.core.ai.change;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.draft.DraftService.DraftVO;
import com.aiplm.plm.core.ai.draft.EcrDraftAction;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.ai.AiConversationRunner.ToolStep;
import com.aiplm.plm.core.dto.AffectedItemVO;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.dto.ChangeIssueVO;
import com.aiplm.plm.core.dto.ChangeNoticeVO;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ChangeNoticeService;
import com.aiplm.plm.core.service.ChangeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 变更域 AI（docs/21 §3.4「变更」三行，P3 AI 验收 ①~④）。
 *
 * <ol>
 *   <li><b>起草 ECR</b>（L2）：自然语言 + 问题单 → {@code draft_ecr} 草稿，人确认后才建单；</li>
 *   <li><b>审批摘要</b>（L0）：代码算出审批要看的事实（影响项、未发布对象、锁、紧急、通知单），
 *       AI 只写摘要；引用的编码必须出自这份事实（{@link CitationGuard}）；</li>
 *   <li><b>通知单正文</b>（L0）：AI 起草正文，<b>只填进表单不落库</b>，人改完自己点发布；
 *       模型不可用时给代码拼的模板正文 —— 人工路径不受影响。</li>
 * </ol>
 * 三者都是"代码算、AI 讲"或"AI 起草、人确认"，没有一处是 AI 直接改变更数据。
 */
@Service
public class AiChangeService {

    public static final String CAP_ECR = "AI_ECR_DRAFT";
    public static final String CAP_SUMMARY = "AI_CHANGE_SUMMARY";
    public static final String CAP_NOTICE = "AI_NOTICE_COMPOSE";
    public static final String OP_SUMMARY = "ECO_REVIEW_SUMMARY";
    public static final String OP_NOTICE = "NOTICE_COMPOSE";
    public static final String PV_ECR = "ai-ecr-draft@1";
    public static final String PV_SUMMARY = "ai-change-summary@1";
    public static final String PV_NOTICE = "ai-notice-compose@1";

    private static final Set<String> ECR_TOOLS = Set.of("search_parts", "get_part", "list_dict", "draft_ecr");
    private static final int MAX_TEXT_CHARS = 4000;
    private static final int MAX_TOKENS = 1800;

    static final String PROMPT_ECR = """
            你是 AI_PLM 里的变更申请起草助手。用户会用自然语言描述一个问题（可能附问题单编号），
            你的任务是调用 draft_ecr 起草一份待用户确认的变更申请（ECR）。规则：
            1. name 一句话说清"要改什么"；description 概括问题现象、原因和建议改法，只用原文里有的信息。
            2. category 与 priority 只能取工具说明里列出的值；原文看不出来就不填，不要猜。
            3. 原文提到物料时，先用 search_parts / get_part 查到真实编码再放进 affected；查不到的不要编。
            4. 只起草一份；起草后用一两句话告诉用户草稿内容，并明确说"已起草，等待你确认"——不能说已经建单。
            5. 提到物料编码时写成 [[编码]]。
            """;

    static final String PROMPT_SUMMARY = """
            你是 PLM 系统里的变更审批助手。用户消息里是系统**计算出的**一张变更单的审批事实（JSON）。
            请写一段 4~8 句的中文审批摘要，给要批准它的 CCB 看：
            1. 先说这张单要改什么、影响项总数，按处置策略分别是几个（升版 / 失效 / 变号 / 不影响）。
            2. 必须点出风险：unreleased 非空时说明"改了未发布对象"；locked 不完整时说明；
               emergency 非空时说明"走了紧急快车道"及补签状态；warnings 里的每一条都要覆盖到。
            3. 只能依据给出的 JSON，不得推测成本、工期、是否已下发 ERP（JSON 里没有这些）。
            4. 提到物料编码一律写成 [[编码]]，且只能用 JSON 里出现过的编码；多出来的会被系统拦截。
            5. 不要给批准或驳回的建议 —— 决定是人的。不要输出 JSON，不要复述这些规则。
            """;

    static final String PROMPT_NOTICE = """
            你是 PLM 系统里的变更通知单撰写助手。用户消息里是系统**计算出的**一张已执行变更单的事实（JSON）。
            请写变更通知单的正文（不含标题），给车间、采购、质量看，要求：
            1. 第一段说明变更内容：哪些物料从哪个版本变成哪个版本（照抄 JSON 里的 oldLabel → newLabel）、哪些失效、哪些变号。
            2. 第二段写"请各单位自生效日起按新版本执行"，生效日期与批次留成【生效日期】【起始批次】占位，由发通知的人填写 —— 不要编日期。
            3. 只能依据给出的 JSON；不得补充 JSON 里没有的零件、数量或原因。
            4. 提到物料编码一律写成 [[编码]]，且只能用 JSON 里出现过的编码。
            5. 只输出正文，不要输出 JSON，不要复述这些规则。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AiToolRegistry toolRegistry;
    private final AiConversationRunner runner;
    private final DraftService draftService;
    private final ChangeService changeService;
    private final ChangeNoticeService noticeService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiChangeService(CapabilityService capabilityService, AutonomyService autonomyService,
                           AclService aclService, AiToolRegistry toolRegistry, AiConversationRunner runner,
                           DraftService draftService, ChangeService changeService,
                           ChangeNoticeService noticeService, AuditService auditService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.toolRegistry = toolRegistry;
        this.runner = runner;
        this.draftService = draftService;
        this.changeService = changeService;
        this.noticeService = noticeService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public record EcrDraftResult(String sessionId, boolean degraded, String degradeReason, String answer,
                                 List<DraftVO> drafts, List<ToolStep> steps, String modelRef, String promptVersion,
                                 long durationMs) {
    }

    /**
     * @param text      代码算出的权威事实（{@code computed}）+ AI 文字；降级时文字为 null（摘要）或模板（通知单）
     * @param source    AI = 模型写的 / TEMPLATE = 模型不可用时代码拼的（只有通知单有）
     */
    public record TextResult(String sessionId, boolean degraded, String degradeReason, String title, String text,
                             String source, List<CitationGuard.Citation> citations, List<String> blockedCodes,
                             Object computed, String modelRef, String promptVersion, long durationMs) {
    }

    // ==================================================================
    // 1. 起草 ECR（L2）
    // ==================================================================

    /**
     * Turns a free-text problem description into an ECR draft. Permission and autonomy level are
     * checked before the model is called, and nothing is created until a person confirms the draft.
     */
    public EcrDraftResult draftEcr(String text, List<String> issueIds) {
        if (!StringUtils.hasText(text)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "请用一两句话描述问题");
        }
        if (text.length() > MAX_TEXT_CHARS) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "描述过长（上限 " + MAX_TEXT_CHARS + " 字）");
        }
        capabilityService.requireEffective(CAP_ECR);
        // 起草写操作：发起人自己要有建变更的权限（AI 不拥有人没有的权限）。调模型之前就拦，免得白花额度
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.CREATE);
        int level = autonomyService.levelOf(EcrDraftAction.OP_CODE);
        if (level < AutonomyService.L2_DRAFT_CONFIRM) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, EcrDraftAction.OP_CODE + " 当前为 L" + level + "，AI 不得起草");
        }
        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();
        List<AiTool> tools = toolRegistry.list(UserContext.get()).stream()
                .filter(t -> ECR_TOOLS.contains(t.name())).toList();
        StringBuilder user = new StringBuilder("问题描述：\n<<<\n").append(text.trim()).append("\n>>>");
        if (issueIds != null && !issueIds.isEmpty()) {
            user.append("\n关联的问题单 id：").append(String.join(",", issueIds)).append("（起草时放进 issueIds）");
        }
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(PROMPT_ECR, user.toString(), tools,
                sessionId, PV_ECR, text, LlmGateway.LEVEL_INTERNAL, 6, 2048));
        // 草稿以服务端记录为准：模型说"已起草"但没真调工具，这里就是空列表
        List<DraftVO> drafts = new ArrayList<>();
        for (AiToolRegistry.CallOutcome c : o.outcomes()) {
            if ("draft_ecr".equals(c.tool()) && !c.result().isError()
                    && c.result().structured() instanceof Map<?, ?> m && m.get("draftId") != null) {
                drafts.add(draftService.get(Long.valueOf(String.valueOf(m.get("draftId")))));
            }
        }
        boolean degraded = o.degradeReason() != null;
        long ms = (System.nanoTime() - t0) / 1_000_000;
        ObjectNode after = objectMapper.createObjectNode();
        after.put("textChars", text.length());
        after.set("draftIds", objectMapper.valueToTree(drafts.stream().map(d -> String.valueOf(d.id())).toList()));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_DRAFT, "AI_DRAFT_ECR",
                AclTargets.CHANGE, null, null, null, after.toString(), !degraded, o.degradeReason(), (int) ms,
                null, null, o.modelRef(), PV_ECR, level, sessionId));
        return new EcrDraftResult(sessionId, degraded,
                degraded ? o.degradeReason() + "。可在变更单页手工新建变更申请。" : null,
                degraded ? null : o.answer(), drafts, o.steps(), o.modelRef(), PV_ECR, ms);
    }

    // ==================================================================
    // 2. 审批摘要（L0）
    // ==================================================================

    public TextResult reviewSummary(Long changeId) {
        capabilityService.requireEffective(CAP_SUMMARY);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        ChangeDetailVO d = changeService.detail(changeId);
        Map<String, Object> facts = facts(d, false);
        Map<String, String> evidence = evidence(d);
        String user = "变更单 " + d.header().changeNo() + " 的审批事实：\n" + json(facts);
        return explain(OP_SUMMARY, PV_SUMMARY, PROMPT_SUMMARY, user, d, facts, evidence, null, null);
    }

    // ==================================================================
    // 3. 通知单正文（L0：只填表单，不落库）
    // ==================================================================

    public TextResult composeNotice(Long changeId) {
        capabilityService.requireEffective(CAP_NOTICE);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        ChangeDetailVO d = changeService.detail(changeId);
        if (!"ECO".equalsIgnoreCase(d.header().changeType())) {
            throw BizException.of(ErrorCode.CHANGE_TRANSITION_DENIED,
                    "通知单只能挂在 ECO 上（当前是 " + d.header().changeType() + "）");
        }
        Map<String, Object> facts = facts(d, true);
        String title = d.header().changeNo() + " 变更通知：" + d.header().name();
        String user = "变更单 " + d.header().changeNo() + " 的执行事实：\n" + json(facts);
        return explain(OP_NOTICE, PV_NOTICE, PROMPT_NOTICE, user, d, facts, evidence(d), title, template(d));
    }

    // ==================================================================
    // 内部
    // ==================================================================

    /**
     * Shared path for change explanations: the model sees only the given facts and has no tools; if
     * it fails or cites something outside the evidence, the caller's {@code fallback} text is used.
     */
    private TextResult explain(String opCode, String promptVersion, String systemPrompt, String user,
                               ChangeDetailVO d, Map<String, Object> facts, Map<String, String> evidence,
                               String title, String fallback) {
        int level = autonomyService.levelOf(opCode);
        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();
        // 不给任何工具：模型只能读这一份计算结果
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(systemPrompt, user, List.of(),
                sessionId, promptVersion, null, LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
        boolean degraded = o.degradeReason() != null;
        CitationGuard.Verified v = CitationGuard.verify(degraded ? null : o.answer(), evidence);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        String text = v.text();
        String source = "AI";
        if (degraded || !StringUtils.hasText(text)) {
            text = fallback;
            source = fallback == null ? null : "TEMPLATE";
        }
        ObjectNode after = objectMapper.createObjectNode();
        after.put("changeNo", d.header().changeNo());
        after.put("source", source);
        after.set("cited", objectMapper.valueToTree(v.citations().stream().map(CitationGuard.Citation::partNumber).toList()));
        after.set("blocked", objectMapper.valueToTree(v.blocked()));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_" + opCode,
                AclTargets.CHANGE, d.header().id(), d.header().changeNo(), null, after.toString(), !degraded,
                o.degradeReason(), (int) ms, null, null, o.modelRef(), promptVersion, level, sessionId));
        return new TextResult(sessionId, degraded,
                degraded ? o.degradeReason() + (fallback != null ? "。已改用模板正文，请人工核对后再发布" : "。审批事实不受影响，可直接查看") : null,
                title, text, source, v.citations(), v.blocked(), facts, o.modelRef(), promptVersion, ms);
    }

    /** 审批 / 通知需要的事实。全部来自 ChangeService 的计算结果，AI 不另查 */
    private Map<String, Object> facts(ChangeDetailVO d, boolean forNotice) {
        ChangeVO h = d.header();
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("changeNo", h.changeNo());
        f.put("changeType", h.changeType());
        f.put("name", h.name());
        f.put("description", h.description());
        f.put("category", h.category());
        f.put("priority", h.priority());
        f.put("state", h.stateCode());
        Map<String, Integer> byStrategy = new TreeMap<>();
        List<Map<String, Object>> items = new ArrayList<>();
        List<String> unreleased = new ArrayList<>();
        int locked = 0;
        for (AffectedItemVO a : d.affected()) {
            byStrategy.merge(a.impactType(), 1, Integer::sum);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("partNumber", a.targetCode());
            m.put("name", a.targetName());
            m.put("revision", a.targetRevision());
            m.put("impactType", a.impactType());
            m.put("execState", a.execState());
            if (forNotice) {
                m.put("oldLabel", a.oldLabel());
                m.put("newLabel", a.newLabel());
                m.put("newNumber", a.newNumber());
            } else {
                m.put("released", a.released());
                m.put("locked", a.locked());
                m.put("reason", a.impactReason());
            }
            items.add(m);
            if (Boolean.FALSE.equals(a.released())) {
                unreleased.add(a.targetCode());
            }
            if (Boolean.TRUE.equals(a.locked())) {
                locked++;
            }
        }
        f.put("affectedCount", d.affected().size());
        f.put("byStrategy", byStrategy);
        f.put("affected", items);
        if (!forNotice) {
            f.put("unreleased", unreleased);
            f.put("lockedCount", locked);
            List<String> issues = new ArrayList<>();
            for (ChangeIssueVO i : d.issues()) {
                issues.add(i.issueNo() + " " + i.title());
            }
            f.put("issues", issues);
            f.put("warnings", d.warnings());
            if (d.emergency() != null) {
                f.put("emergency", Map.of("reason", String.valueOf(d.emergency().reason()),
                        "countersignState", String.valueOf(d.emergency().countersignState()),
                        "executedBeforeSign", d.emergency().executedBeforeSign()));
            }
            if ("ECO".equalsIgnoreCase(h.changeType())) {
                try {
                    List<ChangeNoticeVO> ns = noticeService.ofChange(h.id());
                    f.put("noticeCount", ns.size());
                } catch (BizException e) {
                    // 通知单能力关闭 —— 不影响摘要，只是少一项事实
                    f.put("noticeCount", null);
                }
            }
        }
        return f;
    }

    private static Map<String, String> evidence(ChangeDetailVO d) {
        Map<String, String> ev = new LinkedHashMap<>();
        for (AffectedItemVO a : d.affected()) {
            if (a.targetCode() != null) {
                ev.put(a.targetCode(), a.targetName());
            }
            if (a.newNumber() != null) {
                ev.put(a.newNumber(), a.targetName());
            }
        }
        return ev;
    }

    /** 模型不可用时的正文：代码拼，只列事实，生效信息留占位 */
    private static String template(ChangeDetailVO d) {
        StringBuilder sb = new StringBuilder();
        sb.append("变更单 ").append(d.header().changeNo()).append("（").append(d.header().name()).append("）已执行，变更内容如下：\n");
        for (AffectedItemVO a : d.affected()) {
            sb.append("· [[").append(a.targetCode()).append("]] ").append(a.targetName() == null ? "" : a.targetName());
            if (a.oldLabel() != null && a.newLabel() != null) {
                sb.append("：").append(a.oldLabel()).append(" → ").append(a.newLabel());
            } else if (a.newNumber() != null) {
                sb.append("：变号为 [[").append(a.newNumber()).append("]]");
            } else {
                sb.append("：").append(a.impactType());
            }
            sb.append('\n');
        }
        sb.append("请各单位自【生效日期】、【起始批次】起按新版本执行。");
        return sb.toString();
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
