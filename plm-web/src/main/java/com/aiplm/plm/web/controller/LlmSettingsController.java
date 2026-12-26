package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.llm.LlmGatewayImpl;
import com.aiplm.plm.core.ai.llm.LlmProviderSpi;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.SysPlugin;
import com.aiplm.plm.core.dto.LlmUsageSummary;
import com.aiplm.plm.core.mapper.AiLlmUsageMapper;
import com.aiplm.plm.core.mapper.SysPluginMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.security.SecretCipher;
import com.aiplm.plm.core.security.SecretRefResolver;
import com.aiplm.plm.core.security.SecretStoreService;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.MdDictService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 模型配置（系统设置 → 模型配置）：地址 / 名称 / 密钥 / 单价，以及用量与预算。
 *
 * <p><b>为什么不是通用 JSON 编辑器</b>：{@code sys_plugin.config_json} 里还有
 * impl_ref、priority 等不该在界面上乱改的东西。所以只开白名单里的键，
 * 与 {@link IntegrationSettingsController} 同一条纪律。
 *
 * <p>★ <b>密钥只进不出</b>：写入接受明文，读出只回"有没有 + 末四位"。
 * 一旦接口能把密钥原样吐回来，它就会出现在这个页面的 DOM、浏览器内存、
 * 抓包、截图里 —— 而"页面能改"并不需要"页面能看"。
 *
 * <p>★ <b>密钥来源两种并存</b>（客户拍板 2026-10-25）：
 * {@code env:VAR} 完全不落库（合规要求严的客户用这个，页面只读）；
 * {@code db:NAME} 存 AES-256-GCM 密文，主密钥在环境变量 {@code PLM_SECRET_KEY} 里。
 * 页面可切，但切到 db: 时必须真的给一个密钥 —— 否则会得到一个"配置看起来好了、
 * 一调就报未设置"的状态，那种状态最难排查。
 */
@RestController
@RequestMapping("/api/admin/llm-settings")
public class LlmSettingsController {

    private static final int MAX_TOKENS_MIN = 64;
    private static final int MAX_TOKENS_MAX = 32768;
    private static final String DICT_BUDGET = LlmGatewayImpl.DICT_BUDGET;
    private static final String BUDGET_MONTHLY = LlmGatewayImpl.BUDGET_MONTHLY;

