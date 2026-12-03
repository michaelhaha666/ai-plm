package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 提交一个异步转换任务。
 *
 * <p>这个接口<b>立即返回</b>（状态 PENDING），不等待转换完成 ——
 * 500MB 装配体做轻量化会占死请求线程，这正是 V1.2 把预览设计成异步产物的原因。
 *
 * <p>{@code outputFormat} 是目标格式（PDF / GLTF / JT / SVG / PNG）。
 * 有没有插件能处理它，由 {@code sys_plugin(CONVERTER).supported_keys} 决定；
 * 没有就直接置 UNSUPPORTED 并返回，不入队空转。
 */
public record SubmitConversionCmd(

        @NotNull(message = "源文件 id 不能为空")
        Long sourceFileId,

        @NotBlank(message = "目标格式不能为空")
        String targetFormat,

        /** PREVIEW / THUMBNAIL / PUBLISH，默认 PREVIEW */
        String purpose,

        /** 产物回填目标：DOC_ITERATION / PART_ITERATION */
        String ownerType,
        Long ownerId,

        Integer priority
) {
}
