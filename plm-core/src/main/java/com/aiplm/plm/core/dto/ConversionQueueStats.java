package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 转换队列的状态快照（当前租户）。
 *
 * <p><b>为什么需要它</b>：异步执行器有一个共同的性格 —— 坏了不报错。
 * 消费者挂了，上传照样成功、页面照样打开、接口照样返回 200，
 * 唯一的症状是"预览一直不出现"。没有快照接口的话，
 * 运维要么去翻日志猜，要么连数据库查 {@code GROUP BY state}。
 *
 * <p>其中 {@code oldestPendingAt} 是<b>最关键的一个字段</b>：
 * 单看 {@code pending=5} 说明不了任何事（刚上传 5 个文件很正常），
 * 但配合"最老的那个等了 2 小时"就立刻说明消费者没在工作。
 * 只看计数不看年龄，是这类监控最常犯的错。
 *
 * @param pending         待处理（正常状态，说明有新任务在排队）
 * @param running         正在处理（长期 &gt;0 且不变，说明有任务卡住或转换极慢）
 * @param done            已成功
 * @param failed          转换器报错（需要看 errorMessage）
 * @param unsupported     没有对应转换器（需要装插件，<b>不是故障</b>）
 * @param total           总数
 * @param oldestPendingAt 最老的待处理任务的创建时间；无待处理时为 null
 */
public record ConversionQueueStats(
        long pending,
        long running,
        long done,
        long failed,
        long unsupported,
        long total,
        LocalDateTime oldestPendingAt
) {
}
