package com.aiplm.plm.core.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * OpenAI 兼容协议（{@code POST {baseUrl}/chat/completions}）的模型提供者。
 *
 * <p>一个实现覆盖 DeepSeek、智谱 GLM、通义、以及私有化部署的 vLLM / Ollama ——
 * 它们都实现了这套协议。哪一家、哪个模型、多长超时，全在 {@code sys_plugin.config_json}：
 * <pre>
 *   baseUrl    必填，如 https://api.deepseek.com（不含 /chat/completions）
 *   model      必填，如 deepseek-chat
 *   timeoutMs  可选，默认 60000
 *   maxTokens  可选，默认 4096（请求里显式给了以请求为准）
 *   proxy      可选，host:port。默认直连 —— 国内模型不需要代理，出境模型才配
 * </pre>
 *
 * <p>用 JDK 自带的 {@link HttpClient} 而不是 Spring 的 RestClient：plm-core 不依赖 spring-web，
 * 为一个 HTTP 调用引入 Web 栈不划算，也不想为此改父 pom（所有人重新拉依赖）。
 */
@Slf4j
@Component("openAiCompatibleLlmProvider")
public class OpenAiCompatibleLlmProvider implements LlmProviderSpi {

    private static final int DEFAULT_TIMEOUT_MS = 60_000;
    private static final int DEFAULT_MAX_TOKENS = 4096;
    /** 错误回包只截前面一段给人看：完整回包可能很长，也可能回显请求内容 */
    private static final int ERROR_BODY_MAX = 300;

    private final ObjectMapper objectMapper;

    public OpenAiCompatibleLlmProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String code() {
        return "OPENAI_COMPATIBLE";
    }

    @Override
    public LlmTypes.Response chat(LlmTypes.Endpoint ep, LlmTypes.Request req) throws LlmCallException {
        JsonNode cfg = ep.config();
        String baseUrl = text(cfg, "baseUrl");
        String model = text(cfg, "model");
        if (baseUrl == null || model == null) {
            throw new LlmCallException("模型 " + ep.pluginCode() + " 的 config_json 缺 baseUrl 或 model");
        }
        int timeoutMs = cfg.path("timeoutMs").asInt(DEFAULT_TIMEOUT_MS);
        int maxTokens = req.maxTokens() != null ? req.maxTokens() : cfg.path("maxTokens").asInt(DEFAULT_MAX_TOKENS);

        String body;
        try {
            body = objectMapper.writeValueAsString(buildBody(model, maxTokens, req));
        } catch (IOException e) {
            throw new LlmCallException("请求序列化失败：" + e.getMessage(), e);
        }

        URI endpoint;
        try {
            endpoint = URI.create(stripSlash(baseUrl) + "/chat/completions");
        } catch (IllegalArgumentException e) {
            throw new LlmCallException("模型 " + ep.pluginCode() + " 的 baseUrl 不是合法 URL：" + baseUrl, e);
        }
        // 拒绝把云元数据服务当模型地址（SSRF）；内网私有地址不受影响，见 EndpointGuard 注释
        EndpointGuard.assertAllowed(endpoint);

        HttpRequest httpReq = HttpRequest.newBuilder()
                .uri(endpoint)
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + ep.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resp;
        try {
            resp = client(cfg, timeoutMs).send(httpReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw new LlmCallException("模型 " + ep.pluginCode() + " 响应超时（" + timeoutMs + "ms）", e);
        } catch (IOException e) {
            throw new LlmCallException("连不上模型 " + ep.pluginCode() + "（" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + e.getMessage()) + "）", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmCallException("调用模型时线程被中断", e);
        }

        int status = resp.statusCode();
        if (status / 100 != 2) {
            // 401/403 多半是密钥错；429 是限流；5xx 是对方故障 —— 原因分开报，人才知道找谁
            String hint = switch (status) {
                case 401, 403 -> "鉴权失败（密钥无效或无权限）";
                case 429 -> "被限流或额度不足";
                default -> status >= 500 ? "模型服务端故障" : "请求被拒绝";
            };
            throw new LlmCallException("模型 " + ep.pluginCode() + " 返回 HTTP " + status + "：" + hint
                    + "；" + cut(resp.body()));
        }
        return parse(resp.body(), model);
    }

    // ------------------------------------------------------------------

    /** Builds the chat-completions request body, including tool definitions and earlier tool calls. */
    private ObjectNode buildBody(String model, int maxTokens, LlmTypes.Request req) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", model);
        root.put("max_tokens", maxTokens);
        root.put("stream", false);
        ArrayNode msgs = root.putArray("messages");
        for (LlmTypes.Message m : req.messages()) {
            ObjectNode n = msgs.addObject();
            n.put("role", m.role());
            if (m.content() != null) {
                n.put("content", m.content());
            } else {
                n.putNull("content");
            }
            if (m.toolCallId() != null) {
                n.put("tool_call_id", m.toolCallId());
            }
            if (m.toolCalls() != null && !m.toolCalls().isEmpty()) {
                ArrayNode tcs = n.putArray("tool_calls");
                for (LlmTypes.ToolCall tc : m.toolCalls()) {
                    ObjectNode t = tcs.addObject();
                    t.put("id", tc.id());
                    t.put("type", "function");
                    ObjectNode fn = t.putObject("function");
                    fn.put("name", tc.name());
                    fn.put("arguments", tc.argumentsJson() == null ? "{}" : tc.argumentsJson());
                }
            }
        }
        if (req.tools() != null && !req.tools().isEmpty()) {
            ArrayNode tools = root.putArray("tools");
            for (LlmTypes.ToolDef d : req.tools()) {
                ObjectNode t = tools.addObject();
                t.put("type", "function");
                ObjectNode fn = t.putObject("function");
                fn.put("name", d.name());
                fn.put("description", d.description());
                fn.set("parameters", objectMapper.valueToTree(d.parameters()));
            }
            root.put("tool_choice", "auto");
        }
        return root;
    }

