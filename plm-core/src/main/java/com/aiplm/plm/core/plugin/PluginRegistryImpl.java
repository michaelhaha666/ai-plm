package com.aiplm.plm.core.plugin;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.domain.SysPlugin;
import com.aiplm.plm.core.mapper.SysPluginMapper;
import com.aiplm.plm.core.spi.PluginKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Resolves plugins registered in {@code sys_plugin} to their implementations. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PluginRegistryImpl implements PluginRegistry {

    private final SysPluginMapper pluginMapper;
    private final ApplicationContext ctx;

    @Override
    public <T> Optional<Resolved<T>> resolve(String pluginType, String key, Class<T> spiType) {
        for (SysPlugin p : enabledRows(pluginType)) {
            // key 为 null = 不按能力键筛（调用方只想要"这个类型下优先级最高的那个"）
            if (key != null && !PluginKeys.supports(p.getSupportedKeys(), key)) {
                continue;
            }
            Optional<T> impl = instantiate(p, spiType);
            if (impl.isPresent()) {
                return Optional.of(new Resolved<>(p.getPluginCode(), impl.get()));
            }
            // 命中了登记但解析不出实现 —— 继续试下一个，但留下日志。
            // 不直接报错，是因为"优先级最高的那个插件坏了"不应该让整个功能不可用，
            // 而应该降级到次优先级的实现（前提是客户登记了备选）。
            log.warn("插件 {} ({}) 命中但实现无法解析：impl_ref={}",
                    p.getPluginCode(), p.getPluginType(), p.getImplRef());
        }
        return Optional.empty();
    }

    @Override
    public <T> Optional<Resolved<T>> resolve2(String pluginType, String sourceKey, String targetKey,
                                              Class<T> spiType) {
        for (SysPlugin p : enabledRows(pluginType)) {
            if (sourceKey != null && !PluginKeys.supports(p.getSupportedKeys(), sourceKey)) {
                continue;
            }
            if (targetKey != null && !targetsHit(p, targetKey)) {
                continue;
            }
            Optional<T> impl = instantiate(p, spiType);
            if (impl.isPresent()) {
                return Optional.of(new Resolved<>(p.getPluginCode(), impl.get()));
            }
            log.warn("插件 {} ({}) 命中 {} → {} 但实现无法解析：impl_ref={}",
                    p.getPluginCode(), p.getPluginType(), sourceKey, targetKey, p.getImplRef());
        }
        return Optional.empty();
    }

    /**
     * 目标格式是否落在登记范围内。
     *
     * <p>没填 {@code supportedTargets} 视为"不限" —— 这是给既有登记留的后路：
     * 历史上只有单目标插件，让它们全部补一遍目标列既不现实，也没有信息增量。
     */
    private boolean targetsHit(SysPlugin p, String targetKey) {
        if (!StringUtils.hasText(p.getSupportedTargets())) {
            return true;
        }
        return PluginKeys.supports(p.getSupportedTargets(), targetKey);
    }

    @Override
    public boolean hasProvider(String pluginType, String key) {
        for (SysPlugin p : enabledRows(pluginType)) {
            if (key != null && !PluginKeys.supports(p.getSupportedKeys(), key)) {
                continue;
            }
            if (tryResolveClass(p) != null) {
                return true;
            }
        }
        return false;
    }

    @Override
    public List<PluginView> list(String pluginType) {
        long tenantId = TenantContext.get();
        List<SysPlugin> rows = pluginMapper.selectList(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, tenantId)
                .eq(SysPlugin::getDeletedAt, 0L)
                .eq(StringUtils.hasText(pluginType), SysPlugin::getPluginType,
                        pluginType == null ? null : pluginType.toUpperCase())
                .orderByAsc(SysPlugin::getPluginType)
                .orderByAsc(SysPlugin::getPriority));

        List<PluginView> out = new ArrayList<>(rows.size());
        for (SysPlugin p : rows) {
            Class<?> c = tryResolveClass(p);
            out.add(new PluginView(
                    p.getId(), p.getPluginCode(), p.getPluginType(), p.getName(),
                    p.getImplRef(), p.getSupportedKeys(), p.getSupportedTargets(), p.getPriority(),
                    p.getBuiltin(), p.getEnabled(), p.getDescription(),
                    c != null,
                    c == null ? "impl_ref 指向的实现不存在："
                            + (StringUtils.hasText(p.getImplRef())
                            ? p.getImplRef() : "(未填写 impl_ref)") : null));
        }
        return out;
    }

    @Override
    public Set<String> availablePluginTypes() {
        List<SysPlugin> rows = pluginMapper.selectList(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getEnabled, true)
                .eq(SysPlugin::getDeletedAt, 0L));
        Set<String> ready = new LinkedHashSet<>();
        for (SysPlugin p : rows) {
            if (p.getPluginType() == null || tryResolveClass(p) == null) {
                continue;
            }
            ready.add(p.getPluginType().toUpperCase());
        }
        return ready;
    }

    // ------------------------------------------------------------------

    /** Enabled plugins of one type, lowest priority number first. */
    private List<SysPlugin> enabledRows(String pluginType) {
        if (!StringUtils.hasText(pluginType)) {
            return List.of();
        }
        List<SysPlugin> rows = pluginMapper.selectList(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginType, pluginType.toUpperCase())
                .eq(SysPlugin::getEnabled, true)
                .eq(SysPlugin::getDeletedAt, 0L)
                .orderByAsc(SysPlugin::getPriority));
        // orderBy 已在 SQL 里做了，这里再按 priority 稳排一次，是为了"同 priority 时
        // 顺序稳定"。顺序不稳会让 tools/list 那类接口每次返回不同顺序，
        // 打掉模型侧的 prompt 缓存命中（这条在 docs/03 里已经踩过）。
        rows.sort(Comparator.comparing(SysPlugin::getPriority,
                Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SysPlugin::getPluginCode, Comparator.nullsLast(Comparator.naturalOrder())));
        return rows;
    }

    @Override
    public <T> Optional<T> implOf(String pluginCode, Class<T> spiType) {
        if (!StringUtils.hasText(pluginCode)) {
            return Optional.empty();
        }
        SysPlugin p = pluginMapper.selectOne(Wrappers.<SysPlugin>lambdaQuery()
                .eq(SysPlugin::getTenantId, TenantContext.get())
                .eq(SysPlugin::getPluginCode, pluginCode.trim())
                .eq(SysPlugin::getDeletedAt, 0L)
                .last("LIMIT 1"));
        // ★ 不检查 enabled：配置页要对"停用中的那条"也能测通，
        //   否则运维只能"先启用再测、测完再停"——中间那段时间它是真的在服务请求。
        return p == null ? Optional.empty() : instantiate(p, spiType);
    }

    @SuppressWarnings("unchecked")
    private <T> Optional<T> instantiate(SysPlugin p, Class<T> spiType) {
        Object bean = resolveBean(p);
        if (bean == null) {
            return Optional.empty();
        }
        if (!spiType.isInstance(bean)) {
            log.warn("插件 {} 的实现 {} 不是 {} 的实例，跳过",
                    p.getPluginCode(), bean.getClass().getName(), spiType.getSimpleName());
            return Optional.empty();
        }
        return Optional.of((T) bean);
    }

    /**
     * Finds the implementation by bean name first, then by class name; returns null when it is not
     * installed.
     */
    private Object resolveBean(SysPlugin p) {
        if (!StringUtils.hasText(p.getImplRef())) {
            return null;
        }
        String ref = p.getImplRef().trim();
        // 1) Spring Bean 名（推荐路径：实现可以注入依赖）
        try {
            Object bean = ctx.getBean(ref);
            if (bean != null) {
                return bean;
            }
        } catch (Exception ignored) {
            // 不是 Bean 名，继续走类名
        }
        // 2) 全限定类名：无参构造
        Class<?> c = tryResolveClass(p);
        if (c == null) {
            return null;
        }
        try {
            return c.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            log.warn("插件 {} 的实现 {} 无法实例化：{}", p.getPluginCode(), ref, e.toString());
            return null;
        }
    }

    private Class<?> tryResolveClass(SysPlugin p) {
        if (!StringUtils.hasText(p.getImplRef())) {
            return null;
        }
        String ref = p.getImplRef().trim();
        if (ctx.containsBean(ref)) {
            return ctx.getType(ref);
        }
        try {
            return Class.forName(ref, false, getClass().getClassLoader());
        } catch (Throwable t) {
            return null;
        }
    }
}
