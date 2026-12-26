package com.aiplm.plm.core.ai.docsec;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.suggest.SuggestionService;
import com.aiplm.plm.core.dto.SecurityLevelVO;
import com.aiplm.plm.core.mapper.DocSuggestMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.DocSecurityService;
import com.aiplm.plm.core.service.DocService;
import com.aiplm.plm.core.service.FileTextService;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * 密级与发放范围建议（docs/21 §3.4「密级与水印 / 受控发放：AI 建议密级与发放范围，文档管理员确认」）。L1。
 *
 * <ul>
 *   <li><b>密级</b>：代码给证据（关联同一批物料的其它文档用什么密级、同文件夹里最常见的密级），
 *       AI 读标题、编号、关联件与正文开头判断（只能从已登记的密级里选）。候选按「AI 判断 + 证据一致」合并排序。
 *       采纳 = 文档管理员按选中的密级设置（走密级服务：降密要理由、审计记人）。</li>
 *   <li><b>发放对象</b>：只由代码从历史发放统计（发过同件文档 / 同类文档的对象），<b>AI 不提新对象</b> ——
 *       发给谁是责任问题，凭空多出一个对象比漏一个更糟。采纳 = 填进发放单，不直接发。</li>
 * </ul>
 * 密级变更是签字位（docs/21 §3.6），这里止于 L1：AI 只建议，改不改、改成什么是人的决定。
 */
@Service
public class AiDocSuggestService {

    public static final String CAP = "AI_DOC_SECURITY_SUGGEST";
    public static final String OP = "DOC_SECURITY_SUGGEST";
    public static final String PV = "ai-doc-security@1";
    public static final String KIND_LEVEL = "LEVEL";
    public static final String KIND_GRANTEE = "GRANTEE";

    private static final int TEXT_CHARS = 1500;
    /** 编码段放宽到字母数字：模型编的「TOPSECRET2」这类也要被认出来、记进 blocked，而不是悄悄解析失败 */
    private static final Pattern LEVEL_LINE = Pattern.compile("^[\\s\\-*·•]*([A-Za-z][A-Za-z0-9_]{1,39})\\s*[：:]\\s*(.+)$");

    static final String PROMPT = """
            你是 PLM 系统里的文档定密助手。用户消息里是一份文档的信息（编号、标题、类型、关联物料、正文开头）、
            可选的密级清单，以及系统统计的参考证据（关联同一批物料的其它文档的密级、同文件夹的常见密级）。
            请判断这份文档最合适的密级，只输出一行：
            密级编码：一句话理由（说出依据：标题 / 正文里的什么内容，或与哪些参考证据一致 / 不一致）
            规则：密级编码只能照抄清单里的；正文里出现「机密 / 秘密 / 绝密 / 涉密 / 军品 / 保密」等字样要重点考虑；
            看不出敏感内容时以参考证据为准，不要无依据地定高密级；不要输出别的内容。
            """;

    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final DocService docService;
    private final DocSecurityService securityService;
    private final FileTextService fileTextService;
    private final DocSuggestMapper mapper;
    private final AiConversationRunner runner;
    private final SuggestionService suggestionService;
    private final ObjectMapper objectMapper;

    public AiDocSuggestService(CapabilityService capabilityService, AclService aclService, DocService docService,
                               DocSecurityService securityService, FileTextService fileTextService,
                               DocSuggestMapper mapper, AiConversationRunner runner,
                               SuggestionService suggestionService, ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.aclService = aclService;
        this.docService = docService;
        this.securityService = securityService;
        this.fileTextService = fileTextService;
        this.mapper = mapper;
        this.runner = runner;
        this.suggestionService = suggestionService;
        this.objectMapper = objectMapper;
    }

    public record Result(String suggestionId, String docId, String docNumber, String currentLevel,
                         List<Map<String, Object>> candidates, List<String> evidence, boolean textRead,
                         boolean degraded, String degradeReason, List<String> blocked, String modelRef,
                         String promptVersion) {
    }

    // ==================================================================
    // 密级
    // ==================================================================

    /**
     * Suggests a security level for a document from the levels of related documents, its folder and
     * its content. The candidates and their evidence are collected in code.
     */
    public Result suggestLevel(Long docId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.READ);
        suggestionService.requireSuggestLevel(OP);
        DocService.DocDetailVO d = docService.detail(docId);
        DocService.DocVO h = d.header();
        long tenantId = TenantContext.get();
        Map<String, SecurityLevelVO> levels = new LinkedHashMap<>();
        securityService.levels().stream().filter(SecurityLevelVO::enabled).forEach(l -> levels.put(l.levelCode(), l));

