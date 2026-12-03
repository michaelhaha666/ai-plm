package com.aiplm.plm.core.dto;

/**
 * 预览的前置判断结果（P1.5 在线预览 / 密级与水印）。
 *
 * <p>★ 接口先给"能不能预览、为什么不能"，再给内容把/不许 integrable 原因写清楚：
 * 预览失败的四种真实原因（**没有文件** / **转换还没跑完** / **没有注册转换器** /
 * **密级不够**）在用户看来完全一样 —— 都是一个打不开的空白区域。
 * 不分清楚，运维就得靠猜，而最常见的错误猜测是"文件坏了"。
 *
 * @param ready           当前是否有可直接预览的内容
 * @param needsConversion 是否需要转换（源是 office/CAD，浏览器打不开）
 * @param conversionState 最近一次转换任务状态：PENDING/RUNNING/SUCCEEDED/FAILED/UNSUPPORTED/无（null）
 * @param conversionNote  不可转换时的原因（没有注册该格式的转换器）
 * @param watermarkText   本次预览叠加的水印文案；null = 不加水印
 */
public record DocPreviewVO(
        Long docId,
        Long revisionId,
        Long fileId,
        String fileName,
        String mimeType,
        String format,
        boolean ready,
        boolean needsConversion,
        String conversionState,
        String conversionNote,
        String watermarkText,
        boolean permitted,
        String note
) {
}
