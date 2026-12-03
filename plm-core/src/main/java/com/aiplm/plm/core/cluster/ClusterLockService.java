package com.aiplm.plm.core.cluster;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 集群任务租约锁：让"同一件事"在多实例部署下**同一时刻只有一个实例在做**。
 *
 * <p><b>它解决的不是性能问题</b>。{@code ConversionServiceImpl#runOne} 已经用
 * SQL 层 CAS 保证"同一任务不会被两个实例同时改成 RUNNING"，所以消费者跑两遍
 * 至多是浪费。真正的问题是<b>僵尸回收</b>：A 实例把 B 实例上正在跑的任务
 * 判定为"卡住"并放回队列，于是同一任务被并行执行两次、产物互相覆盖。
 * 这类 bug 只在"任务耗时接近 stale-timeout"时偶发，靠压测很难复现。
 *
 * <p><b>为什么是租约而不是互斥量</b>：互斥量在持有者崩溃后需要人工清锁；
 * 租约到期自动失效。代价是"活着但卡死超过租约"会被抢占 ——
 * 所以租约必须显著大于单次任务的最长耗时，这是调用方的责任。
 *
 * <p><b>不主动续租</b>：本接口只提供"抢、续、放"三个原子操作，
 * 不做后台心跳线程。理由是本项目的周期任务单次都在分钟级以内，
 * 一个足够大的租约比一套心跳机制更简单、也更容易在排障时解释清楚
 * （{@code sys_cluster_lock.renew_at} 直接可查）。
 */
public interface ClusterLockService {

    /** 本实例的标识（主机名:pid:随机串），写进 {@code owner} 列；多实例时必须可区分 */
    String instanceId();

    /**
     * 尝试抢占。租约未到期且持有者不是自己时必然失败。
     *
     * @param lease 租约时长；必须大于本次任务的最长耗时
     * @param note  人读备注，写进 {@code sys_cluster_lock.note}（排障时能看出"它当时在干什么"）
     * @return true = 抢到（含"自己续租"）；false = 别人持有且未过期，或锁名未登记
     */
    boolean tryAcquire(String lockName, Duration lease, String note);

    /** 续租。只有持有者能续；返回 false 表示租约已被他人抢走（此时应立即停止手上的工作） */
    boolean renew(String lockName, Duration lease);

    /** 释放。非持有者调用是无操作（不抛异常）：释放路径不该再产生新的失败面 */
    void release(String lockName);

    /** 当前持有者；用于运维排障与监控（{@code /api/cluster/locks}） */
    Optional<LockHolder> holder(String lockName);

    /** 全部锁的状态；运维页与"哪些周期任务在裸奔"的巡检都基于它 */
    java.util.List<LockHolder> list();

    /**
     * 抢到就执行、执行完释放；没抢到直接返回 false。
     *
     * <p>{@code finally} 里释放是必须的：任务抛异常时若把锁留到租约到期，
     * 后续 N 个轮询周期都不会有实例干活 —— 表现为"某个异步能力间歇性停摆"。
     */
    default boolean runIfAcquired(String lockName, Duration lease, String note, Runnable body) {
        if (!tryAcquire(lockName, lease, note)) {
            return false;
        }
        try {
            body.run();
            return true;
        } finally {
            release(lockName);
        }
    }

    /** 锁的当前状态快照 */
    record LockHolder(String lockName, String owner, LocalDateTime lockedUntil,
                      LocalDateTime acquiredAt, LocalDateTime renewAt, String note, boolean expired) {
    }
}
