package com.aiplm.plm.core.ai.importmap;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.imports.ExcelReader;
import com.aiplm.plm.core.imports.ImportTemplate;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.BomImportService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.VaultFileService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * PA 样板：<b>BOM 导入列映射</b> —— 客户 Excel 的表头千奇百怪时，由 AI 判断「哪一列是哪个字段」。
 *
 * <p>依据 {@code docs/21} §3.4：这一块<b>刻意不维护同义词表</b>。
 * 客户会把"物料编码"写成"件号 / 图号 / Item No. / 编码(必填)"……任何写死的表都追不上，
 * 而且"猜客户词表"本身就是拿我们的臆测当需求（{@code docs/12} §7）。
 * 所以分工是：
 * <ul>
 *   <li><b>代码</b>：拿模板 {@code columns_json} 里已有的 {@code field} / {@code label}
 *       做归一化模糊匹配，给出<b>可解释</b>的候选（确定性、可复跑、不依赖模型）；</li>
 *   <li><b>AI</b>：在<b>模板已定义的字段全集</b>里选一个（含"这一列不用"）。它擅长读陌生表头，
 *       但<b>不许造字段</b> —— 选了全集之外的字段一律拦下（{@link #FIELD_UNUSED} 除外）。</li>
 * </ul>
 *
 * <p>★ 本服务是 <b>L2 起草-确认</b>（{@code ai_autonomy_policy.BOM_IMPORT_MAPPING}，op_kind=WRITE）：
 * 建议算出来后<b>不直接导入</b>，而是生成一份草稿等人确认；确认才按映射跑校验、生成导入任务。
 * 于是"AI 猜错了"的代价是"人看一眼改一格"，不是"两万行数据入库了才发现列错位"。
 *
 * <p>模型不可用（没配 / 超时 / 断网）时<b>不报错</b>：降级为代码算出的候选，人照样能确认
 * —— 这一列的映射从"AI 猜"退回"按字段名猜"，人工路径全程可用（{@code docs/21} §3.5 验收 6）。
 */
@Service
public class AiImportMapService {

    public static final String CAP = "AI_IMPORT_MAP";
    public static final String OP_CODE = "BOM_IMPORT_MAPPING";
    public static final String PROMPT_VERSION = "ai-import-map@1";

    /** 模型表示"这一列没有对应字段"时写的值 */
    public static final String FIELD_UNUSED = "UNASSIGNED";

    private static final Logger log = LoggerFactory.getLogger(AiImportMapService.class);
    private static final int MAX_TOKENS = 1600;
    private static final int SAMPLE_ROWS = 3;
    /** 交给模型的表头列数上限。超出的列只给代码候选，不让提示词无限膨胀 */
    private static final int MAX_COLS_TO_MODEL = 60;

    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final BomImportService importService;
    private final VaultFileService vaultFileService;
    private final AiConversationRunner runner;
    private final DraftService draftService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiImportMapService(CapabilityService capabilityService, AclService aclService,
                              BomImportService importService, VaultFileService vaultFileService,
                              AiConversationRunner runner, DraftService draftService,
                              AuditService auditService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.aclService = aclService;
        this.importService = importService;
        this.vaultFileService = vaultFileService;
        this.runner = runner;
        this.draftService = draftService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    // ==================================================================
    // 结果
    // ==================================================================

    /** 一列的候选字段（代码算出，带分数，分数只用于排序与展示） */
    public record Candidate(String field, String label, int score) {
    }

    /**
     * 一列的映射结论。
     *
     * @param source  {@code AI} 采纳了模型的选择 / {@code CODE} 模型没给或给的被拦下，用代码候选 /
     *                {@code TEMPLATE} 文件里这一列没表头，沿用模板默认
     */
    public record ColumnMap(String col, String header, String field, String fieldLabel, boolean required,
                            boolean used, String source, String reason, String aiPick, String codeTop,
                            List<Candidate> candidates, List<String> sample) {
    }

    public record MapResult(
            String sessionId,
            Long draftId,
            String tplCode,
            Long fileId,
            boolean degraded,
            String degradeReason,
            List<ColumnMap> columns,
            /** 模型提议了模板里没有的字段 —— 已拦下，对应列回落到代码候选 */
            List<String> blocked,
            List<String> warnings,
            String modelRef,
            String promptVersion,
            long durationMs
    ) {
        /** 最终生效的映射：列字母 → 字段。{@code used=false} 的列不出现在里面 */
        public Map<String, String> mapping() {
            Map<String, String> m = new LinkedHashMap<>();
            for (ColumnMap c : columns) {
                if (c.used() && c.field() != null) {
                    m.put(c.col(), c.field());
                }
            }
            return m;
        }
    }

    // ==================================================================
    // 主流程
    // ==================================================================

    /**
     * 读一次 Excel 的表头，给出「列 → 字段」建议，并落成一份待确认草稿。
     *
     * @param tplCode  导入模板编码
     * @param xlsx     文件字节
     * @param fileName 原始文件名（只用于回执与审计）
     */
    public MapResult suggest(String tplCode, byte[] xlsx, String fileName) {
        // 两扇门：导入本身得能用，AI 映射另有一个开关（关掉 AI 不影响人工导入）
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        capabilityService.requireEffective("BOM_IMPORT_EXCEL");
        capabilityService.requireEffective(CAP);

        ImportTemplate tpl = importService.templateOf(tplCode);
        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();
        MapCore core = mapColumns(tpl, xlsx, sessionId, PROMPT_VERSION);
        AiConversationRunner.Outcome o = core.outcome();
        boolean degraded = o.degradeReason() != null;
        List<ColumnMap> columns = core.columns();
        List<String> blocked = core.blocked();
        List<String> warnings = core.warnings();
        Map<String, String> aiPicks = core.aiPicks();
        long ms = (System.nanoTime() - t0) / 1_000_000;

        // ---- 落草稿（业务表零变化）。文件先入库：确认时靠 fileId 取回字节 ----
        Long fileId = vaultFileService.store(fileName == null ? "import-map.xlsx" : fileName,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx, "IMPORT").getId();

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("tplCode", tplCode);
        payload.put("fileId", fileId);
        payload.put("fileName", fileName == null ? "" : fileName);
        payload.put("autoNumber", false);
        ObjectNode mapping = payload.putObject("mapping");
        // 只把"有表头且决定采用"的列写进映射；没表头的列沿用模板默认，不必重复
        for (ColumnMap c : columns) {
            if (c.used() && c.header() != null) {
                mapping.put(c.col(), c.field());
            }
        }
        DraftService.DraftVO vo = draftService.draft(OP_CODE, payload,
                new DraftService.DraftContext(sessionId, o.modelRef(), PROMPT_VERSION, null));

        ObjectNode after = objectMapper.createObjectNode();
        after.put("tplCode", tplCode);
        after.put("draftId", vo.id());
        after.set("blocked", objectMapper.valueToTree(blocked));
        after.put("degraded", degraded);
        after.put("mappedCols", mapping.size());
        auditService.record(new AuditService.AuditEntry(AuditService.ACTOR_AI,
                degraded ? AuditService.AI_MODE_READ : AuditService.AI_MODE_DRAFT, "AI_" + OP_CODE,
                AclTargets.BOM, fileId, tplCode, null, after.toString(), !degraded, o.degradeReason(),
                (int) ms, null, null, o.modelRef(), PROMPT_VERSION, null, sessionId));

        log.info("导入列映射：模板 {} / {} 列，AI 采纳 {} 列，拦下 {} 个越界字段，降级={}",
                tplCode, columns.size(), aiPicks.size(), blocked.size(), degraded);

        return new MapResult(sessionId, vo.id(), tplCode, fileId, degraded,
                degraded ? o.degradeReason() + "。已退回按字段名匹配的结果，仍可人工确认后再导入。" : null,
                columns, blocked, warnings, o.modelRef(), PROMPT_VERSION, ms);
    }

    /** 一次「列 → 字段」判断的全部产出（供本服务起草导入映射、也供导入模板起草复用） */
    public record MapCore(List<ColumnMap> columns, List<String> blocked, List<String> warnings,
                          Map<String, String> aiPicks, AiConversationRunner.Outcome outcome) {
    }

    /**
     * 读表头与样例 → 代码候选 → AI 在模板字段全集里选 → 决策。不落库、不审计（调用方各自落草稿与留痕）。
     *
     * @param tpl 字段全集与表头行 / 数据起始行都取自它（模板起草时传 {@link ImportTemplate#withRows} 的副本）
     */
    public MapCore mapColumns(ImportTemplate tpl, byte[] xlsx, String sessionId, String promptVersion) {
        Map<String, String> headers = ExcelReader.readHeaderRow(xlsx, tpl.sheetIndex, tpl.headerRow);
        if (headers.isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "文件第 " + tpl.headerRow + " 行没有读到表头（该行为空或工作表不存在）——"
                            + "请先确认表头在第几行；模板当前配置为第 " + tpl.headerRow + " 行");
        }
        Map<String, List<String>> samples = sampleRows(xlsx, tpl, headers.keySet());
        List<ColumnPlan> plans = planColumns(tpl, headers, samples);
        // ---- AI 在模板字段全集里选。不给任何工具：它只需要读这一份表头 ----
        Map<String, String> fields = fieldLabels(tpl);
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(
                PROMPT, userMessage(tpl, plans, fields), List.of(), sessionId, promptVersion, null,
                LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
        Map<String, String> aiPicks = new LinkedHashMap<>();
        List<String> blocked = new ArrayList<>();
        if (o.degradeReason() == null) {
            parseMapping(o.answer(), fields.keySet(), aiPicks, blocked);
        }
        List<ColumnMap> columns = decide(plans, aiPicks, blocked, tpl);
        return new MapCore(columns, blocked, warnUnmappedRequired(tpl, columns), aiPicks, o);
    }

    // ==================================================================
    // 代码侧：候选与决策
    // ==================================================================

    /** 一列的中间计划：表头原文 + 代码候选 + 样例值 */
    private record ColumnPlan(String col, String header, String templateField, boolean required,
                              List<Candidate> candidates, List<String> sample) {
    }

    /**
     * Lists every column to map: the template's columns first, then columns that exist only in the
     * customer's file.
     */
    private List<ColumnPlan> planColumns(ImportTemplate tpl, Map<String, String> headers,
                                         Map<String, List<String>> samples) {
        List<ColumnPlan> out = new ArrayList<>();
        for (ImportTemplate.Column c : tpl.columns) {
            String header = headers.get(c.col().toUpperCase(Locale.ROOT));
            List<Candidate> cands = header == null ? List.of() : candidates(header, tpl.columns);
            out.add(new ColumnPlan(c.col(), header, c.field(), c.required(), cands,
                    samples.getOrDefault(c.col().toUpperCase(Locale.ROOT), List.of())));
        }
        // 客户文件里多出来的列（模板没定义的字母）也要给 AI 看：里面常有"备注""材质"这类有效信息
        for (Map.Entry<String, String> e : headers.entrySet()) {
            boolean known = tpl.columns.stream()
                    .anyMatch(c -> c.col().equalsIgnoreCase(e.getKey()));
            if (!known) {
                out.add(new ColumnPlan(e.getKey(), e.getValue(), null, false,
                        candidates(e.getValue(), tpl.columns),
                        samples.getOrDefault(e.getKey(), List.of())));
            }
        }
        return out;
    }

    /** 归一化后按 field / label 打分。只做"看字面"的匹配，语义判断交给模型 */
    private static List<Candidate> candidates(String header, List<ImportTemplate.Column> columns) {
        String h = normalize(header);
        if (h.isEmpty()) {
            return List.of();
        }
        List<Candidate> out = new ArrayList<>();
        for (ImportTemplate.Column c : columns) {
            String label = normalize(c.label() == null ? "" : c.label());
            String field = normalize(c.field());
            int score = 0;
            if (h.equals(field)) {
                score = 100;
            } else if (!label.isEmpty() && h.equals(label)) {
                score = 96;
            } else if (!label.isEmpty() && (h.contains(label) || label.contains(h))) {
                score = 78;
            } else if (field.length() >= 4 && (h.contains(field) || field.contains(h))) {
                score = 70;
            }
            if (score > 0) {
                out.add(new Candidate(c.field(), c.label(), score));
            }
        }
        out.sort(Comparator.comparingInt(Candidate::score).reversed()
                .thenComparing(Candidate::field));
        return out.size() > 3 ? out.subList(0, 3) : out;
    }

    /** 去掉空格、标点、全角，只留可比的字面。客户爱在表头加"（必填）""*"" /"这类装饰 */
    private static String normalize(String s) {
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (Character.isWhitespace(ch)) {
                continue;
            }
            if (ch >= 'Ａ' && ch <= 'Ｚ') {
                ch = (char) (ch - 'Ａ' + 'a');
            } else if (ch >= 'ａ' && ch <= 'ｚ') {
                // 已是小写形式，直接收
            } else if (ch > 128 && Character.isLetterOrDigit(ch)) {
                // 中日韩文字保留
            }
            if (Character.isLetterOrDigit(ch)) {
                sb.append(Character.toLowerCase(ch));
            }
        }
        return sb.toString();
    }

    /** 逐列定案：AI 有且合法 → AI；否则代码 top1；都没有 → 沿用模板默认 */
    private List<ColumnMap> decide(List<ColumnPlan> plans, Map<String, String> aiPicks,
                                   List<String> blocked, ImportTemplate tpl) {
        Map<String, String> labels = fieldLabels(tpl);
        List<ColumnMap> out = new ArrayList<>();
        for (ColumnPlan p : plans) {
            String ai = aiPicks.get(p.col());
            String field;
            String source;
            String reason;
            if (ai != null && !ai.isBlank() && !FIELD_UNUSED.equalsIgnoreCase(ai)) {
                field = ai;
                source = "AI";
                reason = "模型按表头「" + p.header() + "」判定";
            } else if (ai != null && FIELD_UNUSED.equalsIgnoreCase(ai)) {
                field = null;
                source = "AI";
                reason = "模型判定该列在模板里没有对应字段，已置为不使用";
            } else if (!p.candidates().isEmpty()) {
                field = p.candidates().get(0).field();
                source = "CODE";
                reason = ai == null
                        ? (p.header() == null ? "文件里该列没有表头，沿用模板默认"
                        : "模型未给该列结论，按字段名匹配取 " + field)
                        : "模型给的字段不在模板里（已拦下），回落到按字段名匹配的 " + field;
            } else {
                field = p.header() == null ? p.templateField() : null;
                source = "TEMPLATE";
                reason = p.header() == null ? "文件里该列没有表头，沿用模板默认" : "没有匹配到候选，该列不使用";
            }
            boolean used = field != null;
            out.add(new ColumnMap(p.col(), p.header(), field, labels.get(field), p.required(), used,
                    source, reason, ai, p.candidates().isEmpty() ? null : p.candidates().get(0).field(),
                    p.candidates(), p.sample()));
        }
        return out;
    }

    /** 模板字段全集（含 label），同时就是给模型的白名单 */
    private static Map<String, String> fieldLabels(ImportTemplate tpl) {
        Map<String, String> m = new LinkedHashMap<>();
        for (ImportTemplate.Column c : tpl.columns) {
            m.put(c.field(), c.label() == null ? c.field() : c.label());
        }
        return m;
    }

    /** One warning for each required field that no column is mapped to. */
    private List<String> warnUnmappedRequired(ImportTemplate tpl, List<ColumnMap> columns) {
        Map<String, String> mapped = new LinkedHashMap<>();
        for (ColumnMap c : columns) {
            if (c.used()) {
                mapped.put(c.field(), c.col());
            }
        }
        List<String> out = new ArrayList<>();
        for (ImportTemplate.Column c : tpl.columns) {
            if (c.required() && !mapped.containsKey(c.field())) {
                out.add("必填字段 " + c.field() + "（" + c.label() + "）没有任何列映射到它，"
                        + "直接用这份映射导入会报「不能为空」");
            }
        }
        return out;
    }

    /** 取前几行样例。列字母既是读的键也是返回的键，正好绕开"还不知道字段"这件事 */
    private Map<String, List<String>> sampleRows(byte[] xlsx, ImportTemplate tpl,
                                                 java.util.Set<String> cols) {
        Map<String, String> byLetter = new LinkedHashMap<>();
        for (String c : cols) {
            byLetter.put(c.toUpperCase(Locale.ROOT), c.toUpperCase(Locale.ROOT));
        }
        if (byLetter.isEmpty()) {
            return Map.of();
        }
        List<Map<String, String>> rows;
        try {
            rows = ExcelReader.read(xlsx, tpl.sheetIndex, tpl.headerRow, tpl.dataStartRow, byLetter);
        } catch (RuntimeException e) {
            return Map.of();
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String c : byLetter.keySet()) {
            out.put(c, new ArrayList<>());
        }
        for (int i = 0; i < Math.min(SAMPLE_ROWS, rows.size()); i++) {
            for (String c : byLetter.keySet()) {
                String v = rows.get(i).get(c);
                if (v != null && !v.isBlank()) {
                    out.get(c).add(v.length() > 40 ? v.substring(0, 40) + "…" : v);
                }
            }
        }
        return out;
    }

    // ==================================================================
    // 模型侧：提示词与解析
    // ==================================================================

    static final String PROMPT = """
            你是 PLM 系统里的导入列映射助手。用户消息是一份 Excel 的表头信息（JSON），
            你需要判断每一列对应系统里的哪个字段。

            规则：
            1. 只能从 fields 里给出的字段编码里选；需要表示"这一列不用"就写 "UNASSIGNED"。
               写出 fields 之外的字段会被系统拦截（那是幻觉，比不选更糟）。
            2. 一个字段最多被一列使用。已经确定被占的字段不要再分给别的列。
            3. 判断依据是表头文字 + 该列的样例值。样例值比表头更可信：
               表头写"编号"但样例是 "CLS-DEMO-01" 这种分类码，就该选分类字段而不是物料编码。
            4. 拿不准就选 UNASSIGNED，不要硬猜。必填字段（required=true）尽量安排上，
               但也不要用明显不对的列凑。
            5. 只输出 JSON，不要解释，不要 Markdown 代码块：
               {"mapping": {"A": "partNumber", "B": "name", "C": "UNASSIGNED"}}
            """;

    /**
     * Builds the model input: template fields plus header, samples and candidates for each column,
     * limited to {@code MAX_COLS_TO_MODEL}.
     */
    private String userMessage(ImportTemplate tpl, List<ColumnPlan> plans, Map<String, String> fields) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("templateCode", tpl.tplCode);
        ObjectNode f = root.putObject("fields");
        for (Map.Entry<String, String> e : fields.entrySet()) {
            f.put(e.getKey(), e.getValue());
        }
        List<ObjectNode> cols = new ArrayList<>();
        List<ColumnPlan> toModel = plans.size() > MAX_COLS_TO_MODEL
                ? plans.subList(0, MAX_COLS_TO_MODEL) : plans;
        for (ColumnPlan p : toModel) {
            ObjectNode n = objectMapper.createObjectNode();
            n.put("col", p.col());
            n.put("header", p.header() == null ? "" : p.header());
            n.put("required", p.required());
            n.set("sampleValues", objectMapper.valueToTree(p.sample()));
            n.set("candidatesByCode", objectMapper.valueToTree(
                    p.candidates().stream().map(Candidate::field).toList()));
            cols.add(n);
        }
        root.set("columns", objectMapper.valueToTree(cols));
        return root.toString();
    }

    /**
     * 解析模型输出。容忍三种常见噪声：Markdown 代码块、前后废话、mapping 直接写在根上。
     * 解析不出来 = 这一轮白跑，整份映射退回代码候选（不抛异常 —— 那是降级，不是错误）。
     */
    private void parseMapping(String answer, java.util.Set<String> allowed,
                              Map<String, String> out, List<String> blocked) {
        if (answer == null || answer.isBlank()) {
            return;
        }
        String s = answer.trim();
        if (s.startsWith("```")) {
            int a = s.indexOf('{');
            int b = s.lastIndexOf('}');
            if (a < 0 || b <= a) {
                return;
            }
            s = s.substring(a, b + 1);
        }
        int a = s.indexOf('{');
        int b = s.lastIndexOf('}');
        if (a < 0 || b <= a) {
            return;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(s.substring(a, b + 1));
        } catch (Exception e) {
            return;
        }
        JsonNode mapping = root.path("mapping");
        if (!mapping.isObject()) {
            mapping = root;
        }
        if (!mapping.isObject()) {
            return;
        }
        java.util.Iterator<Map.Entry<String, JsonNode>> it = mapping.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String v = e.getValue().isNull() ? "" : e.getValue().asText().trim();
            if (v.isEmpty() || FIELD_UNUSED.equalsIgnoreCase(v)) {
                out.put(e.getKey().toUpperCase(Locale.ROOT), FIELD_UNUSED);
                continue;
            }
            if (!allowed.contains(v)) {
                blocked.add("第 " + e.getKey() + " 列被模型映射到模板里不存在的字段「" + v + "」，已拦下");
                continue;
            }
            out.put(e.getKey().toUpperCase(Locale.ROOT), v);
        }
    }
}
