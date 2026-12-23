package com.aiplm.plm.core.ai.classify;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.suggest.SuggestionService;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.ClassificationVO;
import com.aiplm.plm.core.mapper.ClassifyQueryMapper;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ClassificationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 分类建议（docs/21 §3.4「分类 / 编码规则 / 字典：AI 根据存量数据建议分类树，管理员确认」）。
 *
 * <ol>
 *   <li><b>分类树起草（L2）</b>：代码把未归类物料名压成核心词 + 件数（{@link CoreTerm}），
 *       AI 把核心词组织成两层树（只能用给定的词，造词拦截）；落成草稿，管理员在审阅队列确认后
 *       才建节点、并把核心词命中的未归类物料归进去（预览里先给出每个叶子会收多少件）。</li>
 *   <li><b>物料分类建议（L1）</b>：已归类的相似件按相关度投票（代码，带证据）+ AI 在现有叶子分类里挑
 *       （只能挑存在的分类编码）；人点选才归类（走分类服务、审计记人）。</li>
 * </ol>
 */
@Service
public class AiClassificationService {

    public static final String CAP = "AI_CLASSIFY_SUGGEST";
    public static final String OP_SUGGEST = "PART_CLASSIFY_SUGGEST";
    public static final String PV_TREE = "ai-cls-tree@1";
    public static final String PV_SUGGEST = "ai-cls-suggest@1";

    static final int MIN_TERM_COUNT = 2;
    private static final int MAX_TERMS = 80;
    private static final int SAMPLE_LIMIT = 50_000;
    private static final int NEIGHBORS = 30;
    private static final int MAX_LEAVES_TO_AI = 150;
    private static final int MAX_TOKENS = 4000;
    private static final Pattern CODE_LINE = Pattern.compile("^[\\s\\-*·•\\d.、)）]*([A-Za-z0-9_\\-]{1,64})\\s*[：:]\\s*(.+)$");

    static final String PROMPT_TREE = """
            你是 PLM 系统里的物料分类顾问。用户消息里是系统从未归类物料名里提取出的「核心词」与件数（JSON）。
            请把这些核心词组织成一棵两层分类树（大类 → 小类），给离散制造企业的物料管理员用。规则：
            1. 只输出一个 JSON 对象，格式：{"tree":[{"name":"大类名","children":[{"name":"小类名","terms":["核心词",...]}]}]}
            2. terms 只能用用户给的核心词，原样照抄；每个核心词最多出现一次；拿不准归哪的词可以不放。
            3. 大类 3~12 个，每个大类下 1~10 个小类；名称用行业通用叫法（如 紧固件 / 轴承 / 密封件 / 传动件 / 结构件 / 电气件）。
            4. 不要输出 JSON 之外的任何文字。
            """;

