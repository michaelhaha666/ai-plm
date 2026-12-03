package com.aiplm.plm.core.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/**
 * 模型网关的<b>厂商中立</b>数据类型。
 *
 * <p>编排层（工具调用循环、幻觉校验、审计）只认这几个类型，不认任何一家的协议 ——
 * 换模型 = 换 {@code sys_plugin} 一行（AI-D5），编排层一行不动。
 * 各家协议差异（OpenAI 兼容的 {@code tool_calls}、其他家的 content block…）
 * 全部关在各自的 {@link LlmProviderSpi} 实现里。
 */
public final class LlmTypes {

    private LlmTypes() {
    }

    public static final String ROLE_SYSTEM = "system";
    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_TOOL = "tool";

    /**
     * 一条对话消息。
     *
     * @param toolCalls  assistant 消息里模型发起的工具调用（无则空列表）
     * @param toolCallId role=tool 时，回答的是哪一次调用
     */
    public record Message(String role, String content, List<ToolCall> toolCalls, String toolCallId) {

        public static Message system(String content) {
            return new Message(ROLE_SYSTEM, content, List.of(), null);
        }

        public static Message user(String content) {
            return new Message(ROLE_USER, content, List.of(), null);
        }

        public static Message assistant(String content, List<ToolCall> toolCalls) {
            return new Message(ROLE_ASSISTANT, content, toolCalls == null ? List.of() : toolCalls, null);
        }

        public static Message toolResult(String toolCallId, String content) {
            return new Message(ROLE_TOOL, content, List.of(), toolCallId);
        }
    }

    /** 模型发起的一次工具调用。{@code argumentsJson} 原样保留，由工具层解析与校验 */
    public record ToolCall(String id, String name, String argumentsJson) {
    }

    /** 交给模型的工具定义。{@code parameters} 是 JSON Schema */
    public record ToolDef(String name, String description, Map<String, Object> parameters) {
    }

    public record Request(List<Message> messages, List<ToolDef> tools, Integer maxTokens) {
    }

    /**
     * 模型的一次回复。
     *
     * @param finishReason 归一化后的结束原因：{@code stop} / {@code tool_calls} / {@code length} / 其他原样透传
     */
    public record Response(String text, List<ToolCall> toolCalls, String finishReason, String model,
                           Integer inputTokens, Integer outputTokens) {

        public boolean wantsTools() {
            return toolCalls != null && !toolCalls.isEmpty();
        }
    }

    /**
     * 一次调用的落点：哪条登记行、它的参数、解析好的密钥。
     *
     * <p>同一个实现 Bean 可以被多条登记行引用（DeepSeek 与智谱都走 OpenAI 兼容协议），
     * 差异全在 {@code config} 里 —— 所以参数必须随调用传入，不能放在实现的字段上。
     */
    public record Endpoint(String pluginCode, JsonNode config, String apiKey) {
    }
}
