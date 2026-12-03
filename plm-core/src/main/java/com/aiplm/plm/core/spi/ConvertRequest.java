package com.aiplm.plm.core.spi;

/**
 * 转换请求。{@code targetFormat} 与 {@code purpose} 一起决定走哪个插件：
 * 同一份 DWG 转 PDF（预览）和转 PDF（出版级）可能由不同插件处理，
 * 因为质量与依赖完全不同。
 */
public record ConvertRequest(
        Long sourceFileId,
        String sourceFileName,
        String sourceExt,
        byte[] content,
        String targetFormat,
        String purpose,
        /** {@code sys_plugin.config_json} 解析后的参数，插件自己的私有约定 */
        String configJson
) {
}