        // ---- 代码：证据 ----
        Set<Long> partIds = new LinkedHashSet<>();
        List<String> partNames = new ArrayList<>();
        for (DocService.LinkVO l : d.links()) {
            if (l.partId() != null && partIds.add(l.partId())) {
                partNames.add(l.partNumber() + " " + l.partName());
            }
        }
        List<String> evidence = new ArrayList<>();
        Map<String, Integer> peerCount = new LinkedHashMap<>();
        List<String> peerDocs = new ArrayList<>();
        if (!partIds.isEmpty()) {
            for (Map<String, Object> r : mapper.peerLevels(tenantId, docId, partIds)) {
                peerCount.merge(String.valueOf(r.get("level")), 1, Integer::sum);
                if (peerDocs.size() < 3) {
                    peerDocs.add(r.get("docNumber") + "=" + r.get("level"));
                }
            }
        }
        String peerTop = top(peerCount, levels, true);
        if (peerTop != null) {
            evidence.add("关联同一批物料的其它 " + peerCount.values().stream().mapToInt(Integer::intValue).sum()
                    + " 份文档里最高密级为 " + peerTop + "（" + String.join("、", peerDocs) + "）");
        }
        Map<String, Integer> folderCount = new LinkedHashMap<>();
        if (h.folderId() != null) {
            for (Map<String, Object> r : mapper.folderLevels(tenantId, h.folderId(), docId)) {
                folderCount.put(String.valueOf(r.get("level")), ((Number) r.get("cnt")).intValue());
            }
        }
        String folderTop = top(folderCount, levels, false);
        if (folderTop != null) {
            evidence.add("同文件夹「" + h.folderName() + "」里最常见的密级为 " + folderTop + "（" + folderCount + "）");
        }

        // ---- 正文开头（PDF 文字层 / 文本文件；读不到就只看标题） ----
        String text = null;
        if (h.fileId() != null) {
            try {
                FileTextService.Extracted ex = fileTextService.extract(h.fileId());
                if (ex.hasText()) {
                    text = FileTextService.focus(ex.text(), TEXT_CHARS);
                }
            } catch (BizException ignore) {
                // 文件读不了（权限 / 格式）不影响建议：只是少一份依据
            }
        }