    private final SysPluginMapper pluginMapper;
    private final AiLlmUsageMapper usageMapper;
    private final PluginRegistry pluginRegistry;
    private final SecretStoreService secretStore;
    private final SecretCipher cipher;
    private final SecretRefResolver secretRefResolver;
    private final LlmGateway llmGateway;
    private final MdDictService dictService;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public LlmSettingsController(SysPluginMapper pluginMapper, AiLlmUsageMapper usageMapper,
                                 PluginRegistry pluginRegistry, SecretStoreService secretStore,
                                 SecretCipher cipher, SecretRefResolver secretRefResolver,
                                 LlmGateway llmGateway, MdDictService dictService,
                                 AclService aclService, AuditService auditService,
                                 ObjectMapper objectMapper) {
        this.pluginMapper = pluginMapper;
        this.usageMapper = usageMapper;
        this.pluginRegistry = pluginRegistry;
        this.secretStore = secretStore;
        this.cipher = cipher;
        this.secretRefResolver = secretRefResolver;
        this.llmGateway = llmGateway;
        this.dictService = dictService;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 视图

    /** 一条模型登记在页面上的样子。密钥本体不出现 */
    public record ModelVO(
            String pluginCode, String name, boolean enabled, boolean resolvable, String implRef,
            String baseUrl, String model, Integer maxTokens,
            BigDecimal priceInputPerMTokCny, BigDecimal priceOutputPerMTokCny,
            /** supported_keys 里的密级（决定这条模型能接收哪一档数据） */
            List<String> dataLevels,
            /** ENV / DB / NONE / INVALID */
            String secretSource,
            String secretRef,
            String envVar,
            boolean secretConfigured,
            /** 末四位提示；null = 解不开或不可用，页面显示"已设置"即可 */
            String secretHint,
            boolean requiresApiKey,
            boolean ready,
            /** 不就绪时的人话原因；就绪时 null */
            String problem,
            /** 是不是当前「内部」密级实际选中的那条 */
            boolean inUse
    ) {
    }

    public record SettingsVO(boolean cipherAvailable, String cipherProblem,
                             java.math.BigDecimal monthLimitCny, List<ModelVO> models) {
    }

    public record UsageVO(java.math.BigDecimal limitCny, java.math.BigDecimal spentCny,
                          long calls, long tokens, String monthBegin, List<LlmUsageSummary> byModel) {
    }

    public record SaveCmd(String baseUrl, String model, Integer maxTokens,
                          BigDecimal priceInputPerMTokCny, BigDecimal priceOutputPerMTokCny,
                          /** ENV / DB / KEEP（不动密钥来源） */
                          String secretMode, String envVar, String secretValue) {
    }

    public record BudgetCmd(BigDecimal limitCny) {
    }

    // ------------------------------------------------------------------ 查询

    @GetMapping
    public R<SettingsVO> settings() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        // 当前"内部"密级实际会走哪一条 —— 页面要能回答"改了这条，AI 到底用不用它"
        LlmGateway.Route route = llmGateway.route(LlmGateway.LEVEL_INTERNAL);
        List<ModelVO> models = new ArrayList<>();
        for (SysPlugin p : rows()) {
            models.add(toVO(p, Objects.equals(route.pluginCode(), p.getPluginCode())));
        }
        return R.ok(new SettingsVO(cipher.available(), cipher.problem(),
                llmGateway.budget().limitCny(), models));
    }

