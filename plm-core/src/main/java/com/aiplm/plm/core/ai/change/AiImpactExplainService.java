package com.aiplm.plm.core.ai.change;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ChangeImpactService;
import com.aiplm.plm.core.service.ChangeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <b>影响分析逐项解释</b>（docs/21 §3.4「影响分析」：代码算出影响项，AI 逐项解释反查路径与风险）。
 *
 * <p>分工 —— 与审批摘要同一个形状，但粒度到"每一项"：
 * <ol>
 *   <li><b>代码算</b>：已评估的影响项（人勾过的）+ 反查出来还没勾的候选（BOM 闭包 + 文档引用），
 *       以及每一项的风险标记（{@link #risks}）。这部分是权威数据，原样返回；</li>
 *   <li><b>AI 讲</b>：每一项一句"为什么受影响、评估时要注意什么"。不给工具、只读这份计算结果；
 *       每一句引用的编码都过 {@link CitationGuard}，多出来的拦截；</li>
 *   <li><b>AI 没写到的项不留空</b>：给代码拼的说明（反查路径 + 风险），{@code source=CODE}。
 *       否则看的人分不清"AI 认为这项没什么好说"和"AI 漏了这项"。</li>
 * </ol>
 *
 * <p>★ 候选项 AI 只能说明它<b>为什么被反查出来</b>，不能替人下"不受影响 / 可以忽略"的结论
 * —— 已评估与未评估在台账上的法律含义相反（见 {@code ImpactAnalysisVO} 的说明），排除与否是人的判断。
 */
@Service
public class AiImpactExplainService {

    public static final String CAP = "AI_IMPACT_EXPLAIN";
    public static final String OP = "IMPACT_EXPLAIN";
    public static final String PV = "ai-impact-explain@2";

    /** 处置策略的中文说法（md_dict CHANGE_IMPACT_STRATEGY 的四个内置值；字典外的原样给） */
    private static final Map<String, String> STRATEGY_LABEL = Map.of(
            "REVISE", "升版", "OBSOLETE", "失效", "RENUMBER", "变号", "NO_CHANGE", "不影响");

    public static final String GROUP_EVALUATED = ChangeImpactService.GROUP_EVALUATED;
    public static final String GROUP_CANDIDATE = ChangeImpactService.GROUP_CANDIDATE;
    public static final String SRC_AI = "AI";
    public static final String SRC_CODE = "CODE";

    /** 交给模型逐项解释的上限：再多一次回答写不完，超出的直接给代码说明并明说 */
    static final int MAX_AI_ITEMS = 60;
    private static final int MAX_TOKENS = 3000;
    private static final String T_PART = "PART_REVISION";
    private static final String T_DOC = "DOC_REVISION";

    /** 一行逐项解释：行首（可带列表符号）是 [[编码]]，后接冒号与解释 */
    private static final Pattern ITEM_LINE = Pattern.compile("^[\\s\\-*·•\\d.、)）]*\\[\\[([^\\[\\]\\s]{1,64})]]\\s*[：:]\\s*(.+)$");
    private static final Pattern SUMMARY_LINE = Pattern.compile("^[\\s\\-*·•]*总述\\s*[：:]\\s*(.+)$");

    static final String PROMPT = """
            你是 PLM 系统里的变更影响分析助手。用户消息里是系统**计算出的**一张变更单的影响分析（JSON）：
            items 里每一项有 group（已评估 = 已勾进影响项；未评估候选 = 反查出来但人还没勾）、
            path（反查路径）、risks（代码判出的风险，每条是一句中文）。请按下面的格式输出，不要输出别的：
            第一行：总述：<2~3 句，说影响面有多大、已评估几项、还有几项候选没评估、最要紧的风险>
            之后每一项一行：[[编码]]：<一句话，说它为什么受影响（照 path 讲），以及 risks 里每一条要注意什么>
            规则：
            1. 每个 item 都要写一行，编码照抄 code，不要合并、不要增加 JSON 里没有的项。
            2. 未评估候选只能说明"为什么被反查出来、评估时要看什么"，不得替人下"不受影响 / 可以忽略 / 无需处理"的结论。
            3. 只能依据给出的 JSON，不得推测成本、工期、库存、是否已下发 ERP（JSON 里没有这些）。
            4. 句中再提到别的物料或文档时也写成 [[编码]]，且只能用 JSON 里出现过的编码；多出来的会被系统拦截。
            5. 不要给批准或驳回的建议 —— 决定是人的。
            6. 读者是工程师，用中文业务说法；不要在输出里出现 JSON 字段名或英文代码。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AiConversationRunner runner;
    private final ChangeService changeService;
    private final ChangeImpactService impactService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiImpactExplainService(CapabilityService capabilityService, AutonomyService autonomyService,
                                  AclService aclService, AiConversationRunner runner, ChangeService changeService,
                                  ChangeImpactService impactService, AuditService auditService,
                                  ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.runner = runner;
        this.changeService = changeService;
        this.impactService = impactService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /** 代码判出的一条风险（规则唯一一份在 {@link ChangeImpactService#risks}） */
    public record Risk(String kind, String message) {
        static Risk of(ChangeImpactService.Risk r) {
            return new Risk(r.kind(), r.message());
        }
    }

    /**
     * 一项的解释。{@code path} / {@code risks} 是代码算的（权威）；{@code explain} 是 AI 写的或代码拼的（看 {@code source}）。
     */
    public record ItemExplain(String group, String targetType, Long targetId, String targetCode, String targetName,
                              String targetRevision, Integer depth, String impactType, Boolean released, String path,
                              List<Risk> risks, String explain, String source) {
    }

    public record Result(String sessionId, String changeNo, boolean degraded, String degradeReason, String summary,
                         String summarySource, List<ItemExplain> items, int evaluatedCount, int candidateCount,
                         int aiCount, int codeCount, int notSentToAi, List<CitationGuard.Citation> citations,
                         List<String> blockedCodes, String modelRef, String promptVersion, long durationMs) {
    }

    /** 内部可变行：先由代码填好，再把 AI 的句子贴上去 */
    private static final class Row {
        final String group;
        final String targetType;
        final Long targetId;
        final String code;
        final String name;
        final String revision;
        final Integer depth;
        final String impactType;
        final Boolean released;
        final String path;
        final List<Risk> risks;
        String explain;
        String source;

        Row(String group, String targetType, Long targetId, String code, String name, String revision, Integer depth,
            String impactType, Boolean released, String path, List<Risk> risks) {
            this.group = group;
            this.targetType = targetType;
            this.targetId = targetId;
            this.code = code;
            this.name = name;
            this.revision = revision;
            this.depth = depth;
            this.impactType = impactType;
            this.released = released;
            this.path = path;
            this.risks = risks;
        }
    }

    /**
     * @param seedPartIds 反查种子；为空时取本单已有的物料类影响项（详情页"逐项解释"的默认口径）
     */
    public Result explain(Long changeId, List<Long> seedPartIds) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CHANGE, PermBits.READ);
        ChangeDetailVO d = changeService.detail(changeId);

        // ---- 代码算：每一项 + 风险（与影响分析页 / 导出同一份计算，见 ChangeImpactService）----
        ChangeImpactService.Analysis analysis = impactService.analyze(changeId, seedPartIds);
        List<Row> rows = new ArrayList<>();
        for (ChangeImpactService.Row r : analysis.rows()) {
            rows.add(new Row(r.group(), r.targetType(), r.targetId(), r.targetCode(), r.targetName(),
                    r.targetRevision(), r.depth(), r.impactType(), r.released(), r.path(),
                    r.risks().stream().map(Risk::of).toList()));
        }
        int evaluated = analysis.evaluatedCount();
        int candidates = analysis.candidateCount();
        String codeSummary = codeSummary(rows, evaluated, candidates);

        Map<String, String> evidence = new LinkedHashMap<>();
        Map<String, String> kinds = new LinkedHashMap<>();
        for (Row r : rows) {
            if (r.code != null) {
                evidence.putIfAbsent(r.code, r.name);
                kinds.putIfAbsent(r.code, T_DOC.equals(r.targetType) ? AiConversationRunner.KIND_DOC : AiConversationRunner.KIND_PART);
            }
        }

        int level = autonomyService.levelOf(OP);
        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();
        List<Row> sent = rows.size() > MAX_AI_ITEMS ? rows.subList(0, MAX_AI_ITEMS) : rows;
        AiConversationRunner.Outcome o = null;
        String degradeReason = null;
        if (!rows.isEmpty()) {
            o = runner.run(new AiConversationRunner.Spec(PROMPT, userMessage(d, sent, rows.size(), evaluated, candidates),
                    List.of(), sessionId, PV, null, LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
            degradeReason = o.degradeReason();
        }

        // ---- 把 AI 的句子贴到对应项上 ----
        String summary = null;
        List<CitationGuard.Citation> citations = new ArrayList<>();
        Set<String> seenCite = new LinkedHashSet<>();
        Set<String> blocked = new LinkedHashSet<>();
        if (o != null && degradeReason == null && StringUtils.hasText(o.answer())) {
            Set<String> sentCodes = new LinkedHashSet<>();
            sent.forEach(r -> sentCodes.add(r.code));
            for (String line : o.answer().split("\\R")) {
                String t = line.strip();
                if (t.isEmpty()) {
                    continue;
                }
                Matcher sm = SUMMARY_LINE.matcher(t);
                Matcher im = ITEM_LINE.matcher(t);
                if (sm.matches() && summary == null) {
                    CitationGuard.Verified v = CitationGuard.verify(sm.group(1).strip(), evidence, kinds);
                    summary = v.text();
                    absorb(v, citations, seenCite, blocked);
                } else if (im.matches()) {
                    String code = im.group(1);
                    CitationGuard.Verified v = CitationGuard.verify(im.group(2).strip(), evidence, kinds);
                    absorb(v, citations, seenCite, blocked);
                    if (!sentCodes.contains(code)) {
                        // 行首编码不是计算结果里的项：整行作废（不能让 AI 凭空多出一个影响项）
                        blocked.add(code);
                        continue;
                    }
                    for (Row r : sent) {
                        if (code.equals(r.code) && r.explain == null) {
                            r.explain = v.text();
                            r.source = SRC_AI;
                            if (seenCite.add(code)) {
                                citations.add(new CitationGuard.Citation(code, r.name, kinds.get(code)));
                            }
                            break;
                        }
                    }
                }
            }
        }
        String summarySource = summary != null ? SRC_AI : SRC_CODE;
        if (summary == null) {
            summary = codeSummary;
        }
        int ai = 0;
        List<ItemExplain> items = new ArrayList<>();
        for (Row r : rows) {
            if (r.explain == null) {
                r.explain = codeExplain(r);
                r.source = SRC_CODE;
            } else {
                ai++;
            }
            items.add(new ItemExplain(r.group, r.targetType, r.targetId, r.code, r.name, r.revision, r.depth,
                    r.impactType, r.released, r.path, r.risks, r.explain, r.source));
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        boolean degraded = degradeReason != null;

        ObjectNode after = objectMapper.createObjectNode();
        after.put("changeNo", d.header().changeNo());
        after.put("evaluated", evaluated);
        after.put("candidates", candidates);
        after.put("aiItems", ai);
        after.put("codeItems", rows.size() - ai);
        after.set("blocked", objectMapper.valueToTree(blocked));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_" + OP,
                AclTargets.CHANGE, d.header().id(), d.header().changeNo(), null, after.toString(), !degraded,
                degradeReason, (int) ms, null, null, o == null ? null : o.modelRef(), PV, level, sessionId));
        return new Result(sessionId, d.header().changeNo(), degraded,
                degraded ? degradeReason + "。影响项与风险标记由系统计算，不受影响；每一项已给出系统说明" : null,
                summary, summarySource, items, evaluated, candidates, ai, rows.size() - ai,
                Math.max(0, rows.size() - sent.size()), citations, new ArrayList<>(blocked),
                o == null ? null : o.modelRef(), PV, ms);
    }

    // ==================================================================
    // 代码判的风险 / 代码拼的说明
    // ==================================================================

    /** 规则唯一一份在 {@link ChangeImpactService#risks}；这里只转类型（保留给包内调用方） */
    static List<Risk> risks(String group, String targetType, Integer depth, Boolean released, Boolean locked,
                            String impactType) {
        return ChangeImpactService.risks(group, targetType, depth, released, locked, impactType).stream()
                .map(Risk::of).toList();
    }

    private static String codeExplain(Row r) {
        StringBuilder sb = new StringBuilder(r.path == null ? "" : r.path);
        for (Risk k : r.risks) {
            sb.append(sb.isEmpty() ? "" : "；").append(k.message());
        }
        return sb.toString();
    }

    /** Summary computed without the model. It is the fallback text and the reference for the numbers. */
    private static String codeSummary(List<Row> rows, int evaluated, int candidates) {
        if (rows.isEmpty()) {
            return "本单还没有影响项，也没有可反查的物料（先加入至少一个物料类影响项，或在反查对话框里选种子件）。";
        }
        long unreleased = rows.stream().filter(r -> Boolean.FALSE.equals(r.released)).count();
        long releasedParents = rows.stream().filter(r -> r.risks.stream()
                .anyMatch(k -> "RELEASED_PARENT".equals(k.kind()) || "RELEASED_DOC".equals(k.kind()))).count();
        StringBuilder sb = new StringBuilder("共 ").append(rows.size()).append(" 项：已评估 ").append(evaluated)
                .append("，反查出来还没评估的候选 ").append(candidates).append("。");
        if (candidates > 0) {
            sb.append("候选项需逐一决定纳入或排除。");
        }
        if (unreleased > 0) {
            sb.append("其中 ").append(unreleased).append(" 项尚未发布。");
        }
        if (releasedParents > 0) {
            sb.append(releasedParents).append(" 项是已发布的上级或文档，若一起改须升版。");
        }
        return sb.toString();
    }

    /**
     * Serialises the change and its impact rows for the model, stating explicitly when rows were cut
     * off so that the model does not claim completeness.
     */
    private String userMessage(ChangeDetailVO d, List<Row> sent, int total, int evaluated, int candidates) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("changeNo", d.header().changeNo());
        f.put("changeType", d.header().changeType());
        f.put("name", d.header().name());
        f.put("state", d.header().stateCode());
        f.put("evaluatedCount", evaluated);
        f.put("candidateCount", candidates);
        if (total > sent.size()) {
            f.put("note", "共 " + total + " 项，这里只给前 " + sent.size() + " 项；其余由系统给说明，总述里要提到还有 "
                    + (total - sent.size()) + " 项未列出");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Row r : sent) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", r.code);
            m.put("name", r.name);
            m.put("kind", T_DOC.equals(r.targetType) ? "文档" : "物料");
            // ★ 给模型的一律是中文说法：真实模型实测会把 NOT_EVALUATED / REVISE 这类代码原样抄进说明（2026-10-21 走查）
            m.put("group", GROUP_CANDIDATE.equals(r.group) ? "未评估候选" : "已评估");
            m.put("revision", r.revision);
            if (r.depth != null) {
                m.put("depth", r.depth);
            }
            if (r.impactType != null) {
                m.put("disposition", STRATEGY_LABEL.getOrDefault(r.impactType, r.impactType));
            }
            m.put("released", r.released);
            m.put("path", r.path);
            m.put("risks", r.risks.stream().map(Risk::message).toList());
            items.add(m);
        }
        f.put("items", items);
        try {
            return "变更单 " + d.header().changeNo() + " 的影响分析：\n" + objectMapper.writeValueAsString(f);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void absorb(CitationGuard.Verified v, List<CitationGuard.Citation> citations, Set<String> seen,
                               Set<String> blocked) {
        for (CitationGuard.Citation c : v.citations()) {
            if (seen.add(c.partNumber())) {
                citations.add(c);
            }
        }
        blocked.addAll(v.blocked());
    }
}