        // ---- AI ----
        String sessionId = UUID.randomUUID().toString();
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("docNumber", h.docNumber());
        msg.put("title", h.name());
        msg.put("type", h.typeName());
        msg.put("linkedParts", partNames);
        msg.put("text", text);
        List<Map<String, Object>> lv = new ArrayList<>();
        levels.values().forEach(l -> lv.add(Map.of("code", l.levelCode(), "name", l.name(), "rank", l.rank())));
        msg.put("levels", lv);
        msg.put("evidence", evidence);
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(PROMPT, json(msg), List.of(),
                sessionId, PV, text, LlmGateway.LEVEL_INTERNAL, 1, 2000));
        String aiCode = null;
        String aiReason = null;
        List<String> blocked = new ArrayList<>();
        if (o.degradeReason() == null && StringUtils.hasText(o.answer())) {
            String[] parsed = parseLevel(o.answer(), levels, blocked);
            if (parsed != null) {
                aiCode = parsed[0];
                aiReason = parsed[1];
            }
        }

        // ---- 合并：AI 判断排前；与证据一致的标出来 ----
        Map<String, Map<String, Object>> cands = new LinkedHashMap<>();
        if (aiCode != null) {
            cand(cands, levels.get(aiCode), "AI", "AI：" + aiReason);
        }
        if (peerTop != null) {
            cand(cands, levels.get(peerTop), "SAME_PART_DOCS", "与关联同一批物料的其它文档一致");
        }
        if (folderTop != null) {
            cand(cands, levels.get(folderTop), "FOLDER", "与同文件夹最常见的密级一致");
        }
        List<Map<String, Object>> list = new ArrayList<>(cands.values());
        SuggestionService.SuggestionVO s = suggestionService.record(OP, AclTargets.DOC, docId,
                h.docNumber() + " " + h.name(), list, o.modelRef(), PV, sessionId);
        boolean degraded = o.degradeReason() != null;
        return new Result(s.id(), String.valueOf(docId), h.docNumber(), h.securityLevelCode(), list, evidence,
                text != null, degraded, degraded ? o.degradeReason() + "。候选只来自系统统计的证据" : null, blocked,
                o.modelRef(), PV);
    }

    // ==================================================================
    // 发放对象（只由代码统计，AI 不提新对象）
    // ==================================================================

    /** Suggests recipients based on who received similar documents before. No model is involved. */
    public Result suggestGrantees(Long docId) {
        capabilityService.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.READ);
        suggestionService.requireSuggestLevel(OP);
        DocService.DocDetailVO d = docService.detail(docId);
        Set<Long> partIds = new LinkedHashSet<>();
        d.links().forEach(l -> {
            if (l.partId() != null) {
                partIds.add(l.partId());
            }
        });
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> r : mapper.pastGrantees(TenantContext.get(), docId, d.header().typeId(), partIds, 8)) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("kind", KIND_GRANTEE);
            c.put("granteeType", r.get("granteeType"));
            c.put("granteeId", r.get("granteeId") == null ? null : String.valueOf(r.get("granteeId")));
            c.put("granteeName", r.get("granteeName"));
            int same = ((Number) r.get("samePart")).intValue();
            int times = ((Number) r.get("times")).intValue();
            c.put("times", times);
            c.put("samePart", same);
            c.put("sources", List.of("CODE"));
            c.put("reason", (same > 0 ? "发过关联同一批物料的文档 " + same + " 次" : "发过同类型文档")
                    + "，共 " + times + " 次（如 " + r.get("docs") + "）");
            list.add(c);
        }
        SuggestionService.SuggestionVO s = suggestionService.record(OP, AclTargets.DOC, docId,
                d.header().docNumber() + " 发放对象", list, null, PV, null);
        return new Result(s.id(), String.valueOf(docId), d.header().docNumber(), d.header().securityLevelCode(), list,
                List.of(), false, false, null, List.of(), null, PV);
    }

    // ==================================================================

    /**
     * 从模型输出里认出它定的密级。真实模型不总按「编码：理由」写 —— 会加粗（**SECRET**）、写成「密级编码：SECRET」、
     * 或直接写中文名「机密」（2026-10-21 评测 5 题全部解析失败抓到）。按行依次试：
     * 已登记的编码（不分大小写、作为独立词）→ 已登记的中文名 → 形如编码却不在清单里的（记进 blocked）。
     *
     * @return {编码, 理由}；一行都认不出返回 null
     */
    static String[] parseLevel(String answer, Map<String, SecurityLevelVO> levels, List<String> blocked) {
        for (String raw : answer.split("\\R")) {
            String line = raw.replaceAll("[*`#>]", "").strip();
            if (line.isEmpty()) {
                continue;
            }
            // 一行里提到多个密级时取最先出现的那个（"SECRET，不是 CONFIDENTIAL" 定的是 SECRET）
            String best = null;
            int bestAt = Integer.MAX_VALUE;
            int bestEnd = 0;
            for (SecurityLevelVO l : levels.values()) {
                Matcher m = Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(l.levelCode()) + "(?![A-Za-z0-9_])").matcher(line);
                if (m.find() && m.start() < bestAt) {
                    best = l.levelCode();
                    bestAt = m.start();
                    bestEnd = m.end();
                }
            }
            if (best != null) {
                return new String[]{best, reasonOf(line, bestEnd)};
            }
            // 中文名（公开 / 内部 / 秘密 / 机密）：同样取最先出现的。只看这一行 —— 判定行在前、理由行在后，
            // 理由里常有"内部工艺文件"这类字样，跨行找会把理由当成结论
            for (SecurityLevelVO l : levels.values()) {
                int at = l.name() == null || l.name().isEmpty() ? -1 : line.indexOf(l.name());
                if (at >= 0 && at < bestAt) {
                    best = l.levelCode();
                    bestAt = at;
                    bestEnd = at + l.name().length();
                }
            }
            if (best != null) {
                return new String[]{best, reasonOf(line, bestEnd)};
            }
            Matcher m = LEVEL_LINE.matcher(line);
            if (m.matches()) {
                blocked.add(m.group(1));
                return null;
            }
        }
        return null;
    }

    private static String reasonOf(String line, int from) {
        String r = line.substring(Math.min(from, line.length())).replaceFirst("^[\\s）)]*[：:，,]?\\s*", "").strip();
        return r.isEmpty() ? line : r;
    }

    /** Adds a candidate level, or appends another source and reason to an existing one. */
    private static void cand(Map<String, Map<String, Object>> cands, SecurityLevelVO l, String source, String reason) {
        Map<String, Object> c = cands.get(l.levelCode());
        if (c == null) {
            c = new LinkedHashMap<>();
            c.put("kind", KIND_LEVEL);
            c.put("levelCode", l.levelCode());
            c.put("levelName", l.name());
            c.put("sources", new ArrayList<String>());
            c.put("reason", reason);
            cands.put(l.levelCode(), c);
        } else {
            c.put("reason", c.get("reason") + "；" + reason);
        }
        @SuppressWarnings("unchecked")
        List<String> src = (List<String>) c.get("sources");
        src.add(source);
    }

    /** 最高密级（peer）或出现最多的（folder）；只认已登记且启用的密级 */
    private static String top(Map<String, Integer> count, Map<String, SecurityLevelVO> levels, boolean highest) {
        String best = null;
        for (Map.Entry<String, Integer> e : count.entrySet()) {
            SecurityLevelVO l = levels.get(e.getKey());
            if (l == null) {
                continue;
            }
            if (best == null) {
                best = e.getKey();
            } else if (highest ? l.rank() > levels.get(best).rank() : e.getValue() > count.get(best)) {
                best = e.getKey();
            }
        }
        return best;
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
