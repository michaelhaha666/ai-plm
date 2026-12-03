package com.aiplm.plm.core.dto;

/**
 * 生成出的打印件（UC-DOC-06 AC-4）。
 *
 * <p>{@code watermarkText} 一栏要回给界面：受控打印的值一半在"文件能不能下载"，
 * 另一半在"这张纸上写的是谁的名字"。只给一个 fileId，使用者无法在打印前确认
 * 水印内容是对的 —— 而水印写错了（比如写了别人的名字）这份打印件就失去了追溯意义。
 */
public record PrintFileVO(
        Long printRequestId,
        String reqNo,
        /** 打印件在文件仓库里的 id，用 /api/files/{id} 下载 */
        Long fileId,
        String fileName,
        Long fileSize,
        /** 是否真的叠上了水印（水印能力被关掉时为 false —— 那时是"什么都不加"，不能谎报） */
        boolean watermarkApplied,
        String watermarkText,
        /** 本次生成的依据：源文件名 + 是不是转换产物 */
        String sourceFileName,
        boolean fromConvertedPdf
) {
}
