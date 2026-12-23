package com.aiplm.plm.core.ai.explain;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.tool.impl.ToolSupport;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.DiffEntry;
import com.aiplm.plm.core.dto.WhereUsedResultVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.BomDiffService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * PA 样板：<b>BOM 差异摘要</b>与<b>反查影响解释</b>（docs/21 §3.4 / §3.5，AI-D4）。
 *
 * <p>两个场景同一个形状 —— <b>代码算，AI 讲</b>：
 * <ol>
 *   <li>领域服务算出确定性结果（差异集合 / 反查集合），这是<b>权威数据</b>，原样返回给前端；</li>
 *   <li>把结果交给模型写一段人话解释。<b>不给模型任何工具</b>：它只能读这份结果，不能自己去查别的；</li>
 *   <li>解释里引用的每个编码必须出自这份结果（{@link CitationGuard}），多出来的一律拦截 ——
 *       "AI 输出中列出的影响项必须是计算结果的子集"（docs/21 §3.3）。</li>
 * </ol>
 * 模型不可用时只是没有解释：计算结果照常返回，人工路径完整（AI-D6）。
 */
@Service
public class AiExplainService {

    public static final String CAP_DIFF = "AI_DIFF_SUMMARY";
    public static final String CAP_WHERE_USED = "AI_WHERE_USED_EXPLAIN";
    public static final String OP_DIFF = "BOM_DIFF_SUMMARY";
    public static final String OP_WHERE_USED = "WHERE_USED_EXPLAIN";
    public static final String PV_DIFF = "ai-diff-summary@2";
    public static final String PV_WHERE_USED = "ai-where-used@2";

    private static final int MAX_TOKENS = 3000;
    /** 交给模型的计算结果上限（字符）。超出就只给前若干条并明说，绝不悄悄截断后让模型以为是全集 */
    private static final int MAX_PAYLOAD_CHARS = 16_000;
    private static final int WHERE_USED_LIMIT = 200;
    /** BomDiffService 换件条目的字段名（旧件 / 新件编码在 oldValue / newValue） */
    private static final String FIELD_CHILD_PART = "childPart";

    /** @2（2026-10-21 真实模型评测）：反查解释把 pendingStructures、RELEASED / INWORK 原样写给用户 —— 两个提示词都补一条 */
    static final String PROMPT_DIFF = """
            你是 PLM 系统里的 BOM 变更摘要助手。用户消息里是系统**计算出的**同一父件两个大版本之间的 BOM 差异（JSON）。
            请写一段 3~6 句的中文变更摘要，给要审阅这次改版的工程师看：
            1. 先给总数：新增几行、删除几行、变更几处。
            2. 再点出关键变化：哪些件被换掉、哪些件用量变了（照抄新旧数值）。
            3. 只能依据给出的 JSON，不得增减条目，不得推测改版原因或成本、重量影响（JSON 里没有这些信息）。
            4. 提到物料编码一律写成 [[编码]]，且只能使用 JSON 中出现过的编码；系统会逐个校验，多出来的会被拦截。
            5. 不要输出 JSON，不要复述这些规则。
            6. 读者是工程师：不要出现 JSON 字段名（如 pendingStructures、usedBy、changedCount）或英文状态码，状态一律说中文（RELEASED=已发布，INWORK=未发布 / 编制中）。
            """;

