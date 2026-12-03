package com.aiplm.plm.core.spi;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@code sys_plugin.supported_keys} 的匹配规则。
 *
 * <p>格式：逗号分隔的能力键，例如 {@code "pdf,dwg,step"}。比较时大小写不敏感、
 * 忽略两侧空白 —— 这些是数据录入的常见瑕疵，因为一个空格就路由不上会让人很难查。
 *
 * <p><b>空值的语义是"支持不了任何东西"，不是"支持一切"</b>：
 * 把空当通配符看起来方便，代价是"插件配漏了 keys"会表现为"路由到了错插件"，
 * 而出错信息会指向插件内部，排查方向整个跑偏。
 * 要表达"什么都能处理"请显式写 {@code *} —— 显式写的意图能被看出来，空值不能。
 */
public final class PluginKeys {

    /** 通配符：显式声明"什么都能处理" */
    public static final String WILDCARD = "*";

    private PluginKeys() {
    }

    public static Set<String> parse(String csv) {
        Set<String> out = new LinkedHashSet<>();
        if (csv == null || csv.isBlank()) {
            return out;
        }
        for (String s : csv.split(",")) {
            String k = s.trim().toLowerCase();
            if (!k.isEmpty()) {
                out.add(k);
            }
        }
        return out;
    }

    public static boolean supports(String supportedKeysCsv, String key) {
        if (key == null) {
            return false;
        }
        Set<String> keys = parse(supportedKeysCsv);
        if (keys.isEmpty()) {
            return false;
        }
        return keys.contains(WILDCARD) || keys.contains(key.trim().toLowerCase());
    }

    public static boolean supportsAny(String supportedKeysCsv, String... candidates) {
        if (candidates == null) {
            return false;
        }
        return Arrays.stream(candidates).anyMatch(c -> supports(supportedKeysCsv, c));
    }
}
