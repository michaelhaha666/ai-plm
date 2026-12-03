package com.aiplm.plm.core.spi;

/** 转换产物 */
public record ConvertedFile(
        byte[] content,
        String fileName,
        String mimeType
) {
}