    static final String PROMPT_SUGGEST = """
            你是 PLM 系统里的物料分类助手。用户消息里是一个物料（名称、类型、核心词）、相似件投票结果，以及现有的小类清单（编码 + 路径）。
            请从小类清单里挑出最合适的 1~3 个，每个一行：
            分类编码：一句话理由
            规则：分类编码只能照抄清单里的；拿不准就只给 1 个；清单里没有合适的就只输出：无。不要输出别的内容。
            """;

    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final ClassifyQueryMapper queryMapper;
    private final ClassificationService classificationService;
    private final PartMapper partMapper;
    private final MdTypeDefinitionMapper typeMapper;
    private final AiConversationRunner runner;
    private final DraftService draftService;
    private final SuggestionService suggestionService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiClassificationService(CapabilityService capabilityService, AclService aclService,
                                   ClassifyQueryMapper queryMapper, ClassificationService classificationService,
                                   PartMapper partMapper, MdTypeDefinitionMapper typeMapper,
                                   AiConversationRunner runner, DraftService draftService,
                                   SuggestionService suggestionService, AuditService auditService,
                                   ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.aclService = aclService;
        this.queryMapper = queryMapper;
        this.classificationService = classificationService;
        this.partMapper = partMapper;
        this.typeMapper = typeMapper;
        this.runner = runner;
        this.draftService = draftService;
        this.suggestionService = suggestionService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public record TermStat(String term, int count, List<String> examples) {
    }

    public record TreeDraftResult(String sessionId, boolean degraded, String degradeReason, int sampledParts,
                                  int termCount, List<TermStat> terms, DraftService.DraftVO draft,
                                  List<String> blockedTerms, String modelRef, String promptVersion, long durationMs) {
    }

    public record Candidate(String classificationId, String clsCode, String name, String path, double score,
                            List<String> sources, String reason) {
    }

    public record SuggestResult(String suggestionId, String partId, String partNumber, String partName,
                                String coreTerm, String currentClassification, List<Candidate> candidates,
                                int neighbors, boolean degraded, String degradeReason, List<String> blockedCodes,
                                String modelRef, String promptVersion) {
    }

    // ==================================================================
    // 1. 分类树起草（L2）
    // ==================================================================

    /**
     * Proposes a classification tree from the names of unclassified parts. Terms are counted in
     * code; the model only groups them, and the result is a draft to be confirmed.
     */
    public TreeDraftResult draftTree() {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        long t0 = System.nanoTime();
        List<Map<String, Object>> rows = queryMapper.unclassified(TenantContext.get(), SAMPLE_LIMIT);
        List<TermStat> terms = termStats(rows);
        if (terms.isEmpty()) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED,
                    "没有可归纳的未归类物料（核心词至少出现 " + MIN_TERM_COUNT + " 次才参与起草）");
        }
        String sessionId = UUID.randomUUID().toString();
        List<Map<String, Object>> msg = new ArrayList<>();
        for (TermStat t : terms) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("term", t.term());
            m.put("count", t.count());
            m.put("examples", t.examples());
            msg.add(m);
        }
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(PROMPT_TREE,
                "未归类物料 " + rows.size() + " 件，核心词（按件数降序）：\n" + json(msg), List.of(), sessionId, PV_TREE,
                null, LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        if (o.degradeReason() != null) {
            audit("AI_" + ClassificationTreeDraftAction.OP_CODE, false, o, sessionId, ms, "{\"degraded\":true}");
            return new TreeDraftResult(sessionId, true, o.degradeReason() + "。下面是系统提取的核心词与件数，可据此手工建分类",
                    rows.size(), terms.size(), terms, null, List.of(), o.modelRef(), PV_TREE, ms);
        }
        Set<String> allowed = new LinkedHashSet<>();
        terms.forEach(t -> allowed.add(t.term()));
        List<String> blocked = new ArrayList<>();
        ArrayNode tree = parseTree(o.answer(), allowed, blocked);
        if (tree.isEmpty()) {
            audit("AI_" + ClassificationTreeDraftAction.OP_CODE, false, o, sessionId, ms, "{\"emptyTree\":true}");
            return new TreeDraftResult(sessionId, true, "模型没有给出可用的分类树（格式不对或词全被拦下）。下面是系统提取的核心词与件数",
                    rows.size(), terms.size(), terms, null, blocked, o.modelRef(), PV_TREE, ms);
        }
        ObjectNode payload = objectMapper.createObjectNode();
        payload.set("tree", tree);
        payload.put("assignParts", true);
        DraftService.DraftVO draft = draftService.draft(ClassificationTreeDraftAction.OP_CODE, payload,
                new DraftService.DraftContext(sessionId, o.modelRef(), PV_TREE, null));
        return new TreeDraftResult(sessionId, false, null, rows.size(), terms.size(), terms, draft, blocked,
                o.modelRef(), PV_TREE, ms);
    }

    /** 核心词统计：出现 ≥ MIN_TERM_COUNT 次的前 MAX_TERMS 个，带 3 个例子 */
    static List<TermStat> termStats(List<Map<String, Object>> rows) {
        Map<String, int[]> cnt = new HashMap<>();
        Map<String, List<String>> ex = new HashMap<>();
        for (Map<String, Object> r : rows) {
            String name = String.valueOf(r.get("name"));
            String t = CoreTerm.of(name);
            if (t == null) {
                continue;
            }
            cnt.computeIfAbsent(t, k -> new int[1])[0]++;
            List<String> e = ex.computeIfAbsent(t, k -> new ArrayList<>());
            if (e.size() < 3 && !e.contains(name)) {
                e.add(name);
            }
        }
        return cnt.entrySet().stream().filter(e -> e.getValue()[0] >= MIN_TERM_COUNT)
                .sorted(Comparator.comparingInt((Map.Entry<String, int[]> e) -> -e.getValue()[0]).thenComparing(Map.Entry::getKey))
                .limit(MAX_TERMS)
                .map(e -> new TermStat(e.getKey(), e.getValue()[0], ex.get(e.getKey()))).toList();
    }

    /** 解析并清洗模型给的树：只留给定核心词、每词只归一处、空的小类 / 大类丢弃 */
    ArrayNode parseTree(String answer, Set<String> allowed, List<String> blocked) {
        ArrayNode out = objectMapper.createArrayNode();
        if (!StringUtils.hasText(answer)) {
            return out;
        }
        int a = answer.indexOf('{');
        int b = answer.lastIndexOf('}');
        if (a < 0 || b <= a) {
            return out;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(answer.substring(a, b + 1));
        } catch (Exception e) {
            return out;
        }
        Set<String> used = new LinkedHashSet<>();
        for (JsonNode top : root.path("tree")) {
            String topName = clip(top.path("name").asText(""));
            if (topName.isEmpty()) {
                continue;
            }
            ArrayNode kids = objectMapper.createArrayNode();
            for (JsonNode leaf : top.path("children")) {
                String leafName = clip(leaf.path("name").asText(""));
                ArrayNode ts = objectMapper.createArrayNode();
                for (JsonNode t : leaf.path("terms")) {
                    String term = t.asText("").trim();
                    if (!allowed.contains(term)) {
                        if (!term.isEmpty() && !blocked.contains(term)) {
                            blocked.add(term);
                        }
                    } else if (used.add(term)) {
                        ts.add(term);
                    }
                }
                if (!leafName.isEmpty() && !ts.isEmpty()) {
                    ObjectNode l = objectMapper.createObjectNode();
                    l.put("name", leafName);
                    l.set("terms", ts);
                    kids.add(l);
                }
            }
            if (!kids.isEmpty()) {
                ObjectNode n = objectMapper.createObjectNode();
                n.put("name", topName);
                n.set("children", kids);
                out.add(n);
            }
        }
        return out;
    }

    // ==================================================================
    // 2. 物料分类建议（L1）
    // ==================================================================

    /**
     * Suggests leaf classes for one part. Similar classified parts vote on the candidates; the model
     * may only choose among them.
     */
    public SuggestResult suggestForPart(Long partId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.READ);
        suggestionService.requireSuggestLevel(OP_SUGGEST);
        Part part = partMapper.selectById(partId);
        if (part == null || part.getDeletedAt() == null || part.getDeletedAt() != 0L
                || !part.getTenantId().equals(TenantContext.get())) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料 " + partId + " 不存在");
        }
        List<ClassificationVO> tree = classificationService.tree();
        Map<String, ClassificationVO> byId = new LinkedHashMap<>();
        tree.forEach(c -> byId.put(c.id(), c));
        List<ClassificationVO> leaves = tree.stream().filter(c -> c.childCount() == null || c.childCount() == 0).toList();
        if (leaves.isEmpty()) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "还没有分类树，先建分类（可用「AI 起草分类树」）");
        }
        String core = CoreTerm.of(part.getName());

        // ---- 代码：已归类相似件按相关度投票 ----
        String q = Normalizer.normalize(part.getName(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        List<Map<String, Object>> nb = queryMapper.classifiedNeighbors(TenantContext.get(), q, part.getId(), NEIGHBORS);
        Map<String, double[]> vote = new LinkedHashMap<>();
        Map<String, List<String>> voters = new HashMap<>();
        double sum = 0;
        for (Map<String, Object> r : nb) {
            String cid = String.valueOf(r.get("clsId"));
            double w = ((Number) r.get("score")).doubleValue();
            // ★ 按核心词的二元组重合度加权；核心词一个字都不重合的近邻不投票 ——
            //   全文召回会因为规格相同（M10、6206）把毫不相干的件拉进来（2026-10-21 评测：「法兰面螺母 M10」
            //   被一批「验收夹具… M10」投到了别的分类）。核心词完全相同的权重最高。
            String nCore = CoreTerm.of(String.valueOf(r.get("name")));
            if (core != null) {
                double j = coreJaccard(core, nCore);
                if (j == 0) {
                    continue;
                }
                w *= 1 + 2 * j;
            }
            vote.computeIfAbsent(cid, k -> new double[2]);
            vote.get(cid)[0] += w;
            vote.get(cid)[1] += 1;
            sum += w;
            List<String> v = voters.computeIfAbsent(cid, k -> new ArrayList<>());
            if (v.size() < 3) {
                v.add(r.get("partNumber") + " " + r.get("name"));
            }
        }
        Map<String, Double> score = new LinkedHashMap<>();
        Map<String, List<String>> sources = new HashMap<>();
        Map<String, String> reasons = new HashMap<>();
        for (Map.Entry<String, double[]> e : vote.entrySet()) {
            if (!byId.containsKey(e.getKey())) {
                continue;
            }
            score.put(e.getKey(), e.getValue()[0] / sum);
            sources.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add("KNN");
            reasons.put(e.getKey(), String.format(Locale.ROOT, "%d 个已归类相似件在这一类（%s）",
                    (int) e.getValue()[1], String.join("、", voters.get(e.getKey()))));
        }

        // ---- AI：在现有叶子分类里挑 ----
        String sessionId = UUID.randomUUID().toString();
        Map<String, ClassificationVO> leafByCode = new LinkedHashMap<>();
        leaves.stream().limit(MAX_LEAVES_TO_AI).forEach(l -> leafByCode.put(l.clsCode(), l));
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("name", part.getName());
        msg.put("type", typeName(part.getTypeId()));
        msg.put("coreTerm", core);
        List<Map<String, Object>> knn = new ArrayList<>();
        score.forEach((cid, s) -> knn.add(Map.of("clsCode", byId.get(cid).clsCode(), "share", Math.round(s * 100) + "%")));
        msg.put("neighborVotes", knn);
        List<Map<String, String>> leafList = new ArrayList<>();
        leafByCode.values().forEach(l -> leafList.add(Map.of("code", l.clsCode(), "path", pathOf(l, byId))));
        msg.put("leaves", leafList);
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(PROMPT_SUGGEST, json(msg), List.of(),
                sessionId, PV_SUGGEST, null, LlmGateway.LEVEL_INTERNAL, 1, 2000));
        List<String> blocked = new ArrayList<>();
        if (o.degradeReason() == null && StringUtils.hasText(o.answer())) {
            int rank = 0;
            Set<String> seenLeaf = new LinkedHashSet<>();
            for (String raw : o.answer().split("\\R")) {
                String line = raw.replaceAll("[*`#>]", "").strip();
                if (line.isEmpty()) {
                    continue;
                }
                String[] hit = matchLeaf(line, leafByCode);
                ClassificationVO leaf = hit == null ? null : leafByCode.get(hit[0]);
                if (leaf == null) {
                    Matcher m = CODE_LINE.matcher(line);
                    if (m.matches()) {
                        blocked.add(m.group(1)); // 造了一个不存在的分类编码：拦下，不进候选
                    }
                    continue;
                }
                if (!seenLeaf.add(leaf.id())) {
                    continue;
                }
                double bonus = rank == 0 ? 0.5 : rank == 1 ? 0.3 : 0.2;
                rank++;
                score.merge(leaf.id(), bonus, Double::sum);
                sources.computeIfAbsent(leaf.id(), k -> new ArrayList<>()).add("AI");
                reasons.merge(leaf.id(), "AI：" + hit[1], (x, y) -> x + "；" + y);
                if (rank == 3) {
                    break;
                }
            }
        }
        List<Candidate> cands = score.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(3)
                .map(e -> {
                    ClassificationVO c = byId.get(e.getKey());
                    return new Candidate(c.id(), c.clsCode(), c.name(), pathOf(c, byId),
                            Math.round(e.getValue() * 100) / 100.0, sources.get(e.getKey()), reasons.get(e.getKey()));
                }).toList();
        List<Map<String, Object>> stored = cands.stream()
                .map(c -> objectMapper.convertValue(c, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
                })).toList();
        SuggestionService.SuggestionVO s = suggestionService.record(OP_SUGGEST, AclTargets.PART, part.getId(),
                part.getPartNumber() + " " + part.getName(), stored, o.modelRef(), PV_SUGGEST, sessionId);
        ClassificationVO cur = part.getClassificationId() == null ? null : byId.get(String.valueOf(part.getClassificationId()));
        boolean degraded = o.degradeReason() != null;
        return new SuggestResult(s.id(), String.valueOf(part.getId()), part.getPartNumber(), part.getName(), core,
                cur == null ? null : pathOf(cur, byId), cands, nb.size(), degraded,
                degraded ? o.degradeReason() + "。候选只来自已归类相似件的投票" : null, blocked, o.modelRef(), PV_SUGGEST);
    }

    // ==================================================================

    /**
     * 从一行模型输出里认出它挑的小类。真实模型常写「AIEVAL-5（箱体壳体）：理由」或加粗 —— 只认「编码：」会全部漏掉
     * （同密级建议，docs/20 坑 90）。先找清单里的编码（独立词、最先出现的），再找<b>唯一</b>的小类名。
     *
     * @return {编码, 理由}；认不出返回 null
     */
    static String[] matchLeaf(String line, Map<String, ClassificationVO> leafByCode) {
        String best = null;
        int bestAt = Integer.MAX_VALUE;
        int bestEnd = 0;
        for (String code : leafByCode.keySet()) {
            Matcher m = Pattern.compile("(?<![A-Za-z0-9_\\-])" + Pattern.quote(code) + "(?![A-Za-z0-9_\\-])").matcher(line);
            if (m.find() && m.start() < bestAt) {
                best = code;
                bestAt = m.start();
                bestEnd = m.end();
            }
        }
        if (best == null) {
            Map<String, List<String>> byName = new HashMap<>();
            leafByCode.forEach((code, l) -> byName.computeIfAbsent(l.name(), k -> new ArrayList<>()).add(code));
            for (Map.Entry<String, List<String>> e : byName.entrySet()) {
                int at = e.getValue().size() == 1 ? line.indexOf(e.getKey()) : -1;
                if (at >= 0 && at < bestAt) {
                    best = e.getValue().get(0);
                    bestAt = at;
                    bestEnd = at + e.getKey().length();
                }
            }
        }
        if (best == null) {
            return null;
        }
        String reason = line.substring(Math.min(bestEnd, line.length())).replaceFirst("^[\\s）)]*[：:，,]?\\s*", "").strip();
        return new String[]{best, reason.isEmpty() ? line : reason};
    }

    /** 两个核心词的二元组 Jaccard；任一为空返回 0 */
    static double coreJaccard(String a, String b) {
        if (a == null || b == null) {
            return 0;
        }
        Set<String> ga = bigrams(a);
        Set<String> gb = bigrams(b);
        if (ga.isEmpty() || gb.isEmpty()) {
            return 0;
        }
        Set<String> inter = new LinkedHashSet<>(ga);
        inter.retainAll(gb);
        Set<String> union = new LinkedHashSet<>(ga);
        union.addAll(gb);
        return (double) inter.size() / union.size();
    }

    private static Set<String> bigrams(String s) {
        Set<String> g = new LinkedHashSet<>();
        for (int i = 0; i + 1 < s.length(); i++) {
            g.add(s.substring(i, i + 2));
        }
        return g;
    }

    static String pathOf(ClassificationVO c, Map<String, ClassificationVO> byId) {
        List<String> names = new ArrayList<>();
        ClassificationVO cur = c;
        int guard = 0;
        while (cur != null && guard++ < 20) {
            names.add(0, cur.name());
            cur = cur.parentId() == null ? null : byId.get(cur.parentId());
        }
        return String.join(" / ", names);
    }

    private String typeName(Long typeId) {
        if (typeId == null) {
            return null;
        }
        MdTypeDefinition t = typeMapper.selectById(typeId);
        return t == null ? null : t.getName();
    }

    private static String clip(String s) {
        String t = s == null ? "" : s.trim();
        return t.length() > 40 ? t.substring(0, 40) : t;
    }

    private void audit(String action, boolean ok, AiConversationRunner.Outcome o, String sessionId, long ms, String after) {
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, action, AclTargets.MD,
                null, null, null, after, ok, o.degradeReason(), (int) ms, null, null, o.modelRef(), PV_TREE, null, sessionId));
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
