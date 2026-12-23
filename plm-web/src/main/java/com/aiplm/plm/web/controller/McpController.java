package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.mcp.ApiKeyService;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * PLM-MCP 对外端点（docs/21 §3.2 / §3.5，docs/07 UC-AI-01/02，docs/03 §3.2~3.5）。
 *
 * <p>单路由、无会话的 JSON-RPC 2.0（MCP Streamable HTTP 的最小子集）：一个 POST 一条请求，
 * 只实现 {@code initialize} / {@code ping} / {@code tools/list} / {@code tools/call}；
 * 批量请求拒绝（"answering half of one is worse"）；notification 回 202 空响应。
 *
 * <p><b>与站内 AI 共用同一个 {@link AiToolRegistry}</b>，不维护第二套工具：
 * ACL 裁剪、调用时二次校验、审计（带 api_key_id）全部复用。
 *
 * <p>错误二分法（docs/03 §3.2）：
 * <ul>
 *   <li>请求本身的缺陷（无此工具 / 参数不对 / 无权 / 协议错误）→ JSON-RPC error；</li>
 *   <li>工具跑了但答不了（查无此物…）→ 正常 result + {@code isError:true}，让 agent 能说"没有这个件"。</li>
 * </ul>
 * 鉴权失败回 <b>HTTP 401</b>（请求没到协议层，MCP 客户端读的是状态码）；能力关闭回 403。
 * 内部异常只进日志，绝不把堆栈回给 agent（它会原样读给用户听）。
 *
 * <p>没有引 MCP Java SDK：协议面只有四个方法，手写不到两百行；为它改父 pom（所有人重新拉依赖）不划算。
 * 协议常量集中在本类，版本协商见 {@link #SUPPORTED_VERSIONS}。
 */
@Slf4j
@RestController
public class McpController {

    public static final String CAPABILITY = "AI_MCP";

    /** 新的在前。客户端报的版本在表里就照它答，不在就答最新的，由客户端决定是否继续 */
    static final List<String> SUPPORTED_VERSIONS = List.of("2025-06-18", "2025-03-26", "2024-11-05");

    static final int PARSE_ERROR = -32700;
    static final int INVALID_REQUEST = -32600;
    static final int METHOD_NOT_FOUND = -32601;
    static final int INVALID_PARAMS = -32602;
    static final int INTERNAL_ERROR = -32603;
    /** 实现自定义段：调用者无权（ACL 或 Key 的 scopes 白名单） */
    static final int FORBIDDEN = -32001;
    /** 实现自定义段：Key 无效 / 过期 / 被吊销。放在自定义段是因为 JSON-RPC 保留段没有"未授权" */
    static final int UNAUTHORIZED = -32002;
    static final int RATE_LIMITED = -32003;

    private final ApiKeyService apiKeyService;
    private final CapabilityService capabilityService;
    private final AiToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;

    public McpController(ApiKeyService apiKeyService, CapabilityService capabilityService,
                         AiToolRegistry toolRegistry, ObjectMapper objectMapper) {
        this.apiKeyService = apiKeyService;
        this.capabilityService = capabilityService;
        this.toolRegistry = toolRegistry;
        this.objectMapper = objectMapper;
    }

    @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> handle(@RequestBody(required = false) String body, HttpServletRequest request) {
        // ---- 鉴权：Key 决定"哪个租户里的哪个人"。失败一律 401，原因只进日志 ----
        String auth = request.getHeader("Authorization");
        String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7).trim() : null;
        StringBuilder why = new StringBuilder();
        ApiKeyService.Principal p = apiKeyService.authenticate(token, request.getRemoteAddr(), why);
        if (p == null) {
            log.warn("PLM-MCP 鉴权失败 ip={}：{}", request.getRemoteAddr(), why);
            // ★ 鉴权失败也要回 JSON-RPC 信封：MCP 客户端按协议解包，
            //   拿到一个既没有 jsonrpc 也没有 id 的 {\"error\":\"unauthorized\"} 时，
            //   大多数客户端的表现是"工具调用超时/连接断开"，而不是"Key 不对" ——
            //   用户看到的现象与真实原因无关，排查只能靠翻服务端日志。
            //   id 尽力从请求体里取：解析不出来才用 null（此时客户端本就对不上号）。
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                    .body(json(error(bestEffortId(body), UNAUTHORIZED, "鉴权失败：API Key 无效、已过期或已吊销")));
        }
        ApiKeyService.LimitDecision limit = apiKeyService.consume(p);
        if (!limit.allowed()) {
            log.warn("PLM-MCP 拒绝调用 keyId={}：{}", p.keyId(), limit.reason());
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).contentType(MediaType.APPLICATION_JSON)
                    .header("Retry-After", String.valueOf(limit.retryAfterSeconds()))
                    .body(json(error(bestEffortId(body), RATE_LIMITED, limit.reason())));
        }
        // JwtAuthFilter 对 /mcp 放行且只设了默认租户；这里按 Key 覆盖，请求结束时由过滤器的 finally 清理
        TenantContext.set(p.tenantId());
        UserContext.set(p.userId());

        if (!capabilityService.isEffective(CAPABILITY)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                    .body(json(objectMapper.createObjectNode().put("error", "PLM-MCP 未启用（能力 AI_MCP 或 AI 总开关已关闭）")));
        }

        JsonNode req;
        try {
            req = body == null || body.isBlank() ? null : objectMapper.readTree(body);
        } catch (Exception e) {
            return ok(error(null, PARSE_ERROR, "请求体不是合法 JSON"));
        }
        if (req != null && req.isArray()) {
            return ok(error(null, INVALID_REQUEST, "不支持批量请求，请逐条发送"));
        }
        if (req == null || !req.isObject() || !"2.0".equals(req.path("jsonrpc").asText())
                || !req.path("method").isTextual()) {
            return ok(error(req == null ? null : req.get("id"), INVALID_REQUEST, "不是合法的 JSON-RPC 2.0 请求"));
        }
        JsonNode id = req.get("id");
        String method = req.path("method").asText();
        if (id == null || id.isNull()) {
            // notification：不回内容（MCP 的 notifications/initialized 等）
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }

        try {
            JsonNode params = req.path("params");
            ObjectNode result = switch (method) {
                case "initialize" -> initialize(params);
                case "ping" -> objectMapper.createObjectNode();
                case "tools/list" -> toolsList(p);
                case "tools/call" -> toolsCall(p, params);
                default -> throw new RpcError(METHOD_NOT_FOUND, "不支持的方法：" + method);
            };
            ObjectNode resp = objectMapper.createObjectNode();
            resp.put("jsonrpc", "2.0");
            resp.set("id", id);
            resp.set("result", result);
            return ok(resp);
        } catch (RpcError e) {
            return ok(error(id, e.code, e.getMessage()));
        } catch (BizException e) {
            return ok(error(id, mapBizCode(e.getCode()), e.getMessage()));
        } catch (RuntimeException e) {
            log.error("PLM-MCP 内部异常 key={} method={}", p.keyId(), method, e);
            return ok(error(id, INTERNAL_ERROR, "服务端内部错误（已记录日志）"));
        }
    }

    // ------------------------------------------------------------------

    private ObjectNode initialize(JsonNode params) {
        String asked = params.path("protocolVersion").asText(null);
        String version = asked != null && SUPPORTED_VERSIONS.contains(asked) ? asked : SUPPORTED_VERSIONS.get(0);
        ObjectNode r = objectMapper.createObjectNode();
        r.put("protocolVersion", version);
        r.putObject("capabilities").putObject("tools").put("listChanged", false);
        ObjectNode info = r.putObject("serverInfo");
        info.put("name", "AI_PLM");
        info.put("version", "PA");
        r.put("instructions", "AI_PLM（离散制造 PLM）的工具。物料编码需完整精确匹配，不确定时先用 search_parts；"
                + "draft_part_attributes 只产出待人确认的草稿，不直接修改数据。");
        return r;
    }

    private ObjectNode toolsList(ApiKeyService.Principal p) {
        ArrayNode arr = objectMapper.createArrayNode();
        for (AiTool t : visibleTools(p)) {
            ObjectNode n = arr.addObject();
            n.put("name", t.name());
            n.put("description", t.description());
            n.set("inputSchema", objectMapper.valueToTree(t.inputSchema()));
        }
        ObjectNode r = objectMapper.createObjectNode();
        r.set("tools", arr);
        return r;
    }

    /**
     * Handles {@code tools/call}. The key's scope list is checked first, then the permissions of the
     * user behind the key.
     */
    private ObjectNode toolsCall(ApiKeyService.Principal p, JsonNode params) {
        String name = params.path("name").asText(null);
        if (name == null) {
            throw new RpcError(INVALID_PARAMS, "tools/call 缺少 name");
        }
        // Key 的 scopes 白名单：不在白名单里的工具，与"没有权限"同一结果
        if (!p.scopes().isEmpty() && !p.scopes().contains(name)) {
            throw new RpcError(FORBIDDEN, "该 Key 不允许调用工具 " + name);
        }
        JsonNode args = params.get("arguments");
        AiToolRegistry.CallOutcome o = toolRegistry.call(name,
                args == null || args.isNull() ? null : args.toString(),
                new AiToolRegistry.CallContext("mcp-" + UUID.randomUUID(), "EXTERNAL_MCP", null, p.keyId(), null));
        ObjectNode r = objectMapper.createObjectNode();
        ArrayNode content = r.putArray("content");
        content.addObject().put("type", "text").put("text", o.toModelContent(objectMapper));
        if (o.result().structured() != null) {
            r.set("structuredContent", objectMapper.valueToTree(o.result().structured()));
        }
        r.put("isError", o.result().isError());
        return r;
    }

    /** 从原始请求体里尽力取 id（鉴权失败时也要能回一条对得上号的信封） */
    private JsonNode bestEffortId(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            JsonNode n = objectMapper.readTree(body);
            return n != null && n.isObject() ? n.get("id") : null;
        } catch (Exception e) {
            return null;
        }
    }

    private List<AiTool> visibleTools(ApiKeyService.Principal p) {
        List<AiTool> all = toolRegistry.list(p.userId());
        return p.scopes().isEmpty() ? all : all.stream().filter(t -> p.scopes().contains(t.name())).toList();
    }

    private static int mapBizCode(int code) {
        if (code == ErrorCode.AI_TOOL_NOT_FOUND.getCode()) {
            return METHOD_NOT_FOUND;       // UC-AI-01 AC-2
        }
        if (code == ErrorCode.AI_TOOL_ARGS_INVALID.getCode()) {
            return INVALID_PARAMS;         // UC-AI-01 AC-3
        }
        if (code == ErrorCode.ACL_DENIED.getCode() || code == ErrorCode.FORBIDDEN.getCode()) {
            return FORBIDDEN;              // UC-AI-02 AC-4
        }
        return INTERNAL_ERROR;
    }

    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode resp = objectMapper.createObjectNode();
        resp.put("jsonrpc", "2.0");
        if (id == null) {
            resp.putNull("id");
        } else {
            resp.set("id", id);
        }
        ObjectNode e = resp.putObject("error");
        e.put("code", code);
        e.put("message", message);
        return resp;
    }

    private ResponseEntity<String> ok(ObjectNode body) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(json(body));
    }

    private String json(ObjectNode n) {
        try {
            return objectMapper.writeValueAsString(n);
        } catch (Exception e) {
            return "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32603,\"message\":\"序列化失败\"}}";
        }
    }

    /** 协议层错误（带 JSON-RPC 错误码） */
    private static final class RpcError extends RuntimeException {
        final int code;

        RpcError(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
