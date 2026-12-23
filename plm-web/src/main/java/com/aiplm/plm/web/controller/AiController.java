package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.autonomy.AutonomyService.AutonomyVO;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.draft.DraftService.DraftVO;
import com.aiplm.plm.core.ai.explain.AiExplainService;
import com.aiplm.plm.core.ai.fill.AiAttrFillService;
import com.aiplm.plm.core.ai.importmap.AiImportMapService;
import com.aiplm.plm.core.ai.mcp.ApiKeyService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.search.AiSearchService;
import com.aiplm.plm.core.ai.search.AiSearchService.AiSearchResult;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.ai.tool.AiToolRegistry.CallOutcome;
import com.aiplm.plm.core.dto.CapabilityVO;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PA · AI 基座的接口面（docs/21 §3.5）。
 *
 * <ul>
 *   <li>{@code GET  /status}   —— 前端据此决定 AI 入口显不显示（AI 总开关关了 = 入口消失，验收 1）</li>
 *   <li>{@code GET  /route}    —— 某密级的数据现在能发给哪个模型（不发起调用）</li>
 *   <li>{@code GET  /tools} + {@code POST /tools/call} —— 工具层（站内与将来 MCP 共用同一份）</li>
 *   <li>{@code POST /search}   —— 样板场景：一句话检索</li>
 *   <li>{@code GET/PUT /autonomy} —— 自治级别</li>
 *   <li>{@code POST /parts/fill-attributes} —— 样板：AI 属性填充（起草，不落库）</li>
 *   <li>{@code GET /drafts} + {@code POST /drafts/{id}/confirm|reject} —— 审阅队列与确认卡片（L2）</li>
 *   <li>{@code GET  /stats/operation-share} —— 人工操作占比（"减人"的度量）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {

    private static final String AI_CORE = "AI_CORE";

    private final CapabilityService capabilityService;
    private final LlmGateway gateway;
    private final AiToolRegistry toolRegistry;
    private final AiSearchService searchService;
    private final AutonomyService autonomyService;
    private final AuditService auditService;
    private final DraftService draftService;
    private final AiAttrFillService attrFillService;
    private final ApiKeyService apiKeyService;
    private final AiExplainService explainService;
    private final AiImportMapService importMapService;
    private final ObjectMapper objectMapper;

    public AiController(CapabilityService capabilityService, LlmGateway gateway, AiToolRegistry toolRegistry,
                        AiSearchService searchService, AutonomyService autonomyService,
                        AuditService auditService, DraftService draftService,
                        AiAttrFillService attrFillService, ApiKeyService apiKeyService,
                        AiExplainService explainService, AiImportMapService importMapService,
                        ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.gateway = gateway;
        this.toolRegistry = toolRegistry;
        this.searchService = searchService;
        this.autonomyService = autonomyService;
        this.auditService = auditService;
        this.draftService = draftService;
        this.attrFillService = attrFillService;
        this.apiKeyService = apiKeyService;
        this.explainService = explainService;
        this.importMapService = importMapService;
        this.objectMapper = objectMapper;
    }

    /**
     * AI 入口状态。{@code core.effective=false} 时前端隐藏全部 AI 入口；
     * {@code route.available=false} 表示入口在、但模型暂不可用（点了会得到降级提示）。
     */
    @GetMapping("/status")
    public R<Map<String, Object>> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("core", capState(AI_CORE));
        out.put("search", capState(AiSearchService.CAPABILITY));
        out.put("attrFill", capState(AiAttrFillService.CAPABILITY));
        out.put("mcp", capState("AI_MCP"));
        out.put("diffSummary", capState(AiExplainService.CAP_DIFF));
        out.put("whereUsedExplain", capState(AiExplainService.CAP_WHERE_USED));
        out.put("ecrDraft", capState("AI_ECR_DRAFT"));
        out.put("changeSummary", capState("AI_CHANGE_SUMMARY"));
        out.put("noticeCompose", capState("AI_NOTICE_COMPOSE"));
        out.put("impactExplain", capState("AI_IMPACT_EXPLAIN"));
        out.put("briefing", capState("AI_BRIEFING"));
        out.put("bomAnomaly", capState("AI_BOM_ANOMALY"));
        out.put("classifySuggest", capState("AI_CLASSIFY_SUGGEST"));
        out.put("docSecuritySuggest", capState("AI_DOC_SECURITY_SUGGEST"));
        out.put("importMap", capState(AiImportMapService.CAP));
        out.put("importTemplate", capState("AI_IMPORT_TEMPLATE"));
        out.put("roleSuggest", capState("AI_ROLE_SUGGEST"));
        out.put("integrationDiagnose", capState("AI_INTEGRATION_DIAGNOSE"));
        out.put("route", gateway.route(LlmGateway.LEVEL_INTERNAL));
        out.put("budget", gateway.budget());
        return R.ok(out);
    }

    @GetMapping("/route")
    public R<LlmGateway.Route> route(@RequestParam(defaultValue = LlmGateway.LEVEL_INTERNAL) String dataLevel) {
        return R.ok(gateway.route(dataLevel));
    }

    /** tools/list：按当前用户 ACL 裁剪、按名字排序 */
    @GetMapping("/tools")
    public R<List<Map<String, Object>>> tools() {
        capabilityService.requireEffective(AI_CORE);
        List<Map<String, Object>> out = toolRegistry.list(UserContext.get()).stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t.name());
            m.put("description", t.description());
            m.put("inputSchema", t.inputSchema());
            return m;
        }).toList();
        return R.ok(out);
    }

    /**
     * tools/call。返回形状对齐 MCP：{@code isError} + {@code structuredContent} + {@code content[].text}
     * （双通道，UC-AI-01 AC-5）。协议层错误（无此工具 / 参数不对 / 无权）走业务错误码而不是 isError。
     */
    @PostMapping("/tools/call")
    public R<Map<String, Object>> callTool(@RequestBody JsonNode body) {
        capabilityService.requireEffective(AI_CORE);
        String name = body.path("name").asText(null);
        JsonNode args = body.path("arguments");
        CallOutcome o = toolRegistry.call(name, args.isMissingNode() || args.isNull() ? null : args.toString(),
                new AiToolRegistry.CallContext(null, null, null, null, null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tool", o.tool());
        out.put("isError", o.result().isError());
        out.put("structuredContent", o.result().structured());
        out.put("content", List.of(Map.of("type", "text", "text", o.toModelContent(objectMapper))));
        out.put("durationMs", o.durationMs());
        return R.ok(out);
    }

    @PostMapping("/search")
    public R<AiSearchResult> search(@RequestBody Map<String, String> body) {
        return R.ok(searchService.search(body == null ? null : body.get("question")));
    }

    /**
     * 样板：BOM 导入列映射（L2 起草-确认）。
     *
     * <p>传一份客户自己的 Excel，AI 判断「哪一列是哪个字段」，产出一份<b>待确认草稿</b>；
     * 这一步<b>不导入、不落业务表</b>。人确认后才按映射跑校验、生成导入任务
     * （对同一份草稿 {@code POST /api/ai/drafts/{id}/confirm}）。
     */
    @PostMapping(value = "/imports/map", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<AiImportMapService.MapResult> mapImportColumns(
            @RequestParam(defaultValue = "DESIGN_BOM_STD") String tplCode,
            @RequestPart("file") MultipartFile file) throws IOException {
        return R.ok(importMapService.suggest(tplCode, file.getBytes(),
                file.getOriginalFilename() == null ? "import.xlsx" : file.getOriginalFilename()));
    }

    /** 样板：BOM 差异摘要。{@code computed} 是代码算出的差异（权威），{@code explanation} 是 AI 的摘要 */
    @PostMapping("/bom/diff-summary")
    public R<AiExplainService.ExplainResult> diffSummary(@RequestBody Map<String, String> body) {
        return R.ok(explainService.diffSummary(idOf(body), body.get("partNumber"), body.get("fromRevision"),
                body.get("toRevision"), body.get("viewCode")));
    }

    /** 样板：反查影响解释。{@code computed} 是闭包表算出的反查结果（权威） */
    @PostMapping("/bom/where-used-explain")
    public R<AiExplainService.ExplainResult> whereUsedExplain(@RequestBody Map<String, String> body) {
        return R.ok(explainService.whereUsedExplain(idOf(body), body.get("partNumber")));
    }

    /** partId 以字符串收（前端雪花 ID 恒为字符串，docs/20 坑 11），空则返回 null 走 partNumber */
    private static Long idOf(Map<String, String> body) {
        String v = body == null ? null : body.get("partId");
        return v == null || v.isBlank() ? null : Long.valueOf(v.trim());
    }

    @PostMapping("/parts/fill-attributes")
    public R<AiAttrFillService.FillResult> fillAttributes(@RequestBody Map<String, String> body) {
        return R.ok(attrFillService.fill(body == null ? null : body.get("partNumber"),
                body == null ? null : body.get("text")));
    }

    /** 从文件抽属性（图纸 PDF 文字层 / 规格书文本）。fileId 按文本收（雪花 ID，docs/20 坑 11） */
    @PostMapping("/parts/fill-attributes-from-file")
    public R<AiAttrFillService.FillResult> fillAttributesFromFile(@RequestBody Map<String, String> body) {
        String fid = body == null ? null : body.get("fileId");
        return R.ok(attrFillService.fillFromFile(body == null ? null : body.get("partNumber"),
                fid == null || fid.isBlank() ? null : Long.valueOf(fid.trim())));
    }

    /**
     * 审阅队列。不受 AI 能力开关约束：能力关了，已生成的草稿也得能处理完 ——
     * 否则队列里会留下永远点不动的卡片（V1_16 注释）。
     */
    @GetMapping("/drafts")
    public R<List<DraftVO>> drafts(@RequestParam(required = false) String status,
                                   @RequestParam(defaultValue = "50") int limit) {
        return R.ok(draftService.queue(status, limit));
    }

    @GetMapping("/drafts/{id}")
    public R<DraftVO> draft(@PathVariable Long id) {
        return R.ok(draftService.get(id));
    }

    /** 确认并执行。body 可带 {@code payload}（人改过的参数）；不带 = 按 AI 起草的原样执行 */
    @PostMapping("/drafts/{id}/confirm")
    public R<DraftVO> confirmDraft(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        JsonNode edited = body == null ? null : body.get("payload");
        return R.ok(draftService.confirm(id, edited));
    }

    @PostMapping("/drafts/{id}/reject")
    public R<DraftVO> rejectDraft(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        return R.ok(draftService.reject(id, body == null ? null : body.path("reason").asText(null)));
    }

    /** L3：撤销一次 AI 直接执行（必填理由；执行后又被人改过则拒绝） */
    @PostMapping("/drafts/{id}/undo")
    public R<DraftVO> undoDraft(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        return R.ok(draftService.undo(id, body == null ? null : body.path("reason").asText(null)));
    }

    /** L3 抽检复核：{@code pass=false} 即自动撤销并计入撤销率（必填意见） */
    @PostMapping("/drafts/{id}/review")
    public R<DraftVO> reviewDraft(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        boolean pass = body != null && body.path("pass").asBoolean(false);
        return R.ok(draftService.review(id, pass, body == null ? null : body.path("comment").asText(null)));
    }

    /**
     * 签发 API Key（PLM-MCP 用）。要 SYS 域 MANAGE_PERM。<b>明文 token 只在这一次响应里出现</b>，之后查不到。
     * body：{@code keyName}（必填）、{@code userId}（以谁的身份运行，必填）、{@code expiresInDays}、
     * {@code scopes}（工具白名单，逗号分隔；空 = 完全按该用户权限）、{@code purpose}
     */
    @PostMapping("/keys")
    public R<ApiKeyService.IssuedKey> issueKey(@RequestBody JsonNode body) {
        return R.ok(apiKeyService.issue(body.path("keyName").asText(null),
                body.hasNonNull("userId") ? Long.valueOf(body.path("userId").asText()) : null,
                body.hasNonNull("expiresInDays") ? body.path("expiresInDays").asInt() : null,
                body.path("scopes").asText(null), body.path("purpose").asText(null),
                intOrNull(body, "ratePerMinute"), intOrNull(body, "dailyQuota")));
    }

    /** Changes rate limit and daily quota of a key; a missing or null value removes the limit. */
    @PutMapping("/keys/{id}/limits")
    public R<Void> updateKeyLimits(@PathVariable Long id, @RequestBody JsonNode body) {
        apiKeyService.updateLimits(id, intOrNull(body, "ratePerMinute"), intOrNull(body, "dailyQuota"));
        return R.ok();
    }

    private static Integer intOrNull(JsonNode body, String field) {
        return body.hasNonNull(field) ? body.path(field).asInt() : null;
    }

    @GetMapping("/keys/users")
    public R<List<ApiKeyService.UserOption>> keyUserOptions() {
        return R.ok(apiKeyService.userOptions());
    }

    @GetMapping("/keys")
    public R<List<ApiKeyService.KeyView>> keys() {
        return R.ok(apiKeyService.list());
    }

    @PostMapping("/keys/{id}/revoke")
    public R<Void> revokeKey(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        apiKeyService.revoke(id, body == null ? null : body.path("reason").asText(null));
        return R.ok();
    }

    @GetMapping("/autonomy")
    public R<List<AutonomyVO>> autonomy() {
        return R.ok(autonomyService.list());
    }

    @PutMapping("/autonomy/{opCode}")
    public R<AutonomyVO> setAutonomy(@PathVariable String opCode, @RequestBody JsonNode body) {
        JsonNode lv = body.path("level");
        if (!lv.isInt()) {
            return R.fail(com.aiplm.plm.common.exception.ErrorCode.PARAM_INVALID.getCode(), "level 必须是 0~4 的整数");
        }
        return R.ok(autonomyService.setLevel(opCode, lv.asInt(), body.path("reason").asText(null)));
    }

    @GetMapping("/stats/operation-share")
    public R<List<AuditService.OperationShare>> operationShare(@RequestParam(defaultValue = "7") int days) {
        return R.ok(auditService.operationShare(days));
    }

    private Map<String, Object> capState(String code) {
        CapabilityVO c = capabilityService.get(code);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("effective", Boolean.TRUE.equals(c.effectiveEnabled()));
        m.put("enabled", c.enabled());
        m.put("blockedReason", c.blockedReason());
        return m;
    }
}
