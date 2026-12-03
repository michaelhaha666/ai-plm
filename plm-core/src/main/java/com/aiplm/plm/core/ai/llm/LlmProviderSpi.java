package com.aiplm.plm.core.ai.llm;

import com.aiplm.plm.core.spi.PlmSpi;

/**
 * 第 7 类扩展点：模型提供者（{@code sys_plugin.plugin_type = LLM_PROVIDER}，docs/21 AI-D5）。
 *
 * <p>实现只做一件事：把中立的 {@link LlmTypes.Request} 翻译成某家协议、发出去、
 * 再把回复翻译回中立的 {@link LlmTypes.Response}。路由、密级、降级、审计都不归它管 ——
 * 那些在 {@link LlmGateway}，否则每接一家模型就要把这些规则重写一遍。
 */
public interface LlmProviderSpi extends PlmSpi {

    /**
     * 发起一次对话。
     *
     * @throws LlmCallException 模型侧不可用（网络、超时、鉴权、限流、协议不符）。
     *                          由网关统一转成"AI 暂不可用"的降级，不让它冒到主流程（验收 6）
     */
    LlmTypes.Response chat(LlmTypes.Endpoint endpoint, LlmTypes.Request request) throws LlmCallException;

    /** 是否需要密钥。私有化部署的本地模型、回归用的脚本模型可以不要 */
    default boolean requiresApiKey() {
        return true;
    }

    /** 模型侧失败。{@code getMessage()} 会显示给用户，必须是人话且不含密钥 */
    class LlmCallException extends Exception {
        public LlmCallException(String message) {
            super(message);
        }

        public LlmCallException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
