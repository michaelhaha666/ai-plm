package com.aiplm.plm.web.security;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 登录失败限流：挡住对固定账号的在线口令爆破。
 *
 * <p><b>为什么需要它</b>：{@code sys_user.locked} 是管理员手工锁，不是自动锁定 ——
 * 也就是说在没有本类之前，攻击者可以对着 {@code admin} 无限次试口令，唯一的成本是网络延迟。
 * BCrypt 让单次校验慢到毫秒级，但十万次尝试在公网仍然只是几小时的事。
 *
 * <p><b>两个维度同时计数</b>，缺一个都能被绕过：
 * <ul>
 *   <li>{@code IP + 账号}：5 次失败锁 10 分钟 —— 挡"盯住一个账号试"；</li>
 *   <li>{@code 纯 IP}：20 次失败锁 10 分钟 —— 挡"换账号名试"，否则攻击者每个账号试 4 次就能无限试下去。</li>
 * </ul>
 *
 * <p><b>刻意用进程内存，不落库</b>：这张表的写入频率由攻击者决定，
 * 落库等于给他一个放大写入的入口；而且失败计数没有留存价值，重启清零是可接受的。
 * <b>代价要说清</b>：多实例部署时每个实例独立计数，攻击者把请求分散到 N 个实例，
 * 实际可用次数是 N 倍。要严格限流必须换成共享存储（Redis 或一张带过期清理的表）——
 * 本项目是单机形态，先用内存；将来做多实例时这里是必须改的点。
 *
 * <p>单实例内的并发安全：{@code ConcurrentHashMap} 保证 map 本身安全，
 * 单个 {@link Attempt} 的读写用锁保护 —— 只锁一个短对象，不会成为热点。
 */
@Slf4j
@Component
public class LoginAttemptGuard {

    /** 同一 IP + 同一账号，窗口内允许的失败次数 */
    private static final int MAX_FAILURES_PER_ACCOUNT = 5;
    /** 同一 IP（不区分账号）窗口内允许的失败次数 */
    private static final int MAX_FAILURES_PER_IP = 20;
    /** 统计窗口：超过这个时长的旧失败不再计入 */
    private static final Duration WINDOW = Duration.ofMinutes(10);
    /** 触限后的锁定时长 */
    private static final Duration LOCK = Duration.ofMinutes(10);
    /** 条目数超过这个值就清理过期项，防止被随机账号名撑爆内存 */
    private static final int CLEANUP_THRESHOLD = 10_000;

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();

    /** 登录前调用：已锁定则直接拒绝，不查库、不比对散列 */
    public void assertAllowed(String ip, String username) {
        checkLocked(accountKey(ip, username));
        checkLocked(ipKey(ip));
    }

    /** 口令错误时调用。仅在"账号或口令不正确"时计一次，其他错误（停用、锁定）不计 */
    public void onFailure(String ip, String username) {
        record(accountKey(ip, username), MAX_FAILURES_PER_ACCOUNT);
        record(ipKey(ip), MAX_FAILURES_PER_IP);
        if (attempts.size() > CLEANUP_THRESHOLD) {
            purgeExpired();
        }
    }

    /** 登录成功时调用：清掉该账号的失败计数，但不动纯 IP 的计数 */
    public void onSuccess(String ip, String username) {
        attempts.remove(accountKey(ip, username));
    }

    /** Throws while the key is locked, and clears the counter once the lock has expired. */
    private void checkLocked(String key) {
        Attempt a = attempts.get(key);
        if (a == null) {
            return;
        }
        synchronized (a) {
            Instant now = Instant.now();
            if (a.lockedUntil != null) {
                if (now.isBefore(a.lockedUntil)) {
                    long minutes = Math.max(1, Duration.between(now, a.lockedUntil).toMinutes() + 1);
                    throw BizException.of(ErrorCode.ACCOUNT_LOCKED,
                            "登录失败次数过多，请 " + minutes + " 分钟后再试");
                }
                // 锁已过期：计数从零开始，不保留历史失败
                a.lockedUntil = null;
                a.failures = 0;
                a.firstFailure = null;
            }
        }
    }

    private void record(String key, int limit) {
        Attempt a = attempts.computeIfAbsent(key, k -> new Attempt());
        synchronized (a) {
            Instant now = Instant.now();
            if (a.firstFailure == null || Duration.between(a.firstFailure, now).compareTo(WINDOW) > 0) {
                a.firstFailure = now;
                a.failures = 0;
            }
            a.failures++;
            if (a.failures >= limit) {
                a.lockedUntil = now.plus(LOCK);
                log.warn("[login-guard] 触限：key={} 失败={} 锁定至={}", key, a.failures, a.lockedUntil);
            }
        }
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        attempts.entrySet().removeIf(en -> {
            Attempt a = en.getValue();
            synchronized (a) {
                if (a.lockedUntil != null) {
                    return now.isAfter(a.lockedUntil);
                }
                return a.firstFailure == null
                        || Duration.between(a.firstFailure, now).compareTo(WINDOW) > 0;
            }
        });
    }

    private String accountKey(String ip, String username) {
        return "u:" + normalize(ip) + "|" + (username == null ? "-" : username.toLowerCase(Locale.ROOT));
    }

    private String ipKey(String ip) {
        return "ip:" + normalize(ip);
    }

    private String normalize(String ip) {
        return ip == null || ip.isBlank() ? "-" : ip.trim();
    }

    /** 单个计数条目。字段全部在 synchronized(a) 内读写 */
    private static final class Attempt {
        private int failures;
        private Instant firstFailure;
        private Instant lockedUntil;
    }
}
