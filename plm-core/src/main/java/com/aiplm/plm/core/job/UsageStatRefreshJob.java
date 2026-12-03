package com.aiplm.plm.core.job;

import com.aiplm.plm.core.cluster.ClusterLockService;
import com.aiplm.plm.core.dto.RebuildUsageCmd;
import com.aiplm.plm.core.dto.UsageRebuildResultVO;
import com.aiplm.plm.core.service.PartUsageStatService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 物料复用统计的定时重建。
 *
 * <p><b>为什么必须有定时任务，光有"手工点按钮"不够</b>：
 * "这个件是不是通用件"是在<b>选型</b>时才被问到的 ——
 * 而选型的人不会先去点一次统计。统计只靠手工触发，等于在最常用的时刻
 * 给出最旧的数据，且用户看不出它旧在哪（{@code refreshed_at} 只有翻到详情页才看得到）。
 *
 * <p>周期取<b>每天</b>而不是每小时：这份统计回答的是"长期复用度"，
 * 一天内的 BOM 改动不会改变"它是通用件吗"这个结论。
 * 跑得越频繁，越容易让人误以为它是实时的 —— 而它永远不是实时的。
 *
 * <p><b>为什么一定要集群锁</b>：三实例部署时三个实例会在同一分钟各跑一次全量重建，
 * 15 万物料量级上是分钟级的写放大，且三个实例互相覆盖同一批行
 * （upsert 冲突更新，最后一个赢）。不是"浪费了点算力"，是同一份派生数据被写三遍。
 *
 * <p>失败只记日志：统计是派生数据，跑挂了最坏的结果是"数据旧一天"，
 * 不该让定时任务把应用拖进重试风暴。下一周期自然会再跑。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "plm.job.usage-stat.enabled", havingValue = "true", matchIfMissing = true)
public class UsageStatRefreshJob {

    private static final String LOCK_REFRESH = "job:usage-stat:refresh";

    /** 租约 30 分钟：全量重建是分钟级，但要给"客户数据量比预期大"留出余量 */
    private static final Duration LEASE = Duration.ofMinutes(30);

    private final PartUsageStatService statService;
    private final ClusterLockService clusterLock;

    public UsageStatRefreshJob(PartUsageStatService statService, ClusterLockService clusterLock) {
        this.statService = statService;
        this.clusterLock = clusterLock;
    }

    /**
     * 每天 03:20 全量重建。
     *
     * <p>选在凌晨而不是整点：整点是各系统定时任务扎堆的时刻（备份、对账、同步），
     * 错开 20 分钟能避开大部分争抢；而且这一刻跑挂了，值班的人有时间在上班前发现。
     */
    @Scheduled(cron = "${plm.job.usage-stat.cron:0 20 3 * * *}")
    public void refresh() {
        boolean ran = clusterLock.runIfAcquired(LOCK_REFRESH, LEASE, "usage stat nightly refresh", () -> {
            long t0 = System.currentTimeMillis();
            try {
                UsageRebuildResultVO r = statService.rebuild(new RebuildUsageCmd(null, null, null));
                log.info("[usage-stat] 定时重建完成：物料 {} 个、通用件 {} 个、阈值 {}、耗时 {}ms",
                        r == null ? -1 : r.partCount(), r == null ? -1 : r.generalCount(),
                        r == null ? -1 : r.threshold(), System.currentTimeMillis() - t0);
            } catch (RuntimeException e) {
                // 派生数据跑挂了不该让调度器重试风暴：下一周期会再来一次
                log.warn("[usage-stat] 定时重建失败（下一周期重试）：{}", e.getMessage());
            }
        });
        if (!ran) {
            log.debug("[usage-stat] 未拿到租约锁，本轮跳过（说明集群内已有实例在跑）");
        }
    }
}