    /**
     * Parses the reply. Anything that is not the expected shape becomes an {@code LlmCallException}
     * with a shortened body.
     */
    private LlmTypes.Response parse(String body, String requestedModel) throws LlmCallException {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (IOException e) {
            throw new LlmCallException("模型回包不是 JSON：" + cut(body), e);
        }
        JsonNode choice = root.path("choices").path(0);
        if (choice.isMissingNode()) {
            throw new LlmCallException("模型回包缺 choices：" + cut(body));
        }
        JsonNode msg = choice.path("message");
        List<LlmTypes.ToolCall> calls = new ArrayList<>();
        for (JsonNode tc : msg.path("tool_calls")) {
            JsonNode fn = tc.path("function");
            JsonNode args = fn.path("arguments");
            // 规范里 arguments 是字符串；个别实现直接给对象 —— 两种都收，统一成字符串
            String argsJson = args.isTextual() ? args.asText() : args.toString();
            calls.add(new LlmTypes.ToolCall(tc.path("id").asText(null), fn.path("name").asText(null), argsJson));
        }
        JsonNode usage = root.path("usage");
        return new LlmTypes.Response(
                msg.path("content").isNull() ? null : msg.path("content").asText(null),
                calls,
                choice.path("finish_reason").asText(null),
                root.path("model").asText(requestedModel),
                usage.has("prompt_tokens") ? usage.path("prompt_tokens").asInt() : null,
                usage.has("completion_tokens") ? usage.path("completion_tokens").asInt() : null);
    }

    private HttpClient client(JsonNode cfg, int timeoutMs) {
        HttpClient.Builder b = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(timeoutMs, 15_000)));
        String proxy = text(cfg, "proxy");
        if (proxy != null && proxy.contains(":")) {
            String host = proxy.substring(0, proxy.lastIndexOf(':'));
            int port = Integer.parseInt(proxy.substring(proxy.lastIndexOf(':') + 1).trim());
            b.proxy(ProxySelector.of(new InetSocketAddress(host, port)));
        }
        return b.build();
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText().trim();
    }

    private static String stripSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private static String cut(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= ERROR_BODY_MAX ? s : s.substring(0, ERROR_BODY_MAX) + "…";
    }
}
