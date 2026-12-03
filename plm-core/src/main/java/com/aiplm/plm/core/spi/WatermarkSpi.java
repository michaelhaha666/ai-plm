package com.aiplm.plm.core.spi;

/**
 * 水印扩展点。
 *
 * <p><b>水印不是"在 PDF 上盖个字"这么简单</b>，实现方式差别很大且各有代价：
 * 服务端预渲染（改文件本身，安全但产生新版本）、
 * 前端叠加（不改文件，但下载走的通道绕过了它）、
 * PDF 图层（介于两者之间）。接口只声明"给一份内容加上水印，返回新内容"，
 * 由实现自己决定代价如何承担 —— 注册表的 {@code config_json} 让客户能选。
 *
 * <p>★ 与水印能力相关的一条产品决策：<b>关闭水印能力后，历史配置必须保留</b>。
 * 这不是实现细节而是需求：水印策略里有大量参数（文案模板、透明度、位置、
 * 是否含用户名），客户"临时关掉看看效果"是常见操作，
 * 关掉就把配置删了 —— 那就没人敢关。所以关的是"是否生效"，
 * 不是"有没有配置"。见 {@code AccessPolicyService} 对 {@code capabilityCode} 的处理。
 */
public interface WatermarkSpi extends PlmSpi {

    /**
     * 加水印。
     *
     * @param content  原始内容
     * @param metaJson 水印参数（文案模板、透明度、位置、用户名、时间）
     * @return 加水印后的内容
     */
    byte[] apply(byte[] content, String metaJson) throws Exception;
}
