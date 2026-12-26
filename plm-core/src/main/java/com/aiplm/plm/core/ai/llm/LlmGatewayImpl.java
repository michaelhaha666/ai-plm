package com.aiplm.plm.core.ai.llm;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysPlugin;
import com.aiplm.plm.core.mapper.SysPluginMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.security.SecretRefResolver;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Optional;

/**
 * Single exit to language models. It selects a model by data level, enforces the budget and
 * records every call.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmGatewayImpl implements LlmGateway {

    private final PluginRegistry pluginRegistry;
    private final SysPluginMapper pluginMapper;
    private final SecretRefResolver secretRefResolver;
    private final ObjectMapper objectMapper;
    private final com.aiplm.plm.core.mapper.AiLlmUsageMapper usageMapper;
    private final com.aiplm.plm.core.service.MdDictService dictService;

    /**
     * 月度预算字典（V1_31，客户答复 docs/22 Q-AI-5）：ext_json.limitCny；没有这一行 = 不设上限。
     *
     * <p>公开是因为模型配置页要读写同一个字典 —— 预算只有一个地方能改，
     * 否则"页面上显示的上限"和"闸门实际用的上限"迟早不是同一个数。
     */
    public static final String DICT_BUDGET = "AI_BUDGET";
    public static final String BUDGET_MONTHLY = "MONTHLY_CNY";
    private static final java.math.BigDecimal MILLION = java.math.BigDecimal.valueOf(1_000_000);

    @Override
    public Route route(String dataLevel) {
        Selected s = select(dataLevel);
        return new Route(s.level, s.problem == null, s.pluginCode, s.model, s.problem);
    }

    @Override
    public Result chat(LlmTypes.Request request, String dataLevel) {
        Selected s = select(dataLevel);
        if (s.problem != null) {
            throw BizException.of(ErrorCode.AI_UNAVAILABLE, s.problem);
        }
        long t0 = System.nanoTime();
        try {
            LlmTypes.Response resp = s.provider.chat(new LlmTypes.Endpoint(s.pluginCode, s.config, s.apiKey), request);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            recordUsage(s, resp, (int) ms);
            return new Result(resp, s.pluginCode + "/" + (resp.model() != null ? resp.model() : s.model), ms);
        } catch (LlmProviderSpi.LlmCallException e) {
            // 模型侧的任何失败都是"AI 暂不可用"，不是系统错误：主流程不能因此报 500（验收 6）
            log.warn("模型调用失败 plugin={} level={}：{}", s.pluginCode, s.level, e.getMessage());
            throw new BizException(ErrorCode.AI_UNAVAILABLE, e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------

    /**
     * Picks the model registered for the given data level and checks that it is usable. If not,
     * {@code problem} holds the reason.
     */
    private Selected select(String dataLevel) {
        Selected s = new Selected();
        s.level = StringUtils.hasText(dataLevel) ? dataLevel.trim().toUpperCase() : null;
        if (s.level == null) {
            // 不声明密级就不发：让"忘了标密级"在开发期就炸出来，而不是默认按最低密级放行
            s.problem = "调用方未声明数据密级，拒绝发往任何模型";
            return s;
        }
        Optional<PluginRegistry.Resolved<LlmProviderSpi>> hit =
                pluginRegistry.resolve(PLUGIN_TYPE, s.level, LlmProviderSpi.class);
        if (hit.isEmpty()) {
            s.problem = "没有允许接收「" + s.level + "」级数据的可用模型"
                    + "（sys_plugin 里 LLM_PROVIDER 类型、已启用、supported_keys 含该密级的登记为空）";
            return s;
        }
        s.pluginCode = hit.get().pluginCode();
        s.provider = hit.get().impl();
        SysPlugin row = pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginType, PLUGIN_TYPE)
                .eq(SysPlugin::getPluginCode, s.pluginCode)
                .eq(SysPlugin::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (row == null) {
            s.problem = "模型登记 " + s.pluginCode + " 已被删除";
            return s;
        }
        s.config = parse(row.getConfigJson());
        s.model = s.config.path("model").asText(null);
        if (s.provider.requiresApiKey()) {
            SecretRefResolver.Resolved key = secretRefResolver.resolve(row.getSecretRef());
            if (!key.ok()) {
                s.problem = "模型 " + s.pluginCode + " 未就绪：" + key.problem();
                return s;
            }
            s.apiKey = key.value();
            // ★ 预算闸门只管要付费的外部模型（要密钥的那类）；本地 / 脚本模型不花钱，不受限
            s.problem = budgetProblem(s);
        }
        return s;
    }

    // ------------------------------------------------------------------ 月度预算（V1_31）

    @Override
    public Budget budget() {
        return new Budget(monthlyLimit(), monthSpent().setScale(4, java.math.RoundingMode.HALF_UP));
    }

    /**
     * 本月已花是否已到上限。返回 null = 可以发；否则是给人看的降级原因。
     *
     * <p>★ 在<b>发请求前</b>判：账单是事后的，不在这里拦，50 元的上限只是一句话。
     * <p>★ 设了预算、但这个模型没配单价 → 也拦：算不出花了多少，就无法证明没超。
     */
    private String budgetProblem(Selected s) {
        java.math.BigDecimal limit = monthlyLimit();
        if (limit == null) {
            return null;
        }
        if (price(s.config, "priceInputPerMTokCny") == null || price(s.config, "priceOutputPerMTokCny") == null) {
            return "已设 AI 月度预算 " + limit.toPlainString() + " 元，但模型 " + s.pluginCode
                    + " 没有登记单价（config_json.priceInputPerMTokCny / priceOutputPerMTokCny）—— 算不出花费，无法保证不超预算";
        }
        java.math.BigDecimal spent = monthSpent();
        if (spent.compareTo(limit) >= 0) {
            return "本月 AI 预算 " + limit.toPlainString() + " 元已用完（已用 " + spent.setScale(2, java.math.RoundingMode.HALF_UP)
                    + " 元）：AI 功能暂停至下月 1 日；如需继续，请在字典 AI_BUDGET 里调高上限";
        }
        return null;
    }

    /**
     * 连通性自检（见接口注释）：按登记编码精确取实现，不走路由、不看密级、不计用量。
     *
     * <p>★ 失败一律<b>返回</b>而不是抛异常：页面要显示"401 invalid api key"这样的原因，
     * 抛出去就变成统一的 AI_UNAVAILABLE，运维只能去翻日志。
     */
    @Override
    public Probe probe(String pluginCode) {
        SysPlugin row = pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginType, PLUGIN_TYPE)
                .eq(SysPlugin::getPluginCode, pluginCode)
                .eq(SysPlugin::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (row == null) {
            return new Probe(false, null, null, 0, "没有找到模型登记 " + pluginCode);
        }
        Optional<LlmProviderSpi> impl = pluginRegistry.implOf(pluginCode, LlmProviderSpi.class);
        if (impl.isEmpty()) {
            return new Probe(false, null, null, 0,
                    "实现无法解析（impl_ref=" + row.getImplRef() + "）—— 换一家模型要改的是这一列");
        }
        JsonNode config = parse(row.getConfigJson());
        String cfgModel = config.path("model").asText(null);
        String apiKey = null;
        LlmProviderSpi provider = impl.get();
        if (provider.requiresApiKey()) {
            SecretRefResolver.Resolved key = secretRefResolver.resolve(row.getSecretRef());
            if (!key.ok()) {
                return new Probe(false, cfgModel, null, 0, key.problem());
            }
            apiKey = key.value();
        }
        long t0 = System.nanoTime();
        try {
            LlmTypes.Response resp = provider.chat(new LlmTypes.Endpoint(pluginCode, config, apiKey),
                    new LlmTypes.Request(List.of(LlmTypes.Message.user("ping")), List.of(), 16));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            String reply = resp.text() == null ? "" : resp.text().trim();
            if (reply.length() > 120) {
                reply = reply.substring(0, 120) + "…";
            }
            return new Probe(true, resp.model() != null ? resp.model() : cfgModel, reply, ms, null);
        } catch (LlmProviderSpi.LlmCallException e) {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            return new Probe(false, cfgModel, null, ms, e.getMessage());
        }
    }

    /** 本月预算上限；未配置返回 null（不设上限） */
    java.math.BigDecimal monthlyLimit() {
        return dictService.listByType(DICT_BUDGET).stream()
                .filter(d -> BUDGET_MONTHLY.equals(d.getDictCode()))
                .findFirst()
                .map(d -> parse(d.getExtJson()).path("limitCny"))
                .filter(n -> n.isNumber())
                .map(n -> n.decimalValue())
                .orElse(null);
    }

    java.math.BigDecimal monthSpent() {
        java.time.LocalDateTime since = java.time.LocalDate.now().withDayOfMonth(1).atStartOfDay();
        java.math.BigDecimal v = usageMapper.costSince(TenantContext.get(), since);
        return v == null ? java.math.BigDecimal.ZERO : v;
    }

    /** 记一行用量。记账失败不能让一次成功的回答变成失败：只打日志 */
    private void recordUsage(Selected s, LlmTypes.Response resp, int ms) {
        try {
            com.aiplm.plm.core.domain.AiLlmUsage u = new com.aiplm.plm.core.domain.AiLlmUsage();
            u.setTenantId(TenantContext.get());
            u.setPluginCode(s.pluginCode);
            u.setModel(resp.model() != null ? resp.model() : s.model);
            u.setDataLevel(s.level);
            u.setPromptTokens(resp.inputTokens());
            u.setCompletionTokens(resp.outputTokens());
            u.setDurationMs(ms);
            u.setCreatedBy(com.aiplm.plm.common.constant.UserContext.get());
            u.setCreatedAt(java.time.LocalDateTime.now());
            if (!s.provider.requiresApiKey()) {
                u.setCostCny(java.math.BigDecimal.ZERO);
            } else {
                java.math.BigDecimal pin = price(s.config, "priceInputPerMTokCny");
                java.math.BigDecimal pout = price(s.config, "priceOutputPerMTokCny");
                if (pin != null && pout != null) {
                    // token 数缺失按 0 计会低估花费：厂商没回 usage 时按 max_tokens 估输出（宁可高估）
                    long in = resp.inputTokens() == null ? 0 : resp.inputTokens();
                    long out = resp.outputTokens() != null ? resp.outputTokens()
                            : s.config.path("maxTokens").asLong(4096);
                    u.setCostCny(pin.multiply(java.math.BigDecimal.valueOf(in))
                            .add(pout.multiply(java.math.BigDecimal.valueOf(out)))
                            .divide(MILLION, 6, java.math.RoundingMode.UP));
                }
            }
            usageMapper.insert(u);
        } catch (RuntimeException e) {
            log.error("模型用量记账失败 plugin={}：{}", s.pluginCode, e.getMessage());
        }
    }

    private static java.math.BigDecimal price(JsonNode config, String field) {
        JsonNode n = config == null ? null : config.get(field);
        return n != null && n.isNumber() ? n.decimalValue() : null;
    }

    private JsonNode parse(String json) {
        try {
            return StringUtils.hasText(json) ? objectMapper.readTree(json) : objectMapper.createObjectNode();
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private static final class Selected {
        String level;
        String pluginCode;
        String model;
        LlmProviderSpi provider;
        JsonNode config;
        String apiKey;
        String problem;
    }
}
