package com.aiplm.plm.core.job;

import com.aiplm.plm.core.cluster.ClusterLockService;
import com.aiplm.plm.core.service.IntegrationService;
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
 * ERP 集成的后台腿 —— 与 {@link ConversionJobWorker} 同一套结构（理由见那边的类注释）：
 * 轮询兜底 + 提交后事件踢一脚 + 僵尸回收；另加两条定时任务：发布态扫描（UC-INT-01 AC-3）与回读（UC-INT-02）。
 *
 * <p>{@code plm.job.integration.enabled=false} 时整类不注册：验证脚本靠它构造"只入队、不派发"的状态。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "plm.job.integration.enabled", havingValue = "true", matchIfMissing = true)
public class IntegrationJobWorker {

    /**
     * 五个周期任务各有一把集群锁，名字与 {@code V1_42} 种子一一对应。
     * 单独列常量而不是就地写字符串：锁名是**跨进程协议**，
     * 拼错不会被编译发现，只会让两个实例同时执行 —— 属于"静默失效"。
     */
    static final String LOCK_DRAIN = "job:integration:drain";
    static final String LOCK_RECOVER = "job:integration:recover";
    static final String LOCK_SCAN = "job:integration:nightly-scan";
    static final String LOCK_PULL = "job:integration:pull";
    static final String LOCK_REF_INSPECT = "job:integration:ref-inspect";

    /** 夜间扫描/巡检/回读都是"全量遍历"，给足租约；超出即视为卡死，允许另一实例接管 */
    private static final java.time.Duration LONG_LEASE = java.time.Duration.ofMinutes(30);
    private static final java.time.Duration DRAIN_LEASE = java.time.Duration.ofMinutes(10);
    private static final java.time.Duration RECOVER_LEASE = java.time.Duration.ofMinutes(5);

    private final IntegrationService integrationService;
    private final ClusterLockService clusterLock;
    private final AtomicBoolean draining = new AtomicBoolean(false);

    @Value("${plm.job.integration.batch-size:50}")
    private int batchSize;

    @Value("${plm.job.integration.stale-timeout-minutes:10}")
    private int staleTimeoutMinutes;

    public IntegrationJobWorker(IntegrationService integrationService, ClusterLockService clusterLock) {
        this.integrationService = integrationService;
        this.clusterLock = clusterLock;
    }

    @Scheduled(fixedDelayString = "${plm.job.integration.poll-interval-ms:10000}",
            initialDelayString = "${plm.job.integration.initial-delay-ms:20000}")
    public void poll() {
        drain("轮询");
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onEnqueued(IntegrationEnqueuedEvent e) {
        drain("入队触发");
    }

    @Scheduled(fixedDelayString = "${plm.job.integration.recover-interval-ms:60000}",
            initialDelayString = "${plm.job.integration.initial-delay-ms:20000}")
    public void recoverStale() {
        try {
            clusterLock.runIfAcquired(LOCK_RECOVER, RECOVER_LEASE,
                    "recover sending>" + staleTimeoutMinutes + "min", () -> {
                        int n = integrationService.recoverStale(staleTimeoutMinutes);
                        if (n > 0) {
                            log.warn("回收了 {} 条卡在 SENDING 的下发，已放回队列", n);
                        }
                    });
        } catch (Exception e) {
            log.error("集成僵尸回收失败", e);
        }
    }

    /** 发布态扫描兜底：入队若因故漏掉（进程在提交后、派发前退出不影响，入队本身失败才需要它） */
    @Scheduled(cron = "${plm.job.integration.scan-cron:0 30 2 * * *}")
    public void scanReleased() {
        try {
            // 夜间全量扫描在多实例下会重复跑 N 遍（每遍都扫全部发布态版本），
            // 而且会把同一批 revision 重复入队 —— 幂等键能挡住重复下发，
            // 但 outbox 里会堆出一批永远不会被消费的行。锁在这里是必需的。
            clusterLock.runIfAcquired(LOCK_SCAN, LONG_LEASE, "nightly scanReleased", () -> {
                var r = integrationService.scanReleased();
                log.info("发布态扫描：{} 个发布态版本，补入队 {} 条", r.releasedRevisions(), r.enqueued());
            });
        } catch (Exception e) {
            log.error("发布态扫描失败", e);
        }
    }

    @Scheduled(fixedDelayString = "${plm.job.integration.pull-interval-ms:600000}",
            initialDelayString = "${plm.job.integration.pull-initial-delay-ms:60000}")
    public void pull() {
        try {
            // 回读会写文件与状态：多实例同时拉同一批数据，轻则重复下载，
            // 重则两个实例对同一 revision 的同步状态互相覆盖。
            clusterLock.runIfAcquired(LOCK_PULL, LONG_LEASE, "pullAll", () ->
                    integrationService.pullAll().forEach(r -> {
                        if (r.files() > 0 || r.error() != null) {
                            log.info("回读 {}：{}", r.sysCode(), r);
                        }
                    }));
        } catch (Exception e) {
            log.error("ERP 回读失败", e);
        }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.aiplm.plm.core.service.RefInspectionService refInspectionService;

    /** 跨域引用巡检（UC-EXT-03 AC-8）：每天一次，源系统已删的引用置 STALE */
    @Scheduled(cron = "${plm.job.integration.ref-inspect-cron:0 0 3 * * *}")
    public void inspectRefs() {
        try {
            clusterLock.runIfAcquired(LOCK_REF_INSPECT, LONG_LEASE, "refInspect", () ->
                    refInspectionService.inspectAll().forEach(r -> {
                        if (r.checked() > 0) {
                            log.info("引用巡检 {}：{}", r.domainCode(), r);
                        }
                    }));
        } catch (Exception e) {
            log.error("引用巡检失败", e);
        }
    }

    /**
     * Sends due messages in batches. One run at a time in this process, and the cluster lock keeps
     * other instances out.
     */
    private void drain(String trigger) {
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        try {
            clusterLock.runIfAcquired(LOCK_DRAIN, DRAIN_LEASE, "drain:" + trigger, () -> {
                for (int round = 0; round < 20; round++) {
                    if (integrationService.dispatchDue(batchSize) < batchSize) {
                        break;
                    }
                }
            });
        } catch (Exception e) {
            log.error("派发集成队列时发生外层异常（{}）", trigger, e);
        } finally {
            draining.set(false);
        }
    }
}
