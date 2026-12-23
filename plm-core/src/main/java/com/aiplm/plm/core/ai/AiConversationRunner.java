package com.aiplm.plm.core.ai;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.llm.LlmTypes;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.ai.tool.AiToolRegistry.CallOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "模型 → 工具 → 模型"多轮循环（docs/21 §3.2 AI 编排层）。各 AI 场景共用这一个循环，
 * 场景只决定：系统提示词、给模型哪些工具、怎么解读结果。
 *
 * <p>三条不变的规矩都在这里：
 * <ul>
 *   <li>模型不可用（{@code AI_UNAVAILABLE}）→ 返回 {@code degradeReason}，不抛 —— 主流程不能因 AI 报错（AI-D6）；</li>
 *   <li>工具调用的协议层拒绝（无此工具 / 参数不对 / 无权）→ 把原因回给模型让它改，不中断整轮；</li>
 *   <li>轮数有上限：超出说明问题太散或模型在兜圈子，停下来比烧额度好。</li>
 * </ul>
 */
@Component
public class AiConversationRunner {

    private final AiToolRegistry toolRegistry;
    private final LlmGateway gateway;
    private final ObjectMapper objectMapper;

    public AiConversationRunner(AiToolRegistry toolRegistry, LlmGateway gateway, ObjectMapper objectMapper) {
        this.toolRegistry = toolRegistry;
        this.gateway = gateway;
        this.objectMapper = objectMapper;
    }

    /** AI 这一轮做了什么（给人看的"过程"） */
    public record ToolStep(String tool, JsonNode args, boolean isError, String summary, long durationMs) {
    }

    /**
     * @param answer        模型最终的文字回答；降级时为 null
     * @param degradeReason 非 null = 降级（模型不可用 / 超过轮数）
     * @param evidence      工具结果里出现过的对象编码（物料 / 文档 / 变更单）→ 名称（幻觉校验的依据）
     * @param outcomes      每一次成功到达工具的调用（场景从这里取结构化结果，如草稿编号）
     * @param kinds         evidence 里每个编码是什么对象：{@link #KIND_PART} / {@link #KIND_DOC} / {@link #KIND_CHANGE}
     */
    public record Outcome(String answer, String degradeReason, List<ToolStep> steps, Map<String, String> evidence,
                          List<CallOutcome> outcomes, String modelRef, Map<String, String> kinds) {
    }

    public static final String KIND_PART = "PART";
    public static final String KIND_DOC = "DOC";
    public static final String KIND_CHANGE = "CHANGE";
    /** 临时任务编号（工作台简报引用；前端跳任务页） */
    public static final String KIND_TASK = "TASK";

    public record Spec(String systemPrompt, String userMessage, List<AiTool> tools, String sessionId,
                       String promptVersion, String sourceText, String dataLevel, int maxSteps, int maxTokens) {
    }

    /**
     * Runs one bounded conversation: ask the model, execute the tools it requests, feed the results
     * back, and stop at an answer or after {@code maxSteps} rounds. Failures and empty answers are
     * returned as a degrade reason, never as a silent empty result.
     */
    public Outcome run(Spec spec) {
        List<LlmTypes.ToolDef> toolDefs = spec.tools().stream()
                .map(t -> new LlmTypes.ToolDef(t.name(), t.description(), t.inputSchema())).toList();
        List<LlmTypes.Message> messages = new ArrayList<>();
        messages.add(LlmTypes.Message.system(spec.systemPrompt()));
        messages.add(LlmTypes.Message.user(spec.userMessage()));

        List<ToolStep> steps = new ArrayList<>();
        List<CallOutcome> outcomes = new ArrayList<>();
        Map<String, String> evidence = new LinkedHashMap<>();
        Map<String, String> kinds = new LinkedHashMap<>();
        String modelRef = null;
        String answer = null;
        String degradeReason = null;
        try {
            for (int round = 0; round < spec.maxSteps() && answer == null; round++) {
                LlmGateway.Result r = gateway.chat(
                        new LlmTypes.Request(messages, toolDefs, spec.maxTokens()), spec.dataLevel());
                modelRef = r.modelRef();
                LlmTypes.Response resp = r.response();
                if (!resp.wantsTools()) {
                    answer = resp.text() == null ? "" : resp.text().trim();
                    if (answer.isEmpty()) {
                        // ★ 空回答必须是"降级 + 原因"，不能当成"AI 说完了"：调用方会悄悄换成模板 / 空解释，
                        //   用户看不出是 AI 没写。推理型模型把输出预算花在思考上、到上限还没写正文时就是这样
                        //   （2026-10-21 简报评测 B2：completion_tokens = max_tokens = 1200，正文为空）
                        degradeReason = "length".equals(resp.finishReason())
                                ? "模型输出达到长度上限（max_tokens=" + spec.maxTokens() + "）仍未给出正文"
                                : "模型返回了空文本";
                    }
                    break;
                }
                messages.add(LlmTypes.Message.assistant(resp.text(), resp.toolCalls()));
                AiToolRegistry.CallContext ctx = new AiToolRegistry.CallContext(
                        spec.sessionId(), modelRef, spec.promptVersion(), null, spec.sourceText());
                for (LlmTypes.ToolCall tc : resp.toolCalls()) {
                    messages.add(LlmTypes.Message.toolResult(tc.id(),
                            runTool(tc, ctx, allowedNames(spec.tools()), steps, outcomes, evidence, kinds)));
                }
            }
            if (answer == null) {
                degradeReason = "超过 " + spec.maxSteps() + " 轮工具调用仍未得出结论，已停止（请把问题问得更具体）";
            }
        } catch (BizException e) {
            if (e.getCode() != ErrorCode.AI_UNAVAILABLE.getCode()) {
                throw e;
            }
            degradeReason = e.getMessage();
        }
        return new Outcome(answer, degradeReason, steps, evidence, outcomes, modelRef, kinds);
    }

