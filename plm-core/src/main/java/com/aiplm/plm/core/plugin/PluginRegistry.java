package com.aiplm.plm.core.plugin;

import java.util.Optional;

/**
 * 插件注册表：把 {@code sys_plugin} 里的登记行解析成真正的实现对象。
 *
 * <p><b>它存在的唯一理由是"换实现不改代码"</b>：
 * 客户从"用 LibreOffice 转 PDF"换成"用某商业转换服务"时，
 * 期望的动作是改一行 {@code impl_ref}，不是让我们发一个版本。
 *
 * <p>★ <b>不缓存，每次读库</b>。这是一个刻意的取舍，理由值得写下来：
 * 缓存插件解析结果能省几次查询，但会引入"加了插件不生效、要重启"的现象 ——
 * 而那个现象正是这套扩展机制要消灭的东西（见 P1.5 验收 3：插入一行配置，
 * 功能立即出现，不重启）。如果这里缓存，同一个项目里就会有两种行为：
 * 视图不重启就生效、插件要重启，客户记不住哪个是哪个。
 * 统一为"配置改了就生效"，代价是每次路由一次索引查询（{@code idx_plugin_route}）——
 * 这个代价在 PLM 的调用频度下可以忽略。
 *
 * <p>{@code impl_ref} 的解析顺序：
 * <ol>
 *   <li>Spring 容器里按 Bean 名取（推荐 —— 实现能注入依赖）；</li>
 *   <li>取不到则按全限定类名反射无参构造（适合无依赖的纯函数式实现）；</li>
 *   <li>都失败 → {@code resolvable = false}，<b>不算异常</b>，
 *       在 {@code listPlugins} 里如实回报，让配置错误看得见。</li>
 * </ol>
 * 第 3 条与 "启用签名能力但没有签名插件" 是同一类情形：
 * 环境没就绪是正常状态，不是程序错误。
 */
public interface PluginRegistry {

    /**
     * 按"扩展点类型 + 能力键"路由到一个实现。
     *
     * @param pluginType 六类之一（CONVERTER / SIGNATURE / NOTIFY_CHANNEL / WATERMARK /
     *                   IMPORT_VALIDATOR / MD_PROVIDER）
     * @param key        能力键（例如转换的目标格式 {@code pdf} / {@code step}）；
     *                   为 null 表示"不按能力键筛，只按类型取优先级最高者"
     * @return 命中的实现 + 它的登记编码；没有任何可用实现时返回空 ——
     *         <b>返回空而不是抛异常</b>，因为"没装插件"是调用方需要优雅处理的状态
     */
    <T> Optional<Resolved<T>> resolve(String pluginType, String key, Class<T> spiType);

    /**
     * 按「源 → 目标」双键路由（给"同一输入多种输出"的插件用，如 STEP→glTF 与 STEP→JT）。
     *
     * <p>{@code targetKey} 为 null 时退化为 {@link #resolve}（不限制输出 —— 老行为）。
     *
     * <p>★ <b>为什么不是把它塞进 {@code supportedKeys} 里写成 "step:glb"</b>：
     * 那样做会让"这个插件能读 step"这个最常用、也最该复用的事实藏进一个组合键里，
     * 只有知道目标的人才查得到；而能力的用途之一恰恰是<b>告诉别人这台机器能读什么</b>。
     * 两列各管一件事，查询条件从 "key in keys" 变成 "key in keys and target in targets"。
     *
     * @param sourceKey 输入侧能力键（源格式）；null = 不按输入筛
     * @param targetKey 输出侧能力键（目标格式）；null = 不按输出筛
     */
    <T> Optional<Resolved<T>> resolve2(String pluginType, String sourceKey, String targetKey,
                                       Class<T> spiType);

    /**
     * 命中结果。
     *
     * <p><b>为什么要连登记编码一起回，而不是只回实现对象</b>：
     * 调用方几乎总要把"用了哪个插件"记下来（转换任务表就有 {@code plugin_code} 列）。
     * 只回实例的话，调用方会去猜编码 —— 而"猜"就是按 Bean 名反查、
     * 取列表第一个之类必然出错的写法。把编码和实现一起给出，
     * 是从根上不让那个错误发生。
     */
    record Resolved<T>(String pluginCode, T impl) {
    }

    /** 是否至少有一个可解析的实现（用于能力自检与前端提示） */
    boolean hasProvider(String pluginType, String key);

    /**
     * 按<b>登记编码</b>精确取实现，不走路由。
     *
     * <p><b>为什么需要</b>：路由是按"能力键 + 优先级"挑一个，挑出来的未必是问的那条。
     * 模型配置页要对"用户正在改的这一条"做连通性测试 —— 如果测试实际打到了另一条
     * （优先级更高的备选模型），就会得出"配置没问题"的结论，而真正在用的那条是坏的。
     * 这种"测了别人"的错误比测不通更危险，因为它给的是绿灯。
     *
     * <p>返回空 = 登记不存在 / 已停用 / impl_ref 解析不出来，调用方分别给出不同提示。
     */
    <T> java.util.Optional<T> implOf(String pluginCode, Class<T> spiType);

    /**
     * 哪些扩展点类型当前"至少有一个可解析的启用实现"。
     *
     * <p>一次查询给出全部类型，供 {@code CapabilityService.effectiveCodes()} 批量判断 ——
     * 逐个能力调 {@link #hasProvider} 会让热路径变成 N 次查询。
     *
     * <p>返回的是<b>类型</b>集合（CONVERTER / SIGNATURE / …），不是插件编码：
     * 调用方问的是"这类扩展点有没有可用实现"，不是"具体用的是哪一个"。
     */
    java.util.Set<String> availablePluginTypes();

    /** 该扩展点下全部登记项（含不可解析的，便于前端提示"配置有问题"） */
    java.util.List<PluginView> list(String pluginType);

    /** 登记项视图。{@code resolvable} 单独给出，正是为了让"配置错"与"没配置"能区分 */
    record PluginView(
            Long id,
            String pluginCode,
            String pluginType,
            String name,
            String implRef,
            String supportedKeys,
            String supportedTargets,
            Integer priority,
            Boolean builtin,
            Boolean enabled,
            String description,
            boolean resolvable,
            String resolveError
    ) {
    }
}
