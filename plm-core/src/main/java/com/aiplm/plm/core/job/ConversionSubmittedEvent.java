package com.aiplm.plm.core.job;

/**
 * 「刚提交了一个转换任务」的领域事件。
 *
 * <p><b>为什么用事件，而不是 {@code ConversionServiceImpl} 直接调用 worker</b>：
 * 那样会形成 {@code ConversionServiceImpl → ConversionJobWorker →
 * ConversionService} 的依赖环（worker 需要 service 去消费，service 需要 worker 去触发）。
 * 用 {@code @Lazy} 或 {@code ObjectProvider} 能解开这个环，但代价是"谁依赖谁"
 * 从此变成一件需要推理的事。事件把关系反过来：提交方只声明"发生了一件事"，
 * 谁关心谁去听。
 *
 * <p>它还带来一个更实际的收益 —— <b>触发与消费解耦之后，
 * "关掉自动消费"变成一行配置</b>（{@code plm.job.conversion.enabled=false}
 * 只让 worker 不注册），而提交路径完全不受影响，任务照样入库。
 * 这正是验证脚本用来做反例自证的手段：同一个 jar、同样上传，
 * 开关关掉时任务停在 PENDING，打开时自动跑完。
 *
 * @param jobId      刚入库的任务 id（目前只用于日志定位）
 * @param sourceFileId 源文件 id，便于日志一眼看出是哪个文件
 */
public record ConversionSubmittedEvent(long jobId, long sourceFileId) {
}
