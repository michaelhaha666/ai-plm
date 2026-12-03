package com.aiplm.plm.core.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * <b>回归专用</b>的"脚本模型"：按 {@code config_json.script} 逐步回放预先写好的回复。
 *
 * <p>为什么需要它：编排层有几条规则必须能被<b>确定性地</b>证明（反例自证，坑 35）——
 * 幻觉拦截（模型引用一个不存在的编码 → 必须被拦）、多步工具循环、换模型改一行不重启。
 * 真模型的输出不可控，拿它做这类断言要么测不到反例，要么时绿时红。
 *
 * <p>★ 只在 {@code dev} profile 下存在。生产环境里这个 Bean 不注册，登记行指向它时
 * {@code PluginRegistry} 解析不出实现 —— 所以它<b>不可能</b>在客户环境里被当成真模型用。
 * 评测脚本对它另有一道闸：模型标识是 {@code LLM_SCRIPTED*} 时拒绝出准确率结论（坑 22）。
 *
 * <p>脚本格式（第 N 步回放 {@code script[N]}，N = 请求里已有的 assistant 消息数；超出则重复最后一步）：
 * <pre>
 * {"script": [
 *    {"toolCalls": [{"name": "search_parts", "arguments": {"keyword": "减速机"}}]},
 *    {"text": "找到 [[DEMO-1000]] 减速机总成"}
 * ]}
 * </pre>
 */
@Profile("dev")
@Component("scriptedLlmProvider")
public class ScriptedLlmProvider implements LlmProviderSpi {

    private final ObjectMapper objectMapper;

    public ScriptedLlmProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String code() {
        return "SCRIPTED";
    }

    @Override
    public boolean requiresApiKey() {
        return false;
    }

    @Override
    public LlmTypes.Response chat(LlmTypes.Endpoint ep, LlmTypes.Request req) throws LlmCallException {
        if (ep.config().path("fail").asBoolean(false)) {
            // 模拟"模型不可用"：验收 6 的反例 —— 主流程必须不报错、给出降级提示
            throw new LlmCallException("脚本模型按配置模拟不可用（fail=true）");
        }
        JsonNode script = ep.config().path("script");
        if (!script.isArray() || script.isEmpty()) {
            throw new LlmCallException("脚本模型 " + ep.pluginCode() + " 的 config_json.script 为空");
        }
        int step = (int) req.messages().stream().filter(m -> LlmTypes.ROLE_ASSISTANT.equals(m.role())).count();
        JsonNode s = script.get(Math.min(step, script.size() - 1));
        List<LlmTypes.ToolCall> calls = new ArrayList<>();
        int i = 0;
        for (JsonNode tc : s.path("toolCalls")) {
            calls.add(new LlmTypes.ToolCall("call_" + step + "_" + (i++), tc.path("name").asText(),
                    tc.path("arguments").toString()));
        }
        String text = s.path("text").isMissingNode() ? null : s.path("text").asText();
        return new LlmTypes.Response(text, calls, calls.isEmpty() ? "stop" : "tool_calls",
                ep.config().path("model").asText("scripted"), null, null);
    }
}
