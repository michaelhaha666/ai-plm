package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 异步转换任务（轻量预览）。
 *
 * <p>★ 预览是<b>异步产物</b>：上传完成即入队，产物回填后前端才认。
 * 所以这个 VO 里 {@code state} 是主角：
 * <ul>
 *   <li>{@code PENDING} 已入队，等待消费者</li>
 *   <li>{@code RUNNING} 转换中</li>
 *   <li>{@code DONE} 有产物，{@code outputFileId} 非空</li>
 *   <li>{@code FAILED} 转换器报错，看 {@code errorMessage}</li>
 *   <li>{@code UNSUPPORTED} <b>没有能处理该格式的插件</b> —— 不是错误，是"没装转换器"。
 *       这两者必须分开：报 FAILED 会让运维去查转换器日志，
 *       而真正要做的是"把 tif 加进某个插件的 supported_keys"。</li>
 * </ul>
 */
public record ConversionJobVO(
        Long id,
        Long sourceFileId,
        String targetFormat,
        /** PREVIEW / THUMBNAIL / PUBLISH */
        String purpose,
        String pluginCode,
        String ownerType,
        Long ownerId,
        Long outputFileId,
        String state,
        Integer priority,
        Integer tryCount,
        Integer durationMs,
        String errorMessage,
        LocalDateTime createdAt,
        LocalDateTime startedAt,
        LocalDateTime finishedAt,
        /** 人话解释，尤其 UNSUPPORTED 时告诉运维该怎么补 */
        String hint
) {
}
