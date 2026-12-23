package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.domain.SysCapability;
import com.aiplm.plm.core.dto.CapabilityOverviewVO;
import com.aiplm.plm.core.dto.CapabilityVO;
import com.aiplm.plm.core.mapper.SysCapabilityMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.service.CapabilityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Capability switches. A capability takes effect only if it is enabled, implemented, and all its
 * dependencies are enabled.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CapabilityServiceImpl implements CapabilityService {

    /** 预留态：结构在位，代码未启用。它恒不可 enabled */
    public static final String MATURITY_RESERVED = "RESERVED";

    private final SysCapabilityMapper capabilityMapper;
    private final PluginRegistry pluginRegistry;
    private final AclService aclService;
    private final AuditService auditService;

    @Override
    public List<CapabilityVO> list() {
        long tenantId = TenantContext.get();
        List<SysCapability> all = capabilityMapper.selectList(Wrappers.<SysCapability>lambdaQuery()
                .eq(SysCapability::getTenantId, tenantId)
                .eq(SysCapability::getDeletedAt, 0L)
                .orderByAsc(SysCapability::getSortOrder));
        Map<String, SysCapability> byCode = new LinkedHashMap<>();
        for (SysCapability c : all) {
            byCode.put(c.getCapCode(), c);
        }
        List<CapabilityVO> out = new ArrayList<>(all.size());
        for (SysCapability c : all) {
            out.add(toVO(c, byCode));
        }
        return out;
    }

    @Override
    public CapabilityVO get(String capCode) {
        Map<String, SysCapability> byCode = new LinkedHashMap<>();
        for (SysCapability c : capabilityMapper.selectList(Wrappers.<SysCapability>lambdaQuery()
                .eq(SysCapability::getTenantId, TenantContext.get())
                .eq(SysCapability::getDeletedAt, 0L))) {
            byCode.put(c.getCapCode(), c);
        }
        SysCapability self = byCode.get(capCode);
        if (self == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "能力未登记：" + capCode);
        }
        return toVO(self, byCode);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CapabilityVO enable(String capCode, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        long tenantId = TenantContext.get();
        SysCapability cap = capabilityMapper.selectOne(Wrappers.<SysCapability>lambdaQuery()
                .eq(SysCapability::getTenantId, tenantId)
                .eq(SysCapability::getCapCode, capCode)
                .eq(SysCapability::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (cap == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "能力未登记：" + capCode);
        }
        boolean before = Boolean.TRUE.equals(cap.getEnabled());

        if (enabled) {
            // 预留能力不能启用。这不是"暂时不加校验"，而是**语义上就不该允许**：
            // RESERVED 的定义就是"结构在位、代码未启用"，允许它打开，
            // 会让 sys_capability.enabled 这个字段失去意义（打开也不生效，那它表什么态？）。
            if (MATURITY_RESERVED.equalsIgnoreCase(cap.getMaturity())) {
                throw BizException.of(ErrorCode.CAPABILITY_RESERVED,
                        "能力 " + capCode + "（" + cap.getName() + "）是预留能力，结构已就位但代码未启用，"
                                + "无法开启。前置条件：" + nvl(cap.getBlockedBy(), "未登记"));
            }
            // 依赖校验：depends_on 里每一项都必须存在且已启用。
            // 逐一检查而不是"有依赖没启用就拒绝"—— 要能告诉运维**缺哪一个**。
            List<String> missing = missingDependencies(cap, tenantId);
            if (!missing.isEmpty()) {
                throw BizException.of(ErrorCode.CAPABILITY_BLOCKED,
                        "启用 " + capCode + " 失败：依赖项未启用 → " + missing
                                + "。请先启用这些能力，或在 sys_capability.depends_on 里调整依赖关系");
            }
        }

        SysCapability patch = new SysCapability();
        patch.setId(cap.getId());
        patch.setEnabled(enabled);
        patch.setUpdatedBy(UserContext.get());
        capabilityMapper.updateById(patch);

        // ★ 能力开关必须进审计。它和"改一条业务数据"不是一回事 ——
        //   开关一动，整个系统的行为跟着变（凭空多出一个菜单、某种校验突然不生效）。
        //   事后问"为什么上个月开始密级校验没拦住"，唯一能回答的就是这行审计，
        //   而 sys_capability 上只有 updated_by/updated_at，没有"前后值是几"。
        //   之前这里只有一句 log.info —— 日志会滚、会被清，审计不会。
        boolean changed = before != Boolean.TRUE.equals(enabled);
        try (var scope = auditService.scope()) {
            auditService.human(changed
                            ? (enabled ? "ENABLE_CAPABILITY" : "DISABLE_CAPABILITY")
                            : "TOUCH_CAPABILITY",
                    AclTargets.SYS, cap.getId(), cap.getCapCode(),
                    AuditService.kv("from", before, "to", enabled,
                            "changed", changed, "maturity", cap.getMaturity()));
        }
        log.info("能力 {} → {}", capCode, enabled ? "启用" : "停用");
        return get(capCode);
    }

    @Override
    public boolean isEffective(String capCode) {
        return effectiveCodes().contains(capCode);
    }

    @Override
    public Set<String> effectiveCodes() {
        long tenantId = TenantContext.get();
        List<SysCapability> all = capabilityMapper.selectList(Wrappers.<SysCapability>lambdaQuery()
                .eq(SysCapability::getTenantId, tenantId)
                .eq(SysCapability::getDeletedAt, 0L));
        // 插件可用类型只查一次。逐个能力去问注册表会让这个方法变成 N 次查询，
        // 而它被 BOM 树读取等热路径调用。
        Set<String> pluginTypesReady = pluginRegistry.availablePluginTypes();
        Set<String> enabled = new LinkedHashSet<>();
        for (SysCapability c : all) {
            if (!Boolean.TRUE.equals(c.getEnabled()) || MATURITY_RESERVED.equalsIgnoreCase(c.getMaturity())) {
                continue;
            }
            // 运行环境不满足的能力"已启用但不生效" —— 它不进这个集合，
            // 于是所有下游（视图可见性、策略生效、工具列表裁剪）自动跟着关掉，
            // 不需要每个调用点各写一遍 if。
            if (StringUtils.hasText(c.getRequiresPluginType())
                    && !pluginTypesReady.contains(c.getRequiresPluginType().toUpperCase())) {
                continue;
            }
            enabled.add(c.getCapCode());
        }
        // 依赖传递：A 依赖 B、B 依赖 C。若 C 被停用，B 与 A 都该失效。
        // 用不动点迭代而不是"一轮过滤"—— 一轮只能剥掉最外层，
        // 而 sys_capability 允许任意层级（登记表里最深的依赖链是 3 层）。
        boolean changed = true;
        while (changed) {
            changed = false;
            for (SysCapability c : all) {
                if (!enabled.contains(c.getCapCode())) {
                    continue;
                }
                for (String dep : splitCodes(c.getDependsOn())) {
                    if (!enabled.contains(dep)) {
                        enabled.remove(c.getCapCode());
                        changed = true;
                        break;
                    }
                }
            }
        }
        return enabled;
    }

    @Override
    public String runtimeBlockReason(String capCode) {
        CapabilityVO vo = get(capCode);
        return Boolean.TRUE.equals(vo.effectiveEnabled()) ? null : vo.blockedReason();
    }

    @Override
    public void requireEffective(String capCode) {
        long tenantId = TenantContext.get();
        SysCapability cap = capabilityMapper.selectOne(Wrappers.<SysCapability>lambdaQuery()
                .eq(SysCapability::getTenantId, tenantId)
                .eq(SysCapability::getCapCode, capCode)
                .eq(SysCapability::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (cap == null) {
            throw BizException.of(ErrorCode.CAPABILITY_DISABLED,
                    "能力未登记：" + capCode + "（未登记 = 本产品明确不做）");
        }
        if (MATURITY_RESERVED.equalsIgnoreCase(cap.getMaturity())) {
            throw BizException.of(ErrorCode.CAPABILITY_RESERVED,
                    "能力 " + capCode + "（" + cap.getName() + "）为预留能力，当前不可用。"
                            + "前置条件：" + nvl(cap.getBlockedBy(), "未登记"));
        }
        if (!Boolean.TRUE.equals(cap.getEnabled())) {
            throw BizException.of(ErrorCode.CAPABILITY_DISABLED,
                    "能力 " + capCode + "（" + cap.getName() + "）未启用");
        }
        List<String> missing = missingDependencies(cap, tenantId);
        if (!missing.isEmpty()) {
            throw BizException.of(ErrorCode.CAPABILITY_BLOCKED,
                    "能力 " + capCode + " 的依赖项未启用：" + missing);
        }
        // 运行环境：与"没启用"分开报。要求"生效"的调用方必须同时满足环境条件，
        // 否则会出现"能力生效了、但用的时候炸在插件解析上"——错误地点离原因很远。
        if (StringUtils.hasText(cap.getRequiresPluginType())
                && !pluginRegistry.hasProvider(cap.getRequiresPluginType(), null)) {
            throw BizException.of(ErrorCode.PLUGIN_NOT_FOUND,
                    "能力 " + capCode + "（" + cap.getName() + "）需要插件类型 "
                            + cap.getRequiresPluginType() + "，但当前没有任何可用实现。"
                            + "请在 sys_plugin 里登记一条该类型的插件");
        }
    }

    @Override
    public CapabilityOverviewVO overview() {
        List<CapabilityVO> all = list();
        int ga = 0;
        int beta = 0;
        int reserved = 0;
        int effective = 0;
        Map<String, Integer> byCategory = new TreeMap<>();
        List<CapabilityVO> reservedList = new ArrayList<>();
        for (CapabilityVO c : all) {
            String m = c.maturity() == null ? "GA" : c.maturity().toUpperCase();
            switch (m) {
                case MATURITY_RESERVED -> {
                    reserved++;
                    reservedList.add(c);
                }
                case "BETA" -> beta++;
                default -> ga++;
            }
            if (Boolean.TRUE.equals(c.effectiveEnabled())) {
                effective++;
            }
            byCategory.merge(nvl(c.category(), "GENERAL"), 1, Integer::sum);
        }
        reservedList.sort(Comparator.comparing(CapabilityVO::capCode));
        return new CapabilityOverviewVO(all.size(), ga, beta, reserved, effective,
                byCategory, reservedList);
    }

    // ------------------------------------------------------------------

    /**
     * View with the effective state: a capability is effective only if it is enabled, not reserved,
     * and all its dependencies are enabled.
     */
    private CapabilityVO toVO(SysCapability c, Map<String, SysCapability> byCode) {
        List<String> deps = splitCodes(c.getDependsOn());
        List<String> missing = new ArrayList<>();
        for (String d : deps) {
            SysCapability dep = byCode.get(d);
            if (dep == null || !Boolean.TRUE.equals(dep.getEnabled())) {
                missing.add(d);
            }
        }
        boolean reserved = MATURITY_RESERVED.equalsIgnoreCase(c.getMaturity());
        boolean enabled = Boolean.TRUE.equals(c.getEnabled());

        // 运行环境是否就绪 —— 第四类不可用原因，"启用了但没装插件"。
        // 它必须与"没启用"分开报：前者要运维去装东西，后者要业务去点开关，
        // 合成一句"能力不可用"会让人点错方向。
        String need = c.getRequiresPluginType();
        boolean pluginReady = !StringUtils.hasText(need)
                || pluginRegistry.hasProvider(need, null);

        boolean effective = enabled && !reserved && missing.isEmpty() && pluginReady;

        String blockedReason = null;
        if (reserved) {
            blockedReason = "预留能力：结构已就位、代码未启用。前置条件：" + nvl(c.getBlockedBy(), "未登记");
        } else if (!missing.isEmpty()) {
            blockedReason = "依赖项未启用：" + String.join("、", missing);
        } else if (!pluginReady) {
            blockedReason = pluginMissingMessage(need);
        } else if (!enabled) {
            blockedReason = "本租户未启用该能力";
        }

        return new CapabilityVO(
                c.getId(), c.getCapCode(), c.getName(), c.getCategory(), c.getMaturity(),
                enabled, effective, c.getDependsOn(), missing, c.getBlockedBy(),
                blockedReason, need, pluginReady, c.getConfigJson(), c.getDescription(),
                c.getSortOrder());
    }

    /**
     * "缺插件"那句提示的措辞。
     *
     * <p>刻意不写成"插件不存在"这种系统口吻，而是写清<b>缺哪一类、去哪登记</b>：
     * 这句话会直接显示在用户界面上（例如文档签署按钮旁边），
     * 而看到它的人往往不是开发 —— 告诉他"未配置签名提供者"他就知道该找谁，
     * 告诉他"PLUGIN_NOT_FOUND(80004)"他只会来问你。
     */
    private String pluginMissingMessage(String pluginType) {
        String human = switch (pluginType == null ? "" : pluginType.toUpperCase()) {
            case "SIGNATURE" -> "未配置签名提供者";
            case "WATERMARK" -> "未配置水印提供者";
            case "CONVERTER" -> "未配置格式转换器";
            case "NOTIFY_CHANNEL" -> "未配置通知通道";
            case "IMPORT_VALIDATOR" -> "未配置导入校验器";
            case "MD_PROVIDER" -> "未配置主数据提供者";
            default -> "未配置所需扩展";
        };
        return human + "（需要在 sys_plugin 里登记一条 " + pluginType
                + " 类型的插件并指向可用实现）";
    }

    /** Dependencies that are missing or disabled. */
    private List<String> missingDependencies(SysCapability cap, long tenantId) {
        List<String> deps = splitCodes(cap.getDependsOn());
        if (deps.isEmpty()) {
            return List.of();
        }
        List<SysCapability> found = capabilityMapper.selectList(Wrappers.<SysCapability>lambdaQuery()
                .eq(SysCapability::getTenantId, tenantId)
                .eq(SysCapability::getDeletedAt, 0L)
                .in(SysCapability::getCapCode, deps));
        Map<String, Boolean> enabledByCode = new LinkedHashMap<>();
        for (SysCapability d : found) {
            enabledByCode.put(d.getCapCode(), Boolean.TRUE.equals(d.getEnabled()));
        }
        List<String> missing = new ArrayList<>();
        for (String d : deps) {
            if (!Boolean.TRUE.equals(enabledByCode.get(d))) {
                missing.add(d);
            }
        }
        return missing;
    }

    /** depends_on 是逗号分隔字符串。去掉空白与空段，避免 "A, B" 里 B 前有空格就匹配不上 */
    static List<String> splitCodes(String csv) {
        if (!StringUtils.hasText(csv)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String s : csv.split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static String nvl(String v, String dft) {
        return StringUtils.hasText(v) ? v : dft;
    }
}
