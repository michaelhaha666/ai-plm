package com.aiplm.plm.common.model;

import com.aiplm.plm.common.trace.TraceContext;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;

/**
 * 统一响应体。
 *
 * <p>约定：HTTP 状态码只表达传输层语义（200/401/403/500），业务结果一律走 {@code code}。
 * 这样前端拦截器只需处理一套错误分支；若把业务错误映射到 HTTP 状态码，
 * 前端要为每个状态码写分支，且网关与日志会把"业务拒绝"误判成"系统故障"。
 *
 * @param <T> 业务数据类型
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class R<T> implements Serializable {

    /** 0 = 成功；非 0 见 {@code ErrorCode} */
    private int code;

    private String message;

    private T data;

    /**
     * 本次请求的追踪号（与响应头 X-Trace-Id 相同），用户报错时给出它即可在日志里捞出整次请求。
     * 构造时从 MDC 取（由 TraceIdFilter 放入）；请求之外构造时为 null，按 NON_NULL 不输出。
     */
    private String traceId;

    public R() {
    }

    public R(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.traceId = TraceContext.current();
    }

    public static <T> R<T> ok() {
        return new R<>(0, "ok", null);
    }

    public static <T> R<T> ok(T data) {
        return new R<>(0, "ok", data);
    }

    public static <T> R<T> fail(int code, String message) {
        return new R<>(code, message, null);
    }

    public boolean isSuccess() {
        return this.code == 0;
    }
}
