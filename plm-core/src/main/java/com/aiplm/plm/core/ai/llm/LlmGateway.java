package com.aiplm.plm.core.ai.llm;

/**
 * 模型网关（docs/21 §3.2 最底层）：所有模型调用的唯一出口。
 *
 * <p>三件事只在这里做一次，不散落到各个 AI 场景：
 * <ol>
 *   <li><b>按数据密级路由</b>：请求带着它要发出去的数据的最高密级，只有 {@code supported_keys}
 *       包含该密级的模型才会被选中；没有就拒绝，<b>不降级到"随便找一个"</b>（docs/21 §6 第 7 条）。</li>
 *   <li><b>不可用即降级</b>：没配模型、没配密钥、断网、超时、限流 —— 一律转成
 *       {@code AI_UNAVAILABLE}，由场景层给出"请用结构化筛选"之类的人工兜底（AI-D6、验收 6）。</li>
 *   <li><b>标识可追溯</b>：每次调用回报 {@code modelRef}（插件编码/模型名），进审计（AI-D8）。</li>
 * </ol>
 *
 * <p>与插件注册表一样<b>不缓存</b>：改 {@code sys_plugin} 一行，下一次调用就换模型，不重启（验收 4）。
 */
public interface LlmGateway {

    String PLUGIN_TYPE = "LLM_PROVIDER";

    /** 内部数据的默认密级：物料 / BOM 没有单独的密级列，按"内部"对待 */
    String LEVEL_INTERNAL = "INTERNAL";

    /** 路由预检：这个密级的数据现在能发给谁。不发起调用，供状态页与验收用 */
    Route route(String dataLevel);

    /**
     * 发起一次对话。
     *
     * @param dataLevel 本次请求将发出的数据的最高密级（md_dict SECURITY_LEVEL 编码）
     * @throws com.aiplm.plm.common.exception.BizException {@code AI_UNAVAILABLE}：没有可用模型或模型侧失败
     */
    Result chat(LlmTypes.Request request, String dataLevel);

    /**
     * @param available  是否有可接收该密级的、实现可解析且密钥就绪的模型
     * @param pluginCode 选中的登记编码（不可用时可能仍给出"选中了但缺密钥"的那一条，便于排查）
     */
    record Route(String dataLevel, boolean available, String pluginCode, String model, String reason) {
    }

    /** 本月 AI 预算：limitCny 为 null = 未设上限（V1_31，客户答复 docs/22 Q-AI-5） */
    record Budget(java.math.BigDecimal limitCny, java.math.BigDecimal spentCny) {
    }

    Budget budget();

    /**
     * 连通性自检：对<b>指定的这一条登记</b>发一次最小请求。
     *
     * <p>与 {@link #chat} 的区别，每一条都是刻意的：
     * <ul>
     *   <li><b>不走路由</b>：按 pluginCode 精确取实现。走路由会挑"优先级最高"的那条，
     *       于是"测了别人"——而测别人通过比测不通更危险，它给的是绿灯。</li>
     *   <li><b>不看密级</b>：配置页要能测一条还没配 supported_keys 的新登记。</li>
     *   <li><b>不计用量、不占预算</b>：这不是业务调用，记进 ai_llm_usage 会让
     *       "本月已花"虚高，进而提前把 AI 关掉。</li>
     *   <li><b>不抛异常</b>：失败原因原样回给页面 —— 运维要看到的是
     *       "401 invalid api key"，而不是一句"AI 暂不可用"。</li>
     * </ul>
     *
     * @param pluginCode sys_plugin 里 LLM_PROVIDER 类型的登记编码
     */
    Probe probe(String pluginCode);

    /**
     * @param model    厂商回显的模型名（没回显时取配置里的 model）
     * @param reply    模型原文（截断到 120 字），成功时给运维看一眼"它真的答了"
     * @param problem  失败原因，<b>人话且不含密钥</b>
     */
    record Probe(boolean ok, String model, String reply, long durationMs, String problem) {
    }

    record Result(LlmTypes.Response response, String modelRef, long durationMs) {
    }
}
