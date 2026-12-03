package com.aiplm.plm.core.dto;

/**
 * 一个能力开关（含"能不能真开"的判定结果）。
 *
 * <p>★ 这个返回体是"做/不做落成配置，不落成代码"的对外体现。它的三个字段
 * 分别回答三个不同的问题，混在一起就会答错：
 * <ul>
 *   <li>{@code maturity} —— <b>产品层面做没做</b>：GA 已实现 / BETA 试验 /
 *       RESERVED 结构在位但代码未启用。</li>
 *   <li>{@code enabled} —— <b>本租户开没开</b>（表里的值）。</li>
 *   <li>{@code effectiveEnabled} —— <b>此刻到底有没有生效</b>：
 *       {@code enabled && maturity != RESERVED && 所有 depends_on 已启用}。</li>
 * </ul>
 * 只回一个 boolean，运维在"开了怎么没反应"时无从下手 ——
 * 到底是没实现、还是被依赖项卡住、还是别人又把它关了？
 *
 * <p>{@code dependsOnMissing} 列出尚未满足的依赖；{@code blockedReason} 是人话解释。
 * 这两项让前端能直接显示"启用失败：需要先启用 BOM_MULTI_VIEW"，
 * 而不是把 8xxxx 错误码甩给用户自己查。
 *
 * <p>★ <b>注意 {@code effectiveEnabled} 的第四个条件</b>：运行环境是否就绪。
 * "电子签章"启用了但没装签名插件时，{@code enabled=true} 而
 * {@code effectiveEnabled=false}，{@code blockedReason} 说的是
 * "未配置签名提供者"。这是刻意的 —— 抛异常会让文档页面整个 500，
 * 而用户需要的是"知道为什么没有签名"，不是"页面打不开"。
 * 前三个字段回答"产品做没做 / 开没开"，第四个回答"跑不跑得起来"。
 */
public record CapabilityVO(
        Long id,
        String capCode,
        String name,
        /** EXT / DOC / STRUCT / MD / CHG / INT / AI */
        String category,
        /** GA / BETA / RESERVED */
        String maturity,
        Boolean enabled,
        Boolean effectiveEnabled,
        /** 逗号分隔的依赖能力编码 */
        String dependsOn,
        /** 依赖里尚未启用的编码清单 */
        java.util.List<String> dependsOnMissing,
        /** 未启用的前置条件（人话，给运维看） */
        String blockedBy,
        /** 综合判断后不可用的人话原因；可用时为 null */
        String blockedReason,
        /** 运行环境依赖：需要的插件类型（sys_plugin.plugin_type）；null = 不依赖插件 */
        String requiresPluginType,
        /** 运行环境是否就绪（存在可解析的该类型插件）。不依赖插件时恒为 true */
        Boolean pluginReady,
        String configJson,
        String description,
        Integer sortOrder
) {
}