    static final String PROMPT_WHERE_USED = """
            你是 PLM 系统里的反查影响解释助手。用户消息里是系统**计算出的**某个物料的反查（where-used）结果（JSON）。
            请用 3~6 句中文回答"改动这个件会波及哪些上级产品"：
            1. 先给总数：被多少处引用、直接上级有几个。
            2. 点出最终受影响的上级产品（usedBy 里层级最深的祖先），以及它们所在 BOM 的状态。
            3. pendingStructures 非空时必须说明：这些是"有引用但该 BOM 尚未发布"，不能说成"没人用"；
               total 为 0 且 pendingStructures 为空时，说明"在已发布的 BOM 中没有引用"。
            4. 系统没有提供是否已下发 ERP / MES 的信息，不要推测"已下发"。
            5. 提到物料编码一律写成 [[编码]]，且只能使用 JSON 中出现过的编码；系统会逐个校验，多出来的会被拦截。
            6. 不要输出 JSON，不要复述这些规则。
            7. 读者是工程师：不要出现 JSON 字段名（如 pendingStructures、usedBy、changedCount）或英文状态码，状态一律说中文（RELEASED=已发布，INWORK=未发布 / 编制中）。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final ToolSupport support;
    private final PlmLookupService lookup;
    private final BomDiffService diffService;
    private final BomClosureService closureService;
    private final AiConversationRunner runner;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiExplainService(CapabilityService capabilityService, AutonomyService autonomyService,
                            AclService aclService, ToolSupport support, PlmLookupService lookup,
                            BomDiffService diffService,
                            BomClosureService closureService, AiConversationRunner runner,
                            AuditService auditService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.support = support;
        this.lookup = lookup;
        this.diffService = diffService;
        this.closureService = closureService;
        this.runner = runner;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /**
     * @param computed    代码算出的权威结果（前端以它为准渲染表格）
     * @param explanation AI 的解释（已过引用校验）；降级时为 null
     */
    public record ExplainResult(String sessionId, boolean degraded, String degradeReason, String explanation,
                                List<CitationGuard.Citation> citations, List<String> blockedCodes, Object computed,
                                String modelRef, String promptVersion, long durationMs) {
    }

    /** @param partId 与 partNumber 二选一（页面上手里是 id，外部调用多半是编码） */
    public ExplainResult diffSummary(Long partId, String partNumber, String fromRevision, String toRevision,
                                     String viewCode) {
        if (!StringUtils.hasText(fromRevision) || !StringUtils.hasText(toRevision)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "fromRevision 与 toRevision 都必填");
        }
        Part part = prepare(CAP_DIFF, partId, partNumber);
        String view = StringUtils.hasText(viewCode) ? viewCode.trim().toUpperCase() : PlmLookupService.NATIVE_VIEW;
        BomDiffVO diff = diffService.diffRevisions(part.getId(), fromRevision.trim(), toRevision.trim(), view);
        String user = "父件 [[" + part.getPartNumber() + "]]「" + part.getName() + "」，视图 " + view + "，"
                + diff.fromLabel() + " → " + diff.toLabel() + " 的 BOM 差异：\n" + payload(diff);
        return explain(OP_DIFF, CAP_DIFF, PV_DIFF, PROMPT_DIFF, user, part, diff);
    }

    public ExplainResult whereUsedExplain(Long partId, String partNumber) {
        Part part = prepare(CAP_WHERE_USED, partId, partNumber);
        WhereUsedResultVO wu = closureService.whereUsed(part.getId(), WHERE_USED_LIMIT);
        String user = "物料 [[" + part.getPartNumber() + "]]「" + part.getName() + "」的反查结果：\n" + payload(wu);
        return explain(OP_WHERE_USED, CAP_WHERE_USED, PV_WHERE_USED, PROMPT_WHERE_USED, user, part, wu);
    }

    // ------------------------------------------------------------------

    private Part prepare(String capability, Long partId, String partNumber) {
        capabilityService.requireEffective(capability);
        // 解释的是 BOM 数据：调用者自己要能读 BOM（领域服务里还会再判一次）
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        if (partId != null) {
            return lookup.requirePart(partId);
        }
        Part part = support.findPart(partNumber);
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, ToolSupport.notFound(partNumber));
        }
        return part;
    }

    /**
     * Shared path for BOM explanations. {@code computed} is the authoritative result; the model may
     * only describe it, and any code it cites must appear in the evidence taken from that result.
     */
    private ExplainResult explain(String opCode, String capability, String promptVersion, String systemPrompt,
                                  String userMessage, Part subject, Object computed) {
        int level = autonomyService.levelOf(opCode);
        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();

        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put(subject.getPartNumber(), subject.getName());
        AiConversationRunner.collectPartNumbers(objectMapper.valueToTree(computed), evidence);
        if (computed instanceof BomDiffVO diff && diff.changed() != null) {
            // ★ 换件（同一行号的子件被换掉）在差异里是 field=childPart、旧件编码在 oldValue —— 不叫 partNumber，
            //   按字段名收证据会把**真实被换下的件**当幻觉拦掉（2026-10-21 真实模型评测 D1 抓到）
            for (DiffEntry e : diff.changed()) {
                if (FIELD_CHILD_PART.equals(e.field())) {
                    addSwapped(evidence, e.oldValue());
                    addSwapped(evidence, e.newValue());
                }
            }
        }

        // 不给任何工具：模型只能读这一份计算结果
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(
                systemPrompt, userMessage, List.of(), sessionId, promptVersion, null,
                LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));

        boolean degraded = o.degradeReason() != null;
        CitationGuard.Verified v = CitationGuard.verify(degraded ? null : o.answer(), evidence);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        ObjectNode after = objectMapper.createObjectNode();
        after.put("partNumber", subject.getPartNumber());
        after.set("cited", objectMapper.valueToTree(v.citations().stream().map(CitationGuard.Citation::partNumber).toList()));
        after.set("blocked", objectMapper.valueToTree(v.blocked()));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_" + opCode,
                AclTargets.BOM, subject.getId(), subject.getPartNumber(), null, after.toString(), !degraded,
                o.degradeReason(), (int) ms, null, null, o.modelRef(), promptVersion, level, sessionId));

        return new ExplainResult(sessionId, degraded,
                degraded ? o.degradeReason() + "。计算结果不受影响，可直接查看下方表格。" : null,
                v.text(), v.citations(), v.blocked(), computed, o.modelRef(), promptVersion, ms);
    }

    /** 换件两侧的编码：库里查得到才算证据（"#123" 这类查不到编码的占位不收） */
    private void addSwapped(Map<String, String> evidence, String partNumber) {
        if (!StringUtils.hasText(partNumber) || partNumber.startsWith("#") || evidence.containsKey(partNumber)) {
            return;
        }
        Part p = support.findPart(partNumber);
        if (p != null) {
            evidence.put(p.getPartNumber(), p.getName());
        }
    }

    /** 计算结果 → 交给模型的 JSON。超长时截断并在文本里明说"只给了前 N 条"，不让模型把局部当全集 */
    private String payload(Object computed) {
        JsonNode tree = objectMapper.valueToTree(computed);
        String s = tree.toString();
        if (s.length() <= MAX_PAYLOAD_CHARS) {
            return s;
        }
        return s.substring(0, MAX_PAYLOAD_CHARS) + "\n…（结果过长，以上只是开头部分；总数以 JSON 开头的计数字段为准，"
                + "摘要里不得声称已列全）";
    }
}
