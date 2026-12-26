package com.aiplm.plm.web.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 业务侧指标：把"只能靠人盯页面才能发现"的状态变成可告警的时序数据。
 *
 * <p><b>为什么需要它</b>：actuator 自带的 JVM / HTTP / 连接池指标只能回答
 * "进程活着吗、接口慢不慢"。这个系统真正会静默失败的地方在<b>异步链路</b>：
 * 转换消费者停摆时，进程健康、接口正常、页面也不报错 —— 只有"上传了但预览永远不出来"
 * 这一个用户可见症状，而且往往几天后才有人反馈。三个指标专门盯这类静默故障：
 * <ul>
 *   <li>{@code plm_conversion_jobs{state}} —— 各状态任务数，用于看队列是否只增不减；</li>
 *   <li>{@code plm_conversion_oldest_pending_seconds} —— <b>最老待处理任务等了多久</b>。
 *       这一条比"待处理数量"有用得多：数量会因批量上传瞬时升高，而"最老的等了 2 小时"
 *       只可能是消费者不工作。告警规则主要看它。</li>
 *   <li>{@code plm_cluster_lock_expired{lock}} —— 周期任务的锁是否处于过期状态。
 *       全部过期 = 没有任何实例在跑定时任务（多实例部署下最常见的原因是全员都把
 *       {@code plm.job.*.enabled} 关了，或 Flyway 没跑到 V1_42）。</li>
 * </ul>
 *
 * <p><b>为什么用 JdbcTemplate 直查全表、而不走 Service</b>：{@code ConversionService#stats()}
 * 是<b>当前租户</b>的视角（受 TenantContext 与 ACL 约束），而监控要看全局 ——
 * 一个租户的队列堵了，运维必须能在统一的看板上看到，不能逐个租户登录去查。
 * 这里只读计数与时间戳，不含任何业务字段。
 *
 * <p><b>查询失败不抛异常</b>：指标采集是旁路，不能因为它让定时任务线程停摆
 * （Spring 的调度器遇到未捕获异常会停掉该任务）。失败时保留上一次的值并打 WARN ——
 * 指标短暂停滞比"指标系统把主系统搞挂"要好得多。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "plm.metrics.enabled", havingValue = "true", matchIfMissing = true)
public class PlmMetrics {

    private static final List<String> STATES = List.of("PENDING", "RUNNING", "DONE", "FAILED", "UNSUPPORTED");

    private final MeterRegistry registry;
    private final JdbcTemplate jdbc;

    /** state → 计数。预先注册 5 个状态的理由见类注释：序列不存在时告警表达式无法求值 */
    private final Map<String, AtomicLong> byState = new ConcurrentHashMap<>();
    private final AtomicLong oldestPendingSeconds = new AtomicLong(-1);
    private final Map<String, AtomicLong> lockExpired = new ConcurrentHashMap<>();

    public PlmMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
        this.registry = registry;
        this.jdbc = jdbc;
        for (String state : STATES) {
            AtomicLong holder = new AtomicLong();
            byState.put(state, holder);
            Gauge.builder("plm.conversion.jobs", holder, AtomicLong::get)
                    .description("转换任务数量（按状态）")
                    .tag("state", state)
                    .register(registry);
        }
        Gauge.builder("plm.conversion.oldest.pending.seconds", oldestPendingSeconds, AtomicLong::get)
                .description("最老 PENDING 转换任务已等待秒数；-1 表示队列为空。持续增长=消费者停摆")
                .register(registry);
    }

    @Scheduled(fixedDelayString = "${plm.metrics.refresh-ms:30000}",
            initialDelayString = "${plm.metrics.initial-delay-ms:20000}")
    public void refresh() {
        refreshConversion();
        refreshLocks();
    }

    /** Refreshes the number of conversion jobs in each state. */
    private void refreshConversion() {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT state, COUNT(*) AS n FROM sys_conversion_job GROUP BY state");
            // 先清零：某个状态从"有"变成"没有"时，残留的旧值会让面板显示假的积压
            byState.values().forEach(a -> a.set(0));
            for (Map<String, Object> row : rows) {
                String state = String.valueOf(row.get("state"));
                AtomicLong holder = byState.get(state);
                if (holder != null) {
                    holder.set(((Number) row.get("n")).longValue());
                }
            }

            // 用 TIMESTAMPDIFF 让数据库算，而不是取回时间戳再用 JVM 时钟做差：
            // 应用容器与数据库的时钟可能相差几十秒（NTP 未同步的现场很常见），
            // 用 JVM 时钟算出来的"等待时长"会莫名变成负数或偏大，反而误导排障。
            List<Number> waited = jdbc.queryForList(
                    "SELECT TIMESTAMPDIFF(SECOND, MIN(created_at), NOW()) AS s "
                            + "FROM sys_conversion_job WHERE state = 'PENDING'", Number.class);
            Number v = waited.isEmpty() ? null : waited.get(0);
            oldestPendingSeconds.set(v == null ? -1 : Math.max(0, v.longValue()));
        } catch (Exception e) {
            log.warn("[metrics] 转换队列指标刷新失败（保留上次值）：{}", e.getMessage());
        }
    }

    /**
     * Refreshes the expiry of scheduled-job leases; an expired lease means the job is not running
     * anywhere.
     */
    private void refreshLocks() {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT lock_name, (locked_until < NOW(3)) AS expired FROM sys_cluster_lock");
            for (Map<String, Object> row : rows) {
                String name = String.valueOf(row.get("lock_name"));
                AtomicLong holder = lockExpired.computeIfAbsent(name, n -> {
                    AtomicLong a = new AtomicLong();
                    Gauge.builder("plm.cluster.lock.expired", a, AtomicLong::get)
                            .description("周期任务租约是否过期：1=当前没有实例持有（该任务停摆）")
                            .tag("lock", shorten(n))
                            .register(registry);
                    return a;
                });
                // 表达式列在不同驱动/版本上可能映射成 Boolean 或数值；两种都接住。
                // 这里若对类型做硬转换，一旦驱动换了就会在指标采集线程里抛 ClassCastException，
                // 而症状是"所有指标静默停止更新"——最难查的一类故障。
                Object raw = row.get("expired");
                boolean expired = raw instanceof Boolean b ? b
                        : raw instanceof Number n ? n.intValue() == 1
                        : "1".equals(String.valueOf(raw));
                holder.set(expired ? 1 : 0);
            }
        } catch (Exception e) {
            log.warn("[metrics] 集群锁指标刷新失败（保留上次值）：{}", e.getMessage());
        }
    }

    /**
     * 标签值取"去掉 job: 前缀的锁名"（{@code conversion:drain}）。
     *
     * <p><b>★ 不能用最后一段</b>：{@code job:conversion:drain} 与 {@code job:integration:drain}
     * 的最后一段都是 {@code drain}。Micrometer 对"同名 + 同标签"的 meter 会**返回已存在的实例**，
     * 于是两个锁共用一个 AtomicLong —— 图上看起来正常，实际其中一个永远不更新；
     * 更糟的是 Prometheus 侧会因重复时间线报 duplicate metrics，整次抓取失败。
     * 保留模块前缀既唯一、又比完整锁名短，图例仍然可读。
     */
    private static String shorten(String lockName) {
        return lockName.startsWith("job:") ? lockName.substring(4) : lockName;
    }
}