    @GetMapping("/usage")
    public R<UsageVO> usage() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        java.time.LocalDateTime since = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        LlmGateway.Budget b = llmGateway.budget();
        LlmUsageSummary s = usageMapper.summarySince(TenantContext.get(), since);
        if (s == null) {
            s = new LlmUsageSummary();
        }
        return R.ok(new UsageVO(b.limitCny(), b.spentCny(),
                s.getCalls() == null ? 0L : s.getCalls(), s.tokens(),
                since.toLocalDate().toString(),
                usageMapper.summaryByModelSince(TenantContext.get(), since)));
    }

    @PostMapping("/models/{pluginCode}/test")
    public R<LlmGateway.Probe> test(@PathVariable String pluginCode) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        // 自检不算改配置，但要留痕：谁在什么时间验证过哪条登记
        try (var scope = auditService.scope()) {
            auditService.human("LLM_SETTINGS_TEST", AclTargets.SYS, null, pluginCode, kv("probe", true));
        }
        return R.ok(llmGateway.probe(pluginCode));
    }

    // ------------------------------------------------------------------ 写入

    /**
     * Saves the settings of one model. Secret values are stored encrypted and never returned or
     * logged.
     */
    @PutMapping("/models/{pluginCode}")
    @Transactional
    public R<ModelVO> save(@PathVariable String pluginCode, @RequestBody SaveCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        SysPlugin p = row(pluginCode);
        if (p == null) {
            throw BizException.of(ErrorCode.PLUGIN_NOT_FOUND, "没有这个模型登记：" + pluginCode);
        }
        ObjectNode cfg = cfg(p);
        List<String> changed = new ArrayList<>();

        if (cmd != null && cmd.baseUrl() != null) {
            String url = cmd.baseUrl().trim();
            if (!url.isEmpty() && !url.matches("(?i)^https?://\\S+$")) {
                throw BizException.of(ErrorCode.PLUGIN_CONFIG_INVALID, "模型地址必须是 http(s):// 开头：" + url);
            }
            if (!Objects.equals(url, cfg.path("baseUrl").asText(""))) {
                changed.add("baseUrl");
            }
            cfg.put("baseUrl", url);
        }
        if (cmd != null && cmd.model() != null) {
            String m = cmd.model().trim();
            if (m.isEmpty()) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "模型名称不能为空");
            }
            if (!Objects.equals(m, cfg.path("model").asText(""))) {
                changed.add("model");
            }
            cfg.put("model", m);
        }
        if (cmd != null && cmd.maxTokens() != null) {
            int v = cmd.maxTokens();
            if (v < MAX_TOKENS_MIN || v > MAX_TOKENS_MAX) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "单次最大 token 必须在 " + MAX_TOKENS_MIN + " ~ " + MAX_TOKENS_MAX + " 之间");
            }
            changed.add("maxTokens");
            cfg.put("maxTokens", v);
        }
        // 单价：没配单价 + 设了预算 = 算不出花费，预算闸门会直接拒发（LlmGatewayImpl#budgetProblem）
        changed.addAll(putPrice(cfg, "priceInputPerMTokCny", cmd == null ? null : cmd.priceInputPerMTokCny()));
        changed.addAll(putPrice(cfg, "priceOutputPerMTokCny", cmd == null ? null : cmd.priceOutputPerMTokCny()));

        // ---- 密钥来源 ----
        if (cmd != null && StringUtils.hasText(cmd.secretMode()) && !"KEEP".equals(cmd.secretMode())) {
            String mode = cmd.secretMode().trim().toUpperCase();
            if ("ENV".equals(mode)) {
                String v = cmd.envVar() == null ? "" : cmd.envVar().trim();
                if (!v.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "环境变量名不合法：" + v);
                }
                p.setSecretRef(SecretRefResolver.ENV_PREFIX + v);
                changed.add("secretMode=env");
            } else if ("DB".equals(mode)) {
                requireSecretCipher();
                String name = pluginCode;
                boolean has = secretStore.exists(name);
                if (StringUtils.hasText(cmd.secretValue())) {
                    secretStore.put(name, cmd.secretValue(), p.getName());
                    changed.add("secretMode=db");
                    changed.add("secretValue");
                } else if (!has) {
                    // ★ 切到"存库"却没给密钥 = 留下一个"配好了但一调就报未设置"的状态，
                    //   而它比没配更难发现：页面上写着"已启用"，报错里说的是别的原因。
                    throw BizException.of(ErrorCode.PARAM_INVALID,
                            "切到「存数据库」必须同时填写密钥；改用环境变量方式请选 ENV");
                } else {
                    changed.add("secretMode=db");
                }
                p.setSecretRef(SecretRefResolver.DB_PREFIX + name);
            } else {
                throw BizException.of(ErrorCode.PARAM_INVALID, "密钥来源只能是 ENV / DB / KEEP：" + mode);
            }
        } else if (cmd != null && StringUtils.hasText(cmd.secretValue())
                && "DB".equals(SecretRefResolver.sourceOf(p.getSecretRef()))) {
            // 已经是 db: 来源、又填了新密钥 —— 只更新值，不改来源
            requireSecretCipher();
            secretStore.put(pluginCode, cmd.secretValue(), p.getName());
            changed.add("secretValue");
        }

        try {
            pluginMapper.update(null, Wrappers.<SysPlugin>lambdaUpdate()
                    .eq(SysPlugin::getId, p.getId())
                    .set(SysPlugin::getConfigJson, objectMapper.writeValueAsString(cfg))
                    .set(SysPlugin::getSecretRef, p.getSecretRef())
                    .set(SysPlugin::getUpdatedBy, UserContext.get()));
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PLUGIN_CONFIG_INVALID, "保存失败：" + e.getMessage());
        }
        if (!changed.isEmpty()) {
            try (var scope = auditService.scope()) {
                auditService.human("LLM_SETTINGS", AclTargets.SYS, p.getId(), pluginCode, kv("keys", changed));
            }
        }
        return R.ok(toVO(row(pluginCode), false));
    }

    private void requireSecretCipher() {
        if (!cipher.available()) {
            throw BizException.of(ErrorCode.PLUGIN_CONFIG_INVALID, "暂时无法加密保存 API Key。" + cipher.problem());
        }
    }

    /** 删除库里的密钥（回到"没配密钥"）。env: 来源无此操作 */
    @DeleteMapping("/models/{pluginCode}/secret")
    public R<ModelVO> clearSecret(@PathVariable String pluginCode) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        SysPlugin p = row(pluginCode);
        if (p == null) {
            throw BizException.of(ErrorCode.PLUGIN_NOT_FOUND, "没有这个模型登记：" + pluginCode);
        }
        if (!"DB".equals(SecretRefResolver.sourceOf(p.getSecretRef()))) {
            // 静默返回会让运维以为删了，而环境变量里那把还在
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "当前密钥来源是环境变量，没有存放在数据库里（要换来源请在页面上切换）");
        }
        secretStore.remove(pluginCode);
        try (var scope = auditService.scope()) {
            auditService.human("LLM_SECRET_CLEAR", AclTargets.SYS, p.getId(), pluginCode, kv("key", "secret"));
        }
        return R.ok(toVO(row(pluginCode), false));
    }

    /** Sets the monthly budget; empty means unlimited. */
    @PutMapping("/budget")
    public R<UsageVO> saveBudget(@RequestBody BudgetCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        java.math.BigDecimal limit = cmd == null ? null : cmd.limitCny();
        if (limit != null && limit.compareTo(java.math.BigDecimal.ZERO) < 0) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "月度预算不能为负数");
        }
        if (!dictService.listByType(DICT_BUDGET).isEmpty()) {
            MdDict exist = dictService.listByType(DICT_BUDGET).stream()
                    .filter(d -> BUDGET_MONTHLY.equals(d.getDictCode()))
                    .findFirst()
                    .orElse(null);
            if (exist != null) {
                MdDict patch = new MdDict();
                patch.setExtJson(limitJson(limit));
                dictService.update(exist.getId(), patch);
            } else {
                createBudgetRow(limit);
            }
        } else {
            createBudgetRow(limit);
        }
        try (var scope = auditService.scope()) {
            auditService.human("LLM_BUDGET", AclTargets.SYS, null, DICT_BUDGET,
                    kv("limitCny", limit == null ? null : limit.toPlainString()));
        }
        return usage();
    }

    // ------------------------------------------------------------------

    private List<String> putPrice(ObjectNode cfg, String key, BigDecimal v) {
        if (v == null) {
            return List.of();
        }
        if (v.compareTo(BigDecimal.ZERO) < 0) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "单价不能为负数：" + key);
        }
        cfg.put(key, v);
        return List.of(key);
    }

    private void createBudgetRow(java.math.BigDecimal limit) {
        MdDict d = new MdDict();
        d.setTenantId(TenantContext.get());
        d.setDictType(DICT_BUDGET);
        d.setDictCode(BUDGET_MONTHLY);
        d.setDictLabel("AI 模型调用月度预算（元）");
        d.setExtJson(limitJson(limit));
        d.setSortOrder(1);
        d.setEnabled(true);
        dictService.create(d);
    }

    private String limitJson(java.math.BigDecimal limit) {
        ObjectNode n = objectMapper.createObjectNode();
        if (limit == null) {
            n.putNull("limitCny");
        } else {
            n.put("limitCny", limit);
        }
        return n.toString();
    }

    /** Settings view. It shows where the key comes from and whether it can be resolved, never the key. */
    private ModelVO toVO(SysPlugin p, boolean inUse) {
        ObjectNode cfg = cfg(p);
        String ref = p.getSecretRef();
        String source = SecretRefResolver.sourceOf(ref);
        String envVar = null;
        boolean configured = false;
        String hint = null;
        String problem = null;
        boolean requiresKey = pluginRegistry.implOf(p.getPluginCode(), LlmProviderSpi.class)
                .map(LlmProviderSpi::requiresApiKey).orElse(true);
        boolean resolvable = pluginRegistry.implOf(p.getPluginCode(), LlmProviderSpi.class).isPresent();

        if (requiresKey) {
            if ("ENV".equals(source)) {
                envVar = ref.substring(SecretRefResolver.ENV_PREFIX.length());
                configured = StringUtils.hasText(System.getenv(envVar));
                if (!configured) {
                    problem = "环境变量 " + envVar + " 未设置（设置后重启后端生效）";
                }
            } else if ("DB".equals(source)) {
                String name = ref.substring(SecretRefResolver.DB_PREFIX.length());
                configured = secretStore.exists(name);
                hint = configured ? secretStore.hint(name) : null;
                if (configured && hint == null) {
                    problem = "库里有密钥但解不开：" + cipher.problem();
                } else if (!configured) {
                    problem = "还没有录入密钥";
                }
            } else {
                problem = "未登记密钥来源（secret_ref 应写成 env:变量名 或 db:密钥名）";
            }
        }
        if (problem == null && !resolvable) {
            problem = "实现无法解析（impl_ref=" + p.getImplRef() + "）";
        }
        if (problem == null && !StringUtils.hasText(cfg.path("baseUrl").asText(""))) {
            problem = "还没有填模型地址";
        }
        if (problem == null && !StringUtils.hasText(cfg.path("model").asText(""))) {
            problem = "还没有填模型名称";
        }

        return new ModelVO(
                p.getPluginCode(), p.getName(), Boolean.TRUE.equals(p.getEnabled()), resolvable,
                p.getImplRef(),
                cfg.path("baseUrl").asText(""),
                cfg.path("model").asText(""),
                cfg.hasNonNull("maxTokens") ? cfg.get("maxTokens").asInt() : null,
                cfg.hasNonNull("priceInputPerMTokCny") ? cfg.get("priceInputPerMTokCny").decimalValue() : null,
                cfg.hasNonNull("priceOutputPerMTokCny") ? cfg.get("priceOutputPerMTokCny").decimalValue() : null,
                dataLevels(p),
                source, ref, envVar, configured, hint, requiresKey, problem == null, problem, inUse);
    }

    /** supported_keys 里哪些是密级（PUBLIC/INTERNAL/SECRET/CONFIDENTIAL） */
    private List<String> dataLevels(SysPlugin p) {
        List<String> out = new ArrayList<>();
        if (!StringUtils.hasText(p.getSupportedKeys())) {
            return out;
        }
        for (String k : p.getSupportedKeys().split(",")) {
            String s = k.trim().toUpperCase();
            if (s.isEmpty()) {
                continue;
            }
            out.add(s);
        }
        return out;
    }

    private List<SysPlugin> rows() {
        return pluginMapper.selectList(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginType, LlmGateway.PLUGIN_TYPE)
                .eq(SysPlugin::getDeletedAt, 0L)
                .orderByAsc(SysPlugin::getPriority));
    }

    private SysPlugin row(String code) {
        return pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginType, LlmGateway.PLUGIN_TYPE)
                .eq(SysPlugin::getPluginCode, code)
                .eq(SysPlugin::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    private ObjectNode cfg(SysPlugin p) {
        try {
            if (StringUtils.hasText(p.getConfigJson()) && objectMapper.readTree(p.getConfigJson()).isObject()) {
                return (ObjectNode) objectMapper.readTree(p.getConfigJson());
            }
        } catch (Exception ignored) {
            // 配置坏了从空对象开始 —— 白名单里的键会被重新写入，其余键在坏 JSON 里本来也读不出来
        }
        return objectMapper.createObjectNode();
    }
}
