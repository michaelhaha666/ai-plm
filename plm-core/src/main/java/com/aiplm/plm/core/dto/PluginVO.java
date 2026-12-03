package com.aiplm.plm.core.dto;

/**
 * 一个插件注册项。
 *
 * <p>{@code resolvable} 由服务端实际解析 {@code implRef} 得出 ——
 * 注册表里有这条记录，不等于 Spring 容器里真有这个 Bean。
 * 不给出这一列的话，"插件配了但不生效"要等运行时第一个请求失败才发现。
 *
 * <p>{@code supportedKeys} 既是路由依据也是能力地图：一个转换器插件写着
 * {@code pdf,dwg,step}，就意味着这三种文件有预览路子；缺哪种哪种就报 UNSUPPORTED。
 * 运维想知道"上位机截图格式 tif 支持吗"，看这一列即可。
 *
 * <p>{@code hasSecret}：只回"有没有配密钥"，绝不回密钥本身。
 * 与 {@code sys_external_system.auth_secret} 同款纪律（密文引用，不回读）。
 */
public record PluginVO(
        Long id,
        String pluginCode,
        /** CONVERTER / SIGNATURE / NOTIFY_CHANNEL / WATERMARK / IMPORT_VALIDATOR / MD_PROVIDER */
        String pluginType,
        String name,
        String implRef,
        Boolean resolvable,
        String supportedKeys,
        java.util.List<String> supportedKeyList,
        Integer priority,
        Boolean builtin,
        Boolean enabled,
        Boolean hasSecret,
        String configJson,
        String description
) {
}
