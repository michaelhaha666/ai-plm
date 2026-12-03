package com.aiplm.plm.core.job;

import com.aiplm.plm.core.cluster.ClusterLockService;
import com.aiplm.plm.core.service.ConversionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 转换队列的<b>消费者</b> —— 把 {@code sys_conversion_job} 里躺着的
 * {@code PENDING} 任务真正跑起来。
 *
 * <p>消费者逻辑（{@link ConversionService#processPending}）早就写好了，
 * 缺的只是"有人定期喊它"。本类补的就是这一层。设计上有三条腿，
 * 缺任何一条都会在不同场景下露出问题：
 *
 * <ol>
 *   <li><b>轮询（{@link #pollPending}）——兜底与自愈。</b>
 *       每 5 秒扫一次待处理队列。它保证的是：进程重启后遗留在库里的任务会被捡起来、
 *       上一次触发丢了（线程池拒绝、异常）也不会永久卡住。
 *       没有它，整个链路就完全依赖"事件必须送达"这个假设 —— 而异步链路里
 *       丢事件是常态而不是异常。</li>
 *   <li><b>事件（{@link #onSubmitted}）——低延迟。</b>
 *       光有轮询的话，用户上传后最多要等一个轮询周期才看到预览；
 *       而且"等 0.2 秒"和"等 5 秒"是两种体验。上传成功即刻踢一脚，
 *       把常见路径的延迟压到最低。</li>
 *   <li><b>僵尸回收（{@link #recoverStale}）——兜住"进程死在半路"。</b>
 *       任务被抢占后状态是 {@code RUNNING}，而 {@code processPending} 只捞
 *       {@code PENDING}。进程若被 kill -9 / OOM 杀掉，那行就永远停在 {@code RUNNING}，
 *       <b>谁都不会再看它一眼</b> —— 表现为"预览一直转圈、重启也没用
 *       （重启后它仍不是 PENDING）"。这是异步执行器最容易漏掉的一条腿。</li>
 * </ol>
 *
 * <h2>为什么只允许一个 drain 在跑</h2>
 * 轮询与事件可能同时发生（上传的瞬间恰好撞上轮询周期）。
 * {@link AtomicBoolean} 做进程内互斥，让第二个触发直接返回 ——
 * 这是<b>性能优化</b>（避免同一批任务被扫两遍），
 * 而<b>正确性</b>由 SQL 层的 CAS 抢占保证（见
 * {@code ConversionServiceImpl#runOne}）：即便两个进程同时捞到同一行，
 * 也只有一个能把 {@code PENDING} 改成 {@code RUNNING}。
 * 两层都要有：进程内互斥省掉无谓的重复扫描，CAS 才是多实例下不出错的根据。
 *
 * <h2>开关</h2>
 * {@code plm.job.conversion.enabled=false} 时本类<b>完全不注册</b>
 * （不是空转，是连定时任务都不存在）。用途有两个：把消费挪到独立进程去跑；
 * 以及测试时构造"任务只入库、不执行"的状态 —— 验证脚本的反例自证就靠它。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "plm.job.conversion.enabled", havingValue = "true", matchIfMissing = true)
public class ConversionJobWorker {

    /**
     * 集群锁名。与 {@code V1_42} 种子一一对应；改这里必须同步改迁移，
     * 否则多实例下会退化成"没有锁"（抢不到时只打 WARN，不会报错）。
     */
    static final String LOCK_DRAIN = "job:conversion:drain";
    static final String LOCK_RECOVER = "job:conversion:recover";

    /** 租约：单次 drain 最多 maxRounds 轮 × 每轮 batchSize 个任务，10 分钟足够；超出说明卡死，应允许他人接管 */
    private static final java.time.Duration DRAIN_LEASE = java.time.Duration.ofMinutes(10);
    private static final java.time.Duration RECOVER_LEASE = java.time.Duration.ofMinutes(5);

    private final ConversionService conversionService;
    private final ClusterLockService clusterLock;

    /** 进程内互斥：轮询与事件触发不并发扫描 */
    private final AtomicBoolean draining = new AtomicBoolean(false);

    @Value("${plm.job.conversion.batch-size:20}")
    private int batchSize;

    /** 单次触发最多连续跑几轮。防止持续上传时一个消费者长期占住调度线程 */
    @Value("${plm.job.conversion.max-rounds:20}")
    private int maxRounds;

    @Value("${plm.job.conversion.stale-timeout-minutes:30}")
    private int staleTimeoutMinutes;

    public ConversionJobWorker(ConversionService conversionService, ClusterLockService clusterLock) {
        this.conversionService = conversionService;
        this.clusterLock = clusterLock;
    }

    /**
     * 兜底轮询。
     *
     * <p>用 {@code fixedDelay} 而不是 {@code fixedRate}：前者是"上一轮结束后再等 5 秒"，
     * 后者是"每 5 秒起一轮（不管上一轮跑完没有）"。
     * 消费这批任务可能要跑几十秒（20 个 PDF 光栅化），
     * 用 {@code fixedRate} 会让任务在调度器里排队堆积 —— 单线程调度器上表现为
     * "任务越积越多、日志时间戳越来越落后"，而用 {@code fixedDelay} 天然不会重叠。
     *
     * <p>{@code initialDelay} 给 15 秒：让应用先把"启动期该做的事"做完
     * （Flyway 迁移、插件注册表首次加载、连接池预热）再开始消费。
     * 否则首个轮询可能撞上迁移还没跑完的时刻，报一堆"表不存在" —— 是噪声，不是问题。
     */
    @Scheduled(fixedDelayString = "${plm.job.conversion.poll-interval-ms:5000}",
            initialDelayString = "${plm.job.conversion.initial-delay-ms:15000}")
    public void pollPending() {
        drain("轮询");
    }

    /**
     * 上传后立刻踢一脚，把常见路径的延迟从"一个轮询周期"压到"一次调度"。
     *
     * <p><b>★ 为什么是 {@code @TransactionalEventListener} 而不是 {@code @EventListener}</b>：
     * {@code submit()} 是 {@code @Transactional} 的，它在事务<b>内</b>发布事件。
     * 普通 {@code @EventListener} + {@code @Async} 会让监听器在事务<b>提交前</b>
     * 就可能开始执行 —— 那时异步线程查到的是"还没有这条 PENDING 行"，
     * 于是空跑一次。后果不会报错，只是延迟变得不可预测：
     * 有时 0.1 秒出预览，有时要等下一个轮询周期。这类"时快时慢"的现象
     * 最容易被归咎于网络或机器性能，实际原因是事务边界。
     * {@code AFTER_COMMIT} 保证事件只在数据真正落库后才投递。
     *
     * <p>同理用 {@code @Async}：不异步的话，监听器会在<b>提交事件的线程</b>
     * （也就是用户的 HTTP 请求线程）上同步执行 —— 上传又变回"等转换跑完才返回"，
     * 恰好把异步执行器要解决的问题原样还回来。
     *
     * <p>{@code fallbackExecution = true}：万一将来有人去掉了 {@code submit} 上的
     * {@code @Transactional}，事件不会被静默丢弃（默认 false 时无事务就不投递，
     * 而且<b>不会有任何日志</b>）。配合 5 秒兜底轮询，这条路径最差也只是延迟变大。
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onSubmitted(ConversionSubmittedEvent event) {
        log.debug("转换任务 {} 已提交（源文件 {}），立即触发消费", event.jobId(), event.sourceFileId());
        drain("上传触发");
    }

    /**
     * 回收"卡住的" {@code RUNNING} 任务。
     *
     * <p>触发条件是"进程没能自己收尾"：{@code kill -9}、OOM、
     * 优雅停机超时被强杀。共同点是 {@code runOne} 的 {@code finally} 没执行到，
     * 状态停在 {@code RUNNING}。因为消费端只捞 {@code PENDING}，
     * 这一行从此无人问津 —— <b>重启也不会自愈</b>，这是最反直觉的一点。
     *
     * <p>阈值取 30 分钟：本项目的转换是 PDF 首帧光栅化，正常在<b>秒级</b>。
     * 阈值必须远大于正常耗时，否则会把"正在正常跑的大任务"误判成僵尸、
     * 放回队列导致同一任务被跑两遍（第二遍通常又会被唯一键或幂等逻辑挡住，
     * 但那属于运气，不该当设计）。配合 {@code maxTry} 上限，
     * 即便误判也不会无限循环。
     */
    @Scheduled(fixedDelayString = "${plm.job.conversion.recover-interval-ms:60000}",
            initialDelayString = "${plm.job.conversion.initial-delay-ms:15000}")
    public void recoverStale() {
        try {
            // ★ 这里必须加集群锁：回收动作会把"看起来卡住"的 RUNNING 放回队列，
            //   若 A 实例回收的是 B 实例上**正在跑**的任务，同一任务会被并行执行两次。
            //   租约只需覆盖一次 UPDATE，5 分钟足够；拿不到锁就等下一轮。
            clusterLock.runIfAcquired(LOCK_RECOVER, RECOVER_LEASE,
                    "recover stale>" + staleTimeoutMinutes + "min", () -> {
                        int n = conversionService.recoverStale(staleTimeoutMinutes);
                        if (n > 0) {
                            log.warn("回收了 {} 个卡在 RUNNING 的转换任务（超过 {} 分钟未收尾），已放回队列",
                                    n, staleTimeoutMinutes);
                        }
                    });
        } catch (Exception e) {
            // 回收失败不该影响轮询：两条腿互相独立，一条断了另一条还能工作
            log.error("僵尸任务回收失败", e);
        }
    }

    /**
     * 把队列尽量抽干。
     *
     * <p>循环条件用 {@code n < batchSize} 判定"队列已空"：拿到一批不满的，
     * 说明后面没有了，可以收工。反之说明可能还有，接着取。
     * 加 {@code maxRounds} 上限是为了不让持续上传把消费者钉死在这里 ——
     * 单线程调度器上，一个长期不返回的任务会挡住所有其他定时任务。
     */
    private void drain(String trigger) {
        if (!draining.compareAndSet(false, true)) {
            log.debug("已有消费者在运行，本次「{}」跳过（正确性由 SQL 层 CAS 抢占保证）", trigger);
            return;
        }
        try {
            // ★ 集群锁把"进程内互斥"扩展到"集群内互斥"。
            //   没有它也不会跑错（runOne 有 SQL CAS），但每个实例都会扫同一批任务：
            //   在 5 秒轮询 × N 个实例下，空扫描的 DB 压力是线性增长的，
            //   而队列本来就只需要一个消费者。
            boolean ran = clusterLock.runIfAcquired(LOCK_DRAIN, DRAIN_LEASE, "drain:" + trigger, () -> {
                int total = 0;
                for (int round = 1; round <= maxRounds; round++) {
                    int n = conversionService.processPending(batchSize);
                    total += n;
                    if (n < batchSize) {
                        break;
                    }
                    log.debug("「{}」第 {} 轮取满 {} 个，继续", trigger, round, n);
                }
                if (total > 0) {
                    log.info("转换队列「{}」本轮处理 {} 个任务", trigger, total);
                }
            });
            if (!ran) {
                log.debug("「{}」未取得集群锁 {}，由其他实例消费", trigger, LOCK_DRAIN);
            }
        } catch (Exception e) {
            // processPending 内部对每个任务都做了 try/catch，走到这里说明是
            // 更外层的故障（连查询都失败了）。记下来，等下一轮轮询重试 ——
            // 绝不向上抛：抛出去会被线程池的默认异常处理器吞掉或刷屏。
            log.error("处理转换队列时发生外层异常（{}）", trigger, e);
        } finally {
            draining.set(false);
        }
    }
}