    // ------------------------------------------------------------------

    private static List<String> allowedNames(List<AiTool> tools) {
        return tools.stream().map(AiTool::name).toList();
    }

    /**
     * Executes one tool call from the model. Tools outside this scenario are refused even if the
     * user could call them, and errors go back to the model as text so it can correct itself.
     */
    private String runTool(LlmTypes.ToolCall tc, AiToolRegistry.CallContext ctx, List<String> allowed,
                           List<ToolStep> steps, List<CallOutcome> outcomes, Map<String, String> evidence,
                           Map<String, String> kinds) {
        // 只许调用本场景给出的工具：模型凭记忆调一个没给它的工具（哪怕注册表里有、它也有权限），
        // 在这个场景里同样视为"没有这个工具"——场景的工具集合是设计决定，不是建议
        if (!allowed.contains(tc.name())) {
            String msg = "本场景没有名为 " + tc.name() + " 的工具，可用：" + allowed;
            steps.add(new ToolStep(tc.name(), safeArgs(tc.argumentsJson()), true, msg, 0));
            return "[调用被拒绝] " + msg;
        }
        try {
            CallOutcome o = toolRegistry.call(tc.name(), tc.argumentsJson(), ctx);
            steps.add(new ToolStep(o.tool(), o.args(), o.result().isError(), o.result().text(), o.durationMs()));
            outcomes.add(o);
            if (!o.result().isError() && o.result().structured() != null) {
                collectCodes(objectMapper.valueToTree(o.result().structured()), evidence, kinds);
            }
            return o.toModelContent(objectMapper);
        } catch (BizException e) {
            steps.add(new ToolStep(tc.name(), safeArgs(tc.argumentsJson()), true, e.getMessage(), 0));
            return "[调用被拒绝] " + e.getMessage();
        }
    }

    /**
     * 从工具结果里收集"出现过的物料编码 → 名称"。
     *
     * <p>按字段名认：{@code partNumber} 及所有以 {@code PartNumber} 结尾的字段（ancestorPartNumber、
     * parentPartNumber…），名称取同一对象里的 name / partName / 对应前缀的 Name。
     */
    public static void collectPartNumbers(JsonNode n, Map<String, String> out) {
        collectCodes(n, out, null);
    }

    /**
     * 同 {@link #collectPartNumbers}，再加文档编号与变更单号（工具层覆盖到文档 / 变更域之后，2026-10-20）。
     *
     * <p>认字段名，不认编码长相（"D000001"这种格式猜测会误把物料编码认成文档）：
     * {@code partNumber / *PartNumber} → 物料，{@code docNumber / *DocNumber} → 文档，
     * {@code changeNo / *ChangeNo} → 变更单。{@code kinds} 为 null 时只收物料（差异摘要 / 反查解释的口径不变）。
     */
    public static void collectCodes(JsonNode n, Map<String, String> out, Map<String, String> kinds) {
        if (n == null) {
            return;
        }
        if (n.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = n.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> f = it.next();
                String key = f.getKey();
                JsonNode v = f.getValue();
                if (v.isTextual() && (key.equals("partNumber") || key.endsWith("PartNumber"))) {
                    String prefix = key.equals("partNumber") ? "" : key.substring(0, key.length() - "PartNumber".length());
                    String name = firstText(n, prefix.isEmpty() ? new String[]{"name", "partName"}
                            : new String[]{prefix + "PartName", prefix + "Name"});
                    out.putIfAbsent(v.asText(), name);
                    if (kinds != null) {
                        kinds.putIfAbsent(v.asText(), KIND_PART);
                    }
                } else if (kinds != null && v.isTextual() && (key.equals("docNumber") || key.endsWith("DocNumber"))) {
                    out.putIfAbsent(v.asText(), firstText(n, new String[]{"docName", "name"}));
                    kinds.putIfAbsent(v.asText(), KIND_DOC);
                } else if (kinds != null && v.isTextual() && (key.equals("changeNo") || key.endsWith("ChangeNo"))) {
                    out.putIfAbsent(v.asText(), firstText(n, new String[]{"changeName", "name"}));
                    kinds.putIfAbsent(v.asText(), KIND_CHANGE);
                } else {
                    collectCodes(v, out, kinds);
                }
            }
        } else if (n.isArray()) {
            for (JsonNode c : n) {
                collectCodes(c, out, kinds);
            }
        }
    }

    private JsonNode safeArgs(String json) {
        try {
            return StringUtils.hasText(json) ? objectMapper.readTree(json) : objectMapper.createObjectNode();
        } catch (Exception e) {
            return objectMapper.getNodeFactory().textNode(json);
        }
    }

    private static String firstText(JsonNode obj, String[] fields) {
        for (String f : fields) {
            JsonNode v = obj.get(f);
            if (v != null && v.isTextual()) {
                return v.asText();
            }
        }
        return null;
    }
}
