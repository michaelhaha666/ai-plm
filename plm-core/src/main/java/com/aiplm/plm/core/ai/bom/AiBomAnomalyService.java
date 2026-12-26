package com.aiplm.plm.core.ai.bom;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.dto.BomLineVO;
import com.aiplm.plm.core.mapper.BomAnomalyMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <b>BOM 语义异常提示</b>（docs/21 §3.4「BOM 编辑器 / 校验」：规则硬校验 + AI 语义异常提示 ——
 * 用量反常、材质与件类型不符、疑似漏件）。L0：只提示，不改 BOM。
 *
 * <p>分工按 docs/21 §3.3「能用代码判定的不交给模型」：
 * <table>
 *   <tr><th>来源</th><th>检查</th></tr>
 *   <tr><td>RULE（代码）</td><td>非正用量、按件计的单位却是小数用量、行单位与物料主单位不一致、同一子件出现在多行</td></tr>
 *   <tr><td>STAT（代码）</td><td>用量与其它已发布 BOM 的中位数差 {@value #QTY_RATIO} 倍以上（样本 ≥ {@value #MIN_HISTORY}）；
 *       常一起用的件缺了一个（共现置信度 ≥ {@value #COMPANION_CONF}、支持度 ≥ {@value #MIN_HISTORY}）</td></tr>
 *   <tr><td>AI（模型）</td><td>材质与件的名称 / 类型不符 —— 只有这一类要读懂"密封垫用 Q235 钢"为什么怪</td></tr>
 * </table>
 *
 * <p>★ 统计阈值是起步值（没有客户数据前无从量本底），写成常量、在结果里原样带出，不藏在判断里。
 * ★ AI 只能点本 BOM 里有材质的行：行首编码不在其中的整行作废，句中其它编码过 {@link CitationGuard}。
 * 模型不可用时规则与统计照常返回（AI-D6）。
 */
@Service
public class AiBomAnomalyService {

    public static final String CAP = "AI_BOM_ANOMALY";
    public static final String OP = "BOM_ANOMALY_HINT";
    public static final String PV = "ai-bom-anomaly@1";

    public static final String SRC_RULE = "RULE";
    public static final String SRC_STAT = "STAT";
    public static final String SRC_AI = "AI";

    static final double QTY_RATIO = 5.0;
    static final int MIN_HISTORY = 3;
    static final double COMPANION_CONF = 0.8;
    private static final int PEER_LIMIT = 2000;
    private static final int MAX_AI_LINES = 80;
    private static final int MAX_TOKENS = 3000;
    /** 按"件"计的单位：用量出现小数基本是录错（0.5 个螺栓） */
    private static final Set<String> COUNT_UNITS = Set.of("PCS", "PC", "EA", "SET", "个", "件", "套", "台", "只", "根", "块", "片", "副");

    private static final Pattern ITEM_LINE = Pattern.compile("^[\\s\\-*·•\\d.、)）]*\\[\\[([^\\[\\]\\s]{1,64})]]\\s*[：:]\\s*(.+)$");

    static final String PROMPT = """
            你是 PLM 系统里的 BOM 审查助手。用户消息里是一张 BOM 的子件清单（JSON），每行有编码、名称、类型、材质。
            你只做一件事：找出**材质与件的名称或类型明显不符**的行（例如密封垫用 Q235 钢、轴承用 HT200 灰铸铁、
            弹簧用 Q235 普通碳素钢）。规则：
            1. 每个可疑的行输出一行：[[编码]]：<一句话说为什么不符、通常该用什么类别的材料>。编码照抄，只能用 JSON 里的编码。
            2. 拿不准的不要报 —— 宁可少报。名称看不出用途的件（如"零件A"）不要报。
            3. 没有可疑的行就只输出：无
            4. 不要输出别的内容，不要复述规则，不要给修改后的完整 BOM。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final BomTreeService treeService;
    private final BomAnomalyMapper mapper;
    private final AiConversationRunner runner;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiBomAnomalyService(CapabilityService capabilityService, AutonomyService autonomyService,
                               AclService aclService, BomTreeService treeService, BomAnomalyMapper mapper,
                               AiConversationRunner runner, AuditService auditService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.treeService = treeService;
        this.mapper = mapper;
        this.runner = runner;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /**
     * 一条异常提示。{@code evidence} 是代码给出的依据（中位数、样本、共现比例……），AI 的提示只有 {@code message}。
     * level：HIGH / MEDIUM / LOW。
     */
    public record Anomaly(String lineId, String lineNumber, String partNumber, String partName, String kind,
                          String level, String source, String message, Map<String, Object> evidence) {
    }

    public record Result(String sessionId, String structureId, String parentPartNumber, int lineCount,
                         List<Anomaly> anomalies, int ruleCount, int statCount, int aiCount, boolean aiChecked,
                         String aiNote, boolean degraded, String degradeReason, List<String> blockedCodes,
                         List<CitationGuard.Citation> citations, Map<String, Object> thresholds, String modelRef,
                         String promptVersion, long durationMs) {
    }

    /**
     * Checks one BOM for suspicious lines: fixed rules first, then comparison with other released
     * BOMs. The model only comments on findings; it cannot add or remove any.
     */
    public Result check(Long structureId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        long tenantId = TenantContext.get();
        Map<String, Object> head = mapper.structureHead(tenantId, structureId);
        if (head == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "BOM 结构 " + structureId + " 不存在");
        }
        long parentPartId = ((Number) head.get("parentPartId")).longValue();
        String viewCode = String.valueOf(head.get("viewCode"));
        List<BomLineVO> lines = treeService.lines(structureId);
        long t0 = System.nanoTime();

        List<Anomaly> out = new ArrayList<>();
        rules(lines, out);
        Set<Long> childIds = new LinkedHashSet<>();
        lines.forEach(l -> {
            if (l.childPartId() != null) {
                childIds.add(l.childPartId());
            }
        });
        if (!childIds.isEmpty()) {
            quantityOutliers(tenantId, viewCode, parentPartId, lines, childIds, out);
            missingCompanions(tenantId, viewCode, parentPartId, lines, childIds, out);
        }
        int rule = (int) out.stream().filter(a -> SRC_RULE.equals(a.source())).count();
        int stat = out.size() - rule;

        // ---- AI：材质与件是否相符 ----
        int level = autonomyService.levelOf(OP);
        String sessionId = UUID.randomUUID().toString();
        List<Map<String, Object>> withMaterial = materialRows(tenantId, lines);
        AiConversationRunner.Outcome o = null;
        String aiNote;
        Set<String> blocked = new LinkedHashSet<>();
        List<CitationGuard.Citation> citations = new ArrayList<>();
        int ai = 0;
        if (withMaterial.isEmpty()) {
            aiNote = "本 BOM 的子件都没有材质属性，材质语义检查未执行（没有可判断的依据，不调模型）";
        } else {
            List<Map<String, Object>> sent = withMaterial.size() > MAX_AI_LINES ? withMaterial.subList(0, MAX_AI_LINES) : withMaterial;
            Map<String, String> evidence = new LinkedHashMap<>();
            Map<String, BomLineVO> byCode = new LinkedHashMap<>();
            for (Map<String, Object> m : sent) {
                evidence.put(String.valueOf(m.get("code")), String.valueOf(m.get("name")));
            }
            for (BomLineVO l : lines) {
                byCode.putIfAbsent(l.childPartNumber(), l);
            }
            o = runner.run(new AiConversationRunner.Spec(PROMPT, "BOM「" + head.get("parentPartNumber") + " "
                    + head.get("parentPartName") + "」的子件：\n" + json(sent), List.of(), sessionId, PV, null,
                    LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
            if (o.degradeReason() == null && StringUtils.hasText(o.answer())) {
                Set<String> seen = new HashSet<>();
                for (String raw : o.answer().split("\\R")) {
                    Matcher im = ITEM_LINE.matcher(raw.strip());
                    if (!im.matches()) {
                        continue;
                    }
                    String code = im.group(1);
                    CitationGuard.Verified v = CitationGuard.verify(im.group(2).strip(), evidence);
                    blocked.addAll(v.blocked());
                    if (!evidence.containsKey(code)) {
                        blocked.add(code); // 行首编码不在送去判断的行里：整行作废
                        continue;
                    }
                    if (!seen.add(code)) {
                        continue;
                    }
                    BomLineVO l = byCode.get(code);
                    Map<String, Object> mat = sent.stream().filter(x -> code.equals(String.valueOf(x.get("code"))))
                            .findFirst().orElse(Map.of());
                    Map<String, Object> ev = new LinkedHashMap<>();
                    ev.put("material", mat.get("material"));
                    ev.put("typeName", mat.get("type"));
                    out.add(new Anomaly(l == null ? null : String.valueOf(l.id()), l == null ? null : l.lineNumber(),
                            code, evidence.get(code), "MATERIAL_MISMATCH", "MEDIUM", SRC_AI, v.text(), ev));
                    citations.add(new CitationGuard.Citation(code, evidence.get(code), AiConversationRunner.KIND_PART));
                    ai++;
                }
            }
            aiNote = o.degradeReason() != null ? null
                    : "材质语义检查已对 " + sent.size() + " 行执行" + (withMaterial.size() > sent.size()
                    ? "（另有 " + (withMaterial.size() - sent.size() + " 行超出单次上限未检查）") : "");
        }
        boolean degraded = o != null && o.degradeReason() != null;
        long ms = (System.nanoTime() - t0) / 1_000_000;

        ObjectNode after = objectMapper.createObjectNode();
        after.put("lines", lines.size());
        after.put("rule", rule);
        after.put("stat", stat);
        after.put("ai", ai);
        after.set("blocked", objectMapper.valueToTree(blocked));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_" + OP,
                AclTargets.BOM, structureId, String.valueOf(head.get("parentPartNumber")), null, after.toString(),
                !degraded, degraded ? o.degradeReason() : null, (int) ms, null, null,
                o == null ? null : o.modelRef(), PV, level, sessionId));

        Map<String, Object> thresholds = new LinkedHashMap<>();
        thresholds.put("qtyRatio", QTY_RATIO);
        thresholds.put("minHistory", MIN_HISTORY);
        thresholds.put("companionConfidence", COMPANION_CONF);
        return new Result(sessionId, String.valueOf(structureId), String.valueOf(head.get("parentPartNumber")),
                lines.size(), out, rule, stat, ai, o != null && !degraded, aiNote, degraded,
                degraded ? o.degradeReason() + "。规则与统计检查不受影响；材质语义检查未执行" : null,
                new ArrayList<>(blocked), citations, thresholds, o == null ? null : o.modelRef(), PV, ms);
    }

    // ==================================================================
    // RULE
    // ==================================================================

    /**
     * Checks that need no history: non-positive or fractional quantities, unit mismatches and
     * repeated children.
     */
    static void rules(List<BomLineVO> lines, List<Anomaly> out) {
        Map<Long, List<BomLineVO>> byChild = new LinkedHashMap<>();
        for (BomLineVO l : lines) {
            BigDecimal q = l.quantity();
            String unit = l.unit() == null ? null : l.unit().trim();
            if (q == null || q.signum() <= 0) {
                out.add(of(l, "NON_POSITIVE_QTY", "HIGH", SRC_RULE, "用量为 " + q + "，必须大于 0",
                        Map.of("quantity", String.valueOf(q))));
            } else if (unit != null && COUNT_UNITS.contains(unit.toUpperCase(Locale.ROOT))
                    && q.stripTrailingZeros().scale() > 0) {
                out.add(of(l, "FRACTION_QTY", "MEDIUM", SRC_RULE,
                        "单位是「" + unit + "」（按件计），用量却是 " + q.stripTrailingZeros().toPlainString(),
                        Map.of("quantity", q.stripTrailingZeros().toPlainString(), "unit", unit)));
            }
            if (StringUtils.hasText(unit) && StringUtils.hasText(l.childUnit())
                    && !unit.equalsIgnoreCase(l.childUnit().trim())) {
                out.add(of(l, "UNIT_MISMATCH", "MEDIUM", SRC_RULE,
                        "行单位「" + unit + "」与物料主单位「" + l.childUnit() + "」不一致（换算关系要确认）",
                        Map.of("lineUnit", unit, "partUnit", l.childUnit())));
            }
            if (l.childPartId() != null) {
                byChild.computeIfAbsent(l.childPartId(), k -> new ArrayList<>()).add(l);
            }
        }
        for (List<BomLineVO> same : byChild.values()) {
            if (same.size() > 1) {
                List<String> nos = same.stream().map(BomLineVO::lineNumber).toList();
                for (BomLineVO l : same) {
                    out.add(of(l, "DUPLICATE_CHILD", "LOW", SRC_RULE,
                            "同一子件出现在 " + same.size() + " 行（行号 " + String.join("、", nos) + "），确认是否应合并",
                            Map.of("lineNumbers", nos)));
                }
            }
        }
    }

    // ==================================================================
    // STAT
    // ==================================================================

    /**
     * Flags a quantity that is far from what other parents use for the same child. Only rows with
     * the same unit are compared.
     */
    private void quantityOutliers(long tenantId, String viewCode, long parentPartId, List<BomLineVO> lines,
                                  Collection<Long> childIds, List<Anomaly> out) {
        Map<Long, List<Map<String, Object>>> hist = new HashMap<>();
        for (Map<String, Object> r : mapper.historyQuantities(tenantId, viewCode, parentPartId, childIds)) {
            hist.computeIfAbsent(((Number) r.get("childPartId")).longValue(), k -> new ArrayList<>()).add(r);
        }
        for (BomLineVO l : lines) {
            BigDecimal q = l.quantity();
            List<Map<String, Object>> h = hist.get(l.childPartId());
            if (q == null || q.signum() <= 0 || h == null) {
                continue;
            }
            // 只和同单位的比（单位不同的用量没法直接比）
            List<Double> qs = new ArrayList<>();
            List<String> parents = new ArrayList<>();
            for (Map<String, Object> r : h) {
                if (Objects.equals(norm(r.get("unit")), norm(l.unit())) && r.get("qty") != null) {
                    qs.add(((Number) r.get("qty")).doubleValue());
                    parents.add(String.valueOf(r.get("parent")));
                }
            }
            if (qs.size() < MIN_HISTORY) {
                continue;
            }
            double med = median(qs);
            double v = q.doubleValue();
            if (med <= 0) {
                continue;
            }
            double ratio = v / med;
            if (ratio >= QTY_RATIO || ratio <= 1 / QTY_RATIO) {
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("quantity", q.stripTrailingZeros().toPlainString());
                ev.put("median", trim(med));
                ev.put("samples", qs.size());
                ev.put("ratio", Math.round(ratio * 100) / 100.0);
                ev.put("examples", parents.subList(0, Math.min(3, parents.size())));
                out.add(of(l, "QTY_OUTLIER", "HIGH", SRC_STAT,
                        String.format(Locale.ROOT, "用量 %s 与其它 %d 个已发布 BOM 的中位数 %s 相差 %s 倍",
                                q.stripTrailingZeros().toPlainString(), qs.size(), trim(med),
                                trim(ratio >= 1 ? ratio : 1 / ratio)), ev));
            }
        }
    }

    /**
     * Flags a part that usually appears together with a child of this BOM in similar released BOMs
     * but is absent here.
     */
    private void missingCompanions(long tenantId, String viewCode, long parentPartId, List<BomLineVO> lines,
                                   Collection<Long> childIds, List<Anomaly> out) {
        List<Long> peers = mapper.peerStructures(tenantId, viewCode, parentPartId, childIds, PEER_LIMIT);
        if (peers.isEmpty()) {
            return;
        }
        Map<Long, Set<Long>> children = new HashMap<>();
        Map<Long, String[]> info = new HashMap<>();
        Map<Long, String> parentOf = new HashMap<>();
        for (Map<String, Object> r : mapper.structureChildren(tenantId, peers)) {
            long sid = ((Number) r.get("structureId")).longValue();
            long cid = ((Number) r.get("childPartId")).longValue();
            children.computeIfAbsent(sid, k -> new HashSet<>()).add(cid);
            info.putIfAbsent(cid, new String[]{String.valueOf(r.get("partNumber")), String.valueOf(r.get("name"))});
            parentOf.put(sid, String.valueOf(r.get("parent")));
        }
        Set<Long> mine = new HashSet<>(childIds);
        Set<Long> reported = new HashSet<>();
        for (BomLineVO anchor : lines) {
            Long a = anchor.childPartId();
            if (a == null) {
                continue;
            }
            List<Long> withA = children.entrySet().stream().filter(e -> e.getValue().contains(a)).map(Map.Entry::getKey).toList();
            if (withA.size() < MIN_HISTORY) {
                continue;
            }
            Map<Long, Integer> co = new HashMap<>();
            for (Long sid : withA) {
                for (Long b : children.get(sid)) {
                    if (!b.equals(a)) {
                        co.merge(b, 1, Integer::sum);
                    }
                }
            }
            for (Map.Entry<Long, Integer> e : co.entrySet()) {
                long b = e.getKey();
                int n = e.getValue();
                double conf = (double) n / withA.size();
                if (mine.contains(b) || n < MIN_HISTORY || conf < COMPANION_CONF || !reported.add(b)) {
                    continue;
                }
                String[] bi = info.get(b);
                List<String> examples = withA.stream().filter(sid -> children.get(sid).contains(b))
                        .map(parentOf::get).distinct().limit(3).toList();
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("anchor", anchor.childPartNumber());
                ev.put("missingPartNumber", bi[0]);
                ev.put("missingPartName", bi[1]);
                ev.put("together", n);
                ev.put("anchorBoms", withA.size());
                ev.put("confidence", Math.round(conf * 100) / 100.0);
                ev.put("examples", examples);
                out.add(new Anomaly(String.valueOf(anchor.id()), anchor.lineNumber(), bi[0], bi[1], "MISSING_COMPANION",
                        "MEDIUM", SRC_STAT,
                        String.format(Locale.ROOT, "其它 %d 个用到 %s 的已发布 BOM 里，有 %d 个同时用了 %s「%s」，本 BOM 没有",
                                withA.size(), anchor.childPartNumber(), n, bi[0], bi[1]), ev));
            }
        }
    }

    // ==================================================================
    // AI 输入
    // ==================================================================

    /**
     * Groups the children by material code so that the model sees materials instead of thousands of
     * lines.
     */
    private List<Map<String, Object>> materialRows(long tenantId, List<BomLineVO> lines) {
        Set<Long> revs = new LinkedHashSet<>();
        for (BomLineVO l : lines) {
            Long r = l.resolvedRevisionId() != null ? l.resolvedRevisionId() : l.childRevisionId();
            if (r != null) {
                revs.add(r);
            }
        }
        if (revs.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
        for (Map<String, Object> r : mapper.childInfo(tenantId, revs)) {
            if (!StringUtils.hasText((String) r.get("material"))) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", r.get("partNumber"));
            m.put("name", r.get("name"));
            m.put("type", r.get("typeName"));
            m.put("material", r.get("material"));
            byCode.putIfAbsent(String.valueOf(r.get("partNumber")), m);
        }
        return new ArrayList<>(byCode.values());
    }

    // ==================================================================
    // 小工具
    // ==================================================================

    private static Anomaly of(BomLineVO l, String kind, String level, String source, String message,
                              Map<String, Object> evidence) {
        return new Anomaly(String.valueOf(l.id()), l.lineNumber(), l.childPartNumber(), l.childPartName(), kind, level,
                source, message, evidence);
    }

    private static String norm(Object unit) {
        return unit == null ? "" : String.valueOf(unit).trim().toUpperCase(Locale.ROOT);
    }

    static double median(List<Double> xs) {
        List<Double> s = new ArrayList<>(xs);
        s.sort(Double::compareTo);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    private static String trim(double d) {
        return BigDecimal.valueOf(Math.round(d * 100) / 100.0).stripTrailingZeros().toPlainString();
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
