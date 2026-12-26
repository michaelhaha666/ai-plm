package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.SysPlugin;
import com.aiplm.plm.core.mapper.SysPluginMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * 外部对接参数（系统配置项）：电子签章 CA、可信时间戳等插件的连接参数。
 *
 * <p>ERP 的连接参数（交换方式 / 地址 / 账号 / 交换目录）在外部系统登记里，页面上两处合在一起展示。
 *
 * <p>★ <b>只开放白名单里的键</b>：插件 config_json 里还有转换器路径、单价等不该在这里改的东西，
 * 这个接口不是通用 JSON 编辑器。<br>
 * ★ <b>不收密钥</b>：CA 的口令 / 私钥在 CA 服务或环境变量里，PLM 的配置只放地址与应用标识（坑：凭证不入库）。
 */
@RestController
@RequestMapping("/api/admin/integration-settings")
public class IntegrationSettingsController {

    /** pluginCode → [键, 显示名, 说明] */
    private static final Map<String, List<String[]>> FIELDS = new LinkedHashMap<>();

    static {
        FIELDS.put("SIGN_CA_SM2", List.<String[]>of(
                new String[]{"caUrl", "CA 服务地址", "国密 SM2 签名服务（企业 CA / 签名服务器）的 http(s) 地址"},
                new String[]{"caAppId", "应用标识", "CA 分配给 PLM 的应用 ID；口令不在这里配，放 CA 侧或环境变量"}));
        FIELDS.put("SIGN_TSA", List.<String[]>of(
                new String[]{"tsaUrl", "时间戳服务地址", "可信时间戳（TSA）的 http(s) 地址"}));
    }

    private final SysPluginMapper pluginMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public IntegrationSettingsController(SysPluginMapper pluginMapper, AclService aclService,
                                         AuditService auditService, ObjectMapper objectMapper) {
        this.pluginMapper = pluginMapper;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public record FieldVO(String key, String label, String hint, String value) {
    }

    public record PluginSettingsVO(String pluginCode, String name, Boolean enabled, boolean configured,
                                   List<FieldVO> fields) {
    }

    /** Settings of all plugins, with secrets masked. */
    @GetMapping("/plugins")
    public R<List<PluginSettingsVO>> plugins() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        List<PluginSettingsVO> out = new ArrayList<>();
        for (Map.Entry<String, List<String[]>> e : FIELDS.entrySet()) {
            SysPlugin p = row(e.getKey());
            if (p == null) {
                continue;
            }
            ObjectNode cfg = cfg(p);
            List<FieldVO> fields = new ArrayList<>();
            boolean configured = true;
            for (String[] f : e.getValue()) {
                String v = cfg.hasNonNull(f[0]) ? cfg.get(f[0]).asText() : "";
                if (f[0].endsWith("Url") && v.isBlank()) {
                    configured = false;
                }
                fields.add(new FieldVO(f[0], f[1], f[2], v));
            }
            out.add(new PluginSettingsVO(p.getPluginCode(), p.getName(), p.getEnabled(), configured, fields));
        }
        return R.ok(out);
    }

    /** Saves plugin settings after validating each value; every change is audited. */
    @PutMapping("/plugins/{pluginCode}")
    public R<PluginSettingsVO> save(@PathVariable String pluginCode, @RequestBody Map<String, String> values) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        List<String[]> allowed = FIELDS.get(pluginCode);
        SysPlugin p = allowed == null ? null : row(pluginCode);
        if (p == null) {
            throw BizException.of(ErrorCode.PLUGIN_NOT_FOUND, "不支持在这里配置的插件：" + pluginCode);
        }
        ObjectNode cfg = cfg(p);
        for (Map.Entry<String, String> v : values.entrySet()) {
            boolean known = allowed.stream().anyMatch(f -> f[0].equals(v.getKey()));
            if (!known) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "不允许在这里修改的配置项：" + v.getKey());
            }
            String val = v.getValue() == null ? "" : v.getValue().trim();
            if (v.getKey().endsWith("Url") && !val.isEmpty() && !val.matches("(?i)^https?://\\S+$")) {
                throw BizException.of(ErrorCode.PLUGIN_CONFIG_INVALID, "地址必须是 http(s):// 开头：" + val);
            }
            cfg.put(v.getKey(), val);
        }
        try {
            pluginMapper.update(null, Wrappers.<SysPlugin>lambdaUpdate()
                    .eq(SysPlugin::getId, p.getId())
                    .set(SysPlugin::getConfigJson, objectMapper.writeValueAsString(cfg))
                    .set(SysPlugin::getUpdatedBy, UserContext.get()));
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PLUGIN_CONFIG_INVALID, "保存失败：" + e.getMessage());
        }
        try (var scope = auditService.scope()) {
            auditService.human("INTEGRATION_SETTINGS", AclTargets.SYS, p.getId(), pluginCode, kv("keys", values.keySet()));
        }
        return R.ok(plugins().getData().stream().filter(x -> x.pluginCode().equals(pluginCode)).findFirst().orElse(null));
    }

    private SysPlugin row(String code) {
        return pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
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
            // 配置坏了就从空对象开始 —— 白名单里的键会被重新写入，其余键在坏 JSON 里本来也读不出来
        }
        return objectMapper.createObjectNode();
    }
}
