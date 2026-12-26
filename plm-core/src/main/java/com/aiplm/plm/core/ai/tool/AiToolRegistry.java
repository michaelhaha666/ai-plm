package com.aiplm.plm.core.ai.tool;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 工具注册表：站内 AI 与 PLM-MCP 对外端点共用的唯一一份工具清单（docs/21 §3.2）。
 *
 * <p><b>两层防护</b>（UC-AI-02 AC-4）：
 * <ol>
 *   <li>{@link #list} 按调用者 ACL 裁剪 —— 够不到的工具不告诉模型；</li>
 *   <li>{@link #call} 调用时再判一次 —— 模型（或外部调用方）直接构造调用也过不去。</li>
 * </ol>
 * 两层缺一不可：只有第 1 层，绕过列表直接调就能越权；只有第 2 层，模型会反复尝试调用它看得见但用不了的工具。
 *
 * <p><b>顺序稳定</b>：按工具名排序（UC-AI-01 AC-6）。顺序一变，模型侧的 prompt 缓存全部失效。
 *
 * <p><b>每次调用都留痕</b>（AI-D8）：actor=AI、ai_mode=READ，带会话号、模型、提示词版本。
 * 被 ACL 拒绝的尝试同样记录（安全事件比成功调用更需要追溯）。
 */
@Slf4j
@Component
public class AiToolRegistry {

    public static final String AUDIT_ACTION = "AI_TOOL_CALL";

    /** 回给模型的单个工具结果上限（字符）。超出截断并明说"已截断"，而不是悄悄丢 */
    private static final int MAX_RESULT_CHARS = 12_000;

    private final Map<String, AiTool> tools;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiToolRegistry(Collection<AiTool> beans, AclService aclService,
                          AuditService auditService, ObjectMapper objectMapper) {
        Map<String, AiTool> m = new TreeMap<>();
        for (AiTool t : beans) {
            AiTool prev = m.put(t.name(), t);
            if (prev != null) {
                // 同名工具 = 模型调用时不知道落到哪一个。启动即失败，而不是运行时随机命中
                throw new IllegalStateException("AI 工具重名：" + t.name() + "（"
                        + prev.getClass().getSimpleName() + " / " + t.getClass().getSimpleName() + "）");
            }
        }
        this.tools = m;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        log.info("AI 工具注册表：{} 个工具 {}", m.size(), m.keySet());
    }

    /** 全部已注册工具名（不按权限裁剪；只用于校验 Key 的 scopes 白名单这类配置） */
    public java.util.Set<String> allNames() {
        return java.util.Collections.unmodifiableSet(tools.keySet());
    }

    /** 调用者可见的工具（按名字排序，顺序稳定） */
    public List<AiTool> list(long userId) {
        List<AiTool> out = new ArrayList<>();
        for (AiTool t : tools.values()) {
            if (aclService.can(userId, t.aclTarget(), 0L, t.requiredPerm())) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * 调用上下文：同一轮对话共用一个会话号；站内调用 apiKeyId 为 null；
     * {@code sourceText} 是本轮 AI 依据的原文（属性抽取之类场景），供起草类工具标注出处，可为 null
     */
    public record CallContext(String aiSessionId, String modelRef, String promptVersion, Long apiKeyId,
                              String sourceText) {
    }

    /** 一次调用的完整记录：给编排层做证据收集，给前端做"AI 做了什么"的展示 */
    public record CallOutcome(String tool, JsonNode args, ToolResult result, long durationMs) {

        /** 回给模型的内容：摘要 + 结构化 JSON（双通道合一，模型两样都需要） */
        public String toModelContent(ObjectMapper om) {
            String json;
            try {
                json = result.structured() == null ? "" : om.writeValueAsString(result.structured());
            } catch (Exception e) {
                json = "";
            }
            String s = (result.isError() ? "[工具返回错误] " : "") + nz(result.text())
                    + (json.isEmpty() ? "" : "\n" + json);
            if (s.length() > MAX_RESULT_CHARS) {
                s = s.substring(0, MAX_RESULT_CHARS) + "\n…（结果过长已截断；请缩小查询范围后重试）";
            }
            return s;
        }
    }

    /**
     * 调用一个工具。
     *
     * @throws BizException {@code AI_TOOL_NOT_FOUND}（没有这个工具）/ {@code AI_TOOL_ARGS_INVALID}
     *                      （参数不是 JSON 对象或缺必填）/ {@code ACL_DENIED}（调用者无权）——
     *                      这三类是<b>协议层错误</b>，对应 JSON-RPC error（UC-AI-01 AC-1~3）；
     *                      业务层的"查无此物"不抛，走 {@link ToolResult#isError()}（AC-4）
     */
    public CallOutcome call(String name, String argsJson, CallContext ctx) {
        // The registry map does not accept a null key, and the name comes straight from the request.
        AiTool tool = name == null ? null : tools.get(name);
        if (tool == null) {
            throw BizException.of(ErrorCode.AI_TOOL_NOT_FOUND, "没有名为 " + name + " 的工具");
        }
        JsonNode args = parseArgs(name, argsJson);
        validateRequired(tool, args);

        long userId = UserContext.get();
        long t0 = System.nanoTime();
        try {
            aclService.require(userId, tool.aclTarget(), 0L, tool.requiredPerm());
        } catch (BizException denied) {
            audit(tool, args, ctx, false, denied.getMessage(), 0);
            throw denied;
        }

        ToolResult result;
        try {
            result = tool.execute(args, ctx);
        } catch (BizException e) {
            // 领域服务的业务拒绝（不存在、状态不对）对模型而言是正常信息，不是协议错误
            result = ToolResult.error(e.getMessage());
        } catch (RuntimeException e) {
            log.error("AI 工具 {} 执行异常 args={}", name, args, e);
            result = ToolResult.error("工具执行失败（系统内部错误，已记录日志）");
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        audit(tool, args, ctx, !result.isError(), result.isError() ? result.text() : null, ms);
        return new CallOutcome(name, args, result, ms);
    }

    // ------------------------------------------------------------------

    /** Parses tool arguments. Empty input means no arguments; anything but a JSON object is rejected. */
    private JsonNode parseArgs(String name, String argsJson) {
        if (!StringUtils.hasText(argsJson)) {
            return objectMapper.createObjectNode();
        }
        try {
            JsonNode n = objectMapper.readTree(argsJson);
            if (n == null || n.isNull()) {
                return objectMapper.createObjectNode();
            }
            if (!n.isObject()) {
                throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, name + " 的参数必须是 JSON 对象");
            }
            return n;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, name + " 的参数不是合法 JSON");
        }
    }

    /**
     * Checks the required parameters declared in the tool's schema and reports all missing ones
     * together.
     */
    @SuppressWarnings("unchecked")
    private void validateRequired(AiTool tool, JsonNode args) {
        Object req = tool.inputSchema().get("required");
        if (!(req instanceof List<?> list)) {
            return;
        }
        List<String> missing = new ArrayList<>();
        for (Object o : (List<Object>) list) {
            JsonNode v = args.get(String.valueOf(o));
            if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank())) {
                missing.add(String.valueOf(o));
            }
        }
        if (!missing.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, tool.name() + " 缺少必填参数：" + missing);
        }
    }

    private void audit(AiTool tool, JsonNode args, CallContext ctx, boolean ok, String error, long ms) {
        ObjectNode after = objectMapper.createObjectNode();
        after.set("args", args);
        auditService.record(new AuditEntry(
                AuditService.ACTOR_AI, tool.aiMode(), AUDIT_ACTION,
                tool.aclTarget(), null, tool.name(),
                null, after.toString(), ok, error, (int) ms,
                null,
                ctx == null ? null : ctx.apiKeyId(),
                ctx == null ? null : ctx.modelRef(),
                ctx == null ? null : ctx.promptVersion(),
                // 只读工具恒 L0；起草类工具的级别由 DraftService 那条审计记录（它知道操作类型）
                AuditService.AI_MODE_READ.equals(tool.aiMode()) ? AutonomyService.L0_READ : null,
                ctx == null ? null : ctx.aiSessionId()));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
