package com.aiplm.plm.core.cluster;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.InetAddress;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 基于 MySQL 单行 CAS 的租约锁实现。
 *
 * <p><b>为什么"抢到"的判定要多一次 SELECT</b>：
 * {@code UPDATE} 的影响行数在 MySQL 上受 {@code useAffectedRows} 影响 ——
 * 默认返回<b>匹配行数</b>，但没有人应该在生产依赖这个默认值。
 * 更糟的是另一种情况：锁名在表里根本不存在时，{@code UPDATE} 也是 0 行，
 * 与"被别人持有"完全无法区分。所以这里统一"先 UPDATE，命中后再回查 owner"，
 * 让"抢到""被别人持有""锁名未登记"三种情况都能明确区分并给出不同日志。
 *
 * <p><b>为什么锁名必须预先登记</b>：{@code V1_42} 种子把 7 个周期任务写进了表。
 * 未登记的名字直接失败（并打 WARN），而不是自动 INSERT ——
 * 自动 INSERT 会让"代码里加了新定时任务却忘了部署迁移"表现为静默可用，
 * 在多实例下则表现为"两个实例都抢到了不存在的锁"，那是最坏的一种失败。
 */
@Slf4j
@Service
public class ClusterLockServiceImpl implements ClusterLockService {

    private static final String SQL_ACQUIRE = """
            UPDATE sys_cluster_lock
               SET owner = ?,
                   locked_until = DATE_ADD(NOW(3), INTERVAL ? SECOND),
                   acquired_at = NOW(3),
                   renew_at = NOW(3),
                   note = ?
             WHERE lock_name = ?
               AND locked_until < NOW(3)
            """;

    private static final String SQL_RENEW = """
            UPDATE sys_cluster_lock
               SET locked_until = DATE_ADD(NOW(3), INTERVAL ? SECOND),
                   renew_at = NOW(3)
             WHERE lock_name = ?
               AND owner = ?
            """;

    private static final String SQL_RELEASE = """
            UPDATE sys_cluster_lock
               SET owner = '', locked_until = '1970-01-01 00:00:00.000', note = ''
             WHERE lock_name = ?
               AND owner = ?
            """;

    private final JdbcTemplate jdbc;
    private final String instanceId;

    /** 未登记锁名的告警去重：同一次进程生命周期内只提示一次，避免刷屏 */
    private final java.util.Set<String> warnedUnknown = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ClusterLockServiceImpl(JdbcTemplate jdbc,
                                  @Value("${plm.cluster.instance-id:}") String configuredId) {
        this.jdbc = jdbc;
        this.instanceId = StringUtils.hasText(configuredId) ? configuredId.trim() : defaultInstanceId();
        log.info("[cluster] 实例标识 = {}（多实例部署时每个实例必须不同；可用 plm.cluster.instance-id 固定）", this.instanceId);
    }

    /**
     * 默认标识取"主机名:pid:4 位随机"。
     *
     * <p>带 pid 的理由：同一台机器上跑两个进程（蓝绿发布、端口不同的双实例）
     * hostname 相同，只有 pid 能区分。带随机的理由：容器里 pid 常常都是 1，
     * 滚动重启时新老进程可能短暂共存且 pid 相同，那时"老进程的租约"会挡住新进程。
     */
    private static String defaultInstanceId() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown-host";
        }
        long pid = ProcessHandle.current().pid();
        return host + ":" + pid + ":" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x10000));
    }

    @Override
    public String instanceId() {
        return instanceId;
    }

    @Override
    public boolean tryAcquire(String lockName, Duration lease, String note) {
        long seconds = Math.max(1, lease.toSeconds());
        try {
            int n = jdbc.update(SQL_ACQUIRE, instanceId, seconds, trim(note), lockName);
            if (n == 0) {
                // 要么被别人持有，要么锁名没登记。区分开，否则排障时会一直怀疑"是不是有别的实例"
                String owner = currentOwner(lockName);
                if (owner == null) {
                    if (warnedUnknown.add(lockName)) {
                        log.warn("[cluster] 锁名 {} 未在 sys_cluster_lock 登记（V1_42 种子只覆盖已知周期任务）。"
                                + "新增定时任务时必须同时补迁移，否则多实例下无锁保护。", lockName);
                    }
                } else if (!owner.equals(instanceId)) {
                    log.debug("[cluster] 锁 {} 被 {} 持有，本次跳过", lockName, owner);
                }
                return false;
            }
            // 回查确认（见类注释：不依赖 useAffectedRows 的语义）
            return instanceId.equals(currentOwner(lockName));
        } catch (DataAccessException e) {
            // 锁不可用时**不放行**也不抛出：让调用方按"没抢到"处理，任务延后一个周期。
            // 抛异常会把一次数据库抖动放大成"定时任务永久停摆"（Spring 会停掉调度该任务）。
            log.error("[cluster] 抢锁 {} 失败（数据库异常），本轮跳过：{}", lockName, e.getMessage());
            return false;
        }
    }

    @Override
    public boolean renew(String lockName, Duration lease) {
        long seconds = Math.max(1, lease.toSeconds());
        try {
            return jdbc.update(SQL_RENEW, seconds, lockName, instanceId) > 0;
        } catch (DataAccessException e) {
            log.warn("[cluster] 续租 {} 失败：{}", lockName, e.getMessage());
            return false;
        }
    }

    @Override
    public void release(String lockName) {
        try {
            jdbc.update(SQL_RELEASE, lockName, instanceId);
        } catch (DataAccessException e) {
            // 释放失败不可怕：租约到期后自然失效。这里只记录，不向上抛
            log.warn("[cluster] 释放 {} 失败（租约到期后会自动失效）：{}", lockName, e.getMessage());
        }
    }

    @Override
    public Optional<LockHolder> holder(String lockName) {
        List<LockHolder> rows = queryRows("WHERE lock_name = ?", lockName);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public java.util.List<LockHolder> list() {
        return queryRows("", new Object[0]);
    }

    /**
     * 统一的行映射。抽出来是因为 {@link #holder} 与 {@link #list} 必须给出**同一种**视图 ——
     * 两处各写一遍 mapper 时，很容易一边算了 {@code expired} 一边没算，
     * 于是"列表显示过期、详情显示正常"这种自相矛盾的运维界面。
     */
    private List<LockHolder> queryRows(String where, Object... args) {
        return jdbc.query("""
                        SELECT lock_name, owner, locked_until, acquired_at, renew_at, note,
                               (locked_until < NOW(3)) AS expired
                          FROM sys_cluster_lock
                        """ + where + " ORDER BY lock_name",
                (rs, i) -> new LockHolder(
                        rs.getString("lock_name"),
                        rs.getString("owner"),
                        toLocal(rs.getTimestamp("locked_until")),
                        toLocal(rs.getTimestamp("acquired_at")),
                        toLocal(rs.getTimestamp("renew_at")),
                        rs.getString("note"),
                        rs.getBoolean("expired")),
                args);
    }

    /** 不存在返回 null（与"owner 为空串"区分：空串表示没人持有但锁名已登记） */
    private String currentOwner(String lockName) {
        List<String> owners = jdbc.query("SELECT owner FROM sys_cluster_lock WHERE lock_name = ?",
                (rs, i) -> rs.getString(1), lockName);
        return owners.isEmpty() ? null : owners.get(0);
    }

    private static LocalDateTime toLocal(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }

    private static String trim(String note) {
        if (note == null) {
            return "";
        }
        return note.length() <= 255 ? note : note.substring(0, 255);
    }
}
