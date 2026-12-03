package com.aiplm.plm.common.trace;

import org.slf4j.MDC;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 请求追踪号（docs/13 §11 E10、docs/17 §4.1）。
 *
 * <p>一次请求一个 traceId：放在 SLF4J 的 MDC 里（日志每行都带），响应头 {@code X-Trace-Id} 与
 * 响应体 {@code R.traceId} 都回给调用方。用户报错时给出这串号，就能在日志里把这次请求的
 * 全部日志行（含它触发的异步任务）一次捞出来 —— 在这之前 {@code R.traceId} 全仓无赋值点，恒为 null。
 */
public final class TraceContext {

    public static final String HEADER = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";

    /**
     * 接受调用方带来的追踪号的格式：字母数字与连字符，8~64 位。
     * 不合格的一律丢弃重新生成 —— 原样回写到响应头会给"响应头注入"（CR/LF）留口子，
     * 写进日志也会让人伪造出看起来像别的请求的日志行。
     */
    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    private TraceContext() {
    }

    /** 当前线程的追踪号；不在请求里（启动、定时任务）时为 null */
    public static String current() {
        return MDC.get(MDC_KEY);
    }

    /** 调用方带来的合格就沿用（跨系统串链），否则新生成一个 */
    public static String accept(String incoming) {
        if (incoming != null && VALID.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    /**
     * 把提交线程的 MDC 带进异步任务（{@code @Async} 线程池的 TaskDecorator 用）。
     * 不带的话，上传触发的转换任务日志里没有追踪号，"这次上传后来怎么样了"就串不起来。
     */
    public static Runnable propagate(Runnable task) {
        Map<String, String> captured = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> previous = MDC.getCopyOfContextMap();
            if (captured == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(captured);
            }
            try {
                task.run();
            } finally {
                // 线程池线程复用：必须还原，否则下一个任务会带着上一个请求的追踪号
                if (previous == null) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(previous);
                }
            }
        };
    }
}
