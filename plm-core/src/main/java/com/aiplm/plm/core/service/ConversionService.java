package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ConversionJobVO;
import com.aiplm.plm.core.dto.ConversionQueueStats;
import com.aiplm.plm.core.dto.ConversionRescanResultVO;
import com.aiplm.plm.core.dto.SubmitConversionCmd;

import java.util.List;

/**
 * 异步转换队列（预览 / 缩略图 / 出版级产物）。
 *
 * <p>★ <b>这里最重要的一个判断是：{@code UNSUPPORTED} 与 {@code FAILED} 不能合并。</b>
 * <ul>
 *   <li>{@code UNSUPPORTED} = <b>没装能处理这个格式的插件</b>。用户看到的是
 *       "当前没有 STEP 转换器"，修法是去某个插件的 {@code supported_keys} 里加上 STEP
 *       —— 这是<b>配置问题</b>。</li>
 *   <li>{@code FAILED} = 插件跑了但报错。用户看到的是"转换失败"，修法是看日志
 *       —— 这是<b>故障问题</b>。</li>
 * </ul>
 * 合并成 FAILED 的后果：运维去翻半天日志，而其实只是没装插件。
 * 更糟的是它会掩盖"这个系统到底支不支持 STEP"这个产品问题。
 *
 * <p>★ <b>路由判定在"提交阶段"完成，不在消费阶段。</b>
 * 因为提交阶段就知道有没有插件，此时写入 UNSUPPORTED 是一次纯本地写，
 * 而把它推到消费阶段只会让用户先看到一个转圈、再看到一个失败。
 * 立即给出确定的答案，比"稍后告诉你不行"好得多。
 *
 * <p>★ <b>上传请求必须立即返回</b>：{@link #submit} 只做三件事 ——
 * 校验源文件、路由判定、插一行记录。真正的转换由后台消费者做。
 * 这是验收 7 的前半句（"上传 PDF → 异步生成预览，上传请求立即返回"）。
 */
public interface ConversionService {

    // ---------------- 任务状态 ----------------
    // ★ 状态常量放在接口而不是实现类里：判定的地方不止一处
    //   （worker、预览、统计、以及「转换好了没」的回填），而它们拿到的都是
    //   ConversionService 类型。放实现类里会让每个判定方被迫依赖具体实现类，
    //   于是有一天出现第二份 `"SUCCEEDED"` 这种自造常量时没人发现它永远不为真。
    String ST_PENDING = "PENDING";
    String ST_RUNNING = "RUNNING";
    String ST_DONE = "DONE";
    String ST_FAILED = "FAILED";
    String ST_UNSUPPORTED = "UNSUPPORTED";

    /**
     * 提交一个转换任务。幂等：同一（源文件, 目标格式, 用途）只会有一条记录
     * （{@code uk_conv_job}），重复提交返回已有那条，不会再排一次队。
     *
     * @return 任务视图。{@code state=UNSUPPORTED} 时 {@code hint} 里有人话说明
     */
    ConversionJobVO submit(SubmitConversionCmd cmd);

    /**
     * 上传即入队（UC-DOC-08 AC-1）：文件存下来这一刻就排预览任务。
     *
     * <p><b>为什么不在这里抛异常</b>：调用方是文件上传。排队失败不该把上传变成失败 ——
     * 文件已经存好了，只是没提前转。返回 null 表示"这份不需要/不适合现在转"。
     */
    ConversionJobVO enqueueForPreview(Long sourceFileId);

    /**
     * Same as {@link #enqueueForPreview} but for a user who is waiting for the preview: the job runs at
     * normal priority, and a job already queued by an upload is moved up to it.
     */
    ConversionJobVO requestPreview(Long sourceFileId);

    /** 查任务 */
    ConversionJobVO get(Long jobId);

    /** 按产物归属查询（文档详情页问"我的预览好了没"） */
    List<ConversionJobVO> listByOwner(String ownerType, Long ownerId);

    /** 消费者：取一批待处理任务并执行。返回本次实际处理条数（0 表示队列空） */
    int processPending(int batchSize);

    /**
     * 回收卡在 {@code RUNNING} 超过 threshold 的任务，放回 {@code PENDING}。
     *
     * <p>为什么必须有这个方法：{@code processPending} 只捞 {@code PENDING}，
     * 而一个被抢占后状态即为 {@code RUNNING} 的任务若因进程被强杀
     * （{@code kill -9} / OOM / 停机超时）没能走到收尾，那一行会
     * <b>永远停在 RUNNING 且重启也不自愈</b>。这是异步执行器最容易漏掉的一条腿。
     *
     * <p>它是<b>跨租户</b>的（与 {@link #processPending} 一致）：后台消费者不属于
     * 任何请求上下文，逐条从任务行还原租户 —— 因此这里绝不能加
     * {@code tenant_id = TenantContext.get()} 条件，那会把回收范围缩到租户 1。
     *
     * @param timeoutMinutes 判定僵死的阈值；正常转换是秒级，此值应远大于正常耗时
     * @return 被回收的任务条数
     */
    int recoverStale(int timeoutMinutes);

    /** 当前租户的队列状态快照（运维可见性，见 {@code ConversionQueueStats}） */
    ConversionQueueStats stats();

    /** 重试一个失败/不支持的任务（装好插件后调它，不必重新上传） */
    ConversionJobVO retry(Long jobId);

    /**
     * 批量重扫：把一批处于 {@code UNSUPPORTED} / {@code FAILED} 的历史任务重新路由并排回队列。
     *
     * <p>★ 为什么必须有批量入口：{@link #retry} 一次只能救一个任务，
     * 而"没装 STEP 转换器"这类配置问题通常是<b>成片</b>的 ——
     * 装好插件之后，运维要救的是之前积累的几百条历史任务，
     * 逐条点重试等于"装好了插件，预览还是一片空白"，
     * 而这个现象看上去跟没装一模一样。
     *
     * <p>★ 重扫会<b>重新路由</b>（与 {@link #retry} 同一条纪律）：
     * 沿用上次的路由结论，UNSUPPORTED 的任务永远回不来。
     * 因此本次仍然没有可用转换器的任务，会被明确记为
     * {@code stillUnsupported} 计数回出去 —— 不说清楚"还有 N 条救不了"，
     * 运维会以为重扫全成功了。
     *
     * @param states   要重扫的状态（默认 UNSUPPORTED + FAILED）
     * @param targetFormat 可选：只扫某个目标格式（如只扫 PDF）
     * @param limit    单次最多处理条数（防止一次点下去把队列撑爆）
     */
    ConversionRescanResultVO rescan(List<String> states, String targetFormat, int limit);
}
