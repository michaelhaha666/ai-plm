package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseTimeEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 异步转换任务（预览/缩略图/出版级产物的生产线）。对应 {@code sys_conversion_job} 表。
 *
 * <p>★ <b>{@code UNSUPPORTED} 与 {@code FAILED} 必须分开，这是本表最容易做错的地方</b>：
 * <ul>
 *   <li>{@code UNSUPPORTED} = <b>没有装能处理这个格式的转换器</b>。
 *       用户看到的应该是"当前没有 STEP 转换器"，
 *       修法是去某个插件的 {@code supported_keys} 里加上 STEP —— 是<b>配置问题</b>。</li>
 *   <li>{@code FAILED} = 转换器跑了但出错了。用户看到的应该是"转换失败"，
 *       修法是看日志 —— 是<b>故障问题</b>。</li>
 * </ul>
 * 把两者合并成 FAILED 的后果是：运维去查日志查半天，而其实只是没装插件。
 * 所以路由失败时**在插入阶段就**直接写 UNSUPPORTED，不要先写 FAILED 再指望人去看 error_message。
 *
 * <p>上传请求必须立刻返回：本表就是那个"立刻返回的东西"。
 * 上传接口只做「存文件 + 插一条 PENDING」，真正的转换由后台消费。
 * {@code uk_conv_job(source_file_id, target_format, purpose)} 让重复上传同一份文件
 * 不会排两遍队 —— 这是幂等性的落点，别在应用层再判一次。
 *
 * <p>本表<b>没有 deleted_at</b>：作业跑完是历史记录，不是可以"停用"的业务对象。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_conversion_job")
public class SysConversionJob extends BaseTimeEntity {

    /** 源文件 → vault_file（NOT NULL） */
    private Long sourceFileId;

    /** PDF/GLTF/JT/SVG/PNG（NOT NULL） */
    private String targetFormat;

    /** PREVIEW=轻量预览 / THUMBNAIL=缩略图 / PUBLISH=出版级（NOT NULL） */
    private String purpose;

    /** 命中的转换器；NULL=尚未路由（或无可路由插件） */
    private String pluginCode;

    /** 产物回填目标：DOC_ITERATION/PART_ITERATION */
    private String ownerType;

    /** 对应列 owner_id */
    private Long ownerId;

    /** 转换产物 → vault_file */
    private Long outputFileId;

    /** PENDING/RUNNING/DONE/FAILED/SKIPPED/UNSUPPORTED（NOT NULL） */
    private String state;

    /** 对应列 priority（NOT NULL） */
    private Integer priority;

    /** 对应列 try_count（NOT NULL） */
    private Integer tryCount;

    /** 对应列 duration_ms */
    private Integer durationMs;

    /** 对应列 error_message */
    private String errorMessage;

    /** 对应列 requested_by */
    private Long requestedBy;

    /** 对应列 started_at */
    private java.time.LocalDateTime startedAt;

    /** 对应列 finished_at */
    private java.time.LocalDateTime finishedAt;
}
