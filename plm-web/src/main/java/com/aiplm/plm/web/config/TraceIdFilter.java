package com.aiplm.plm.web.config;

import com.aiplm.plm.common.trace.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 给每个请求一个追踪号（E10）：MDC + 响应头 {@code X-Trace-Id}，{@code R} 构造时自动带上。
 *
 * <p>★ 必须排在最前（{@link Ordered#HIGHEST_PRECEDENCE}）：{@code JwtAuthFilter} 在鉴权失败时
 * 自己写响应体，若追踪号放在它之后才设置，最需要追踪号的"为什么被踢出登录"恰好没有。
 *
 * <p>响应头在放行<b>之前</b>就设：响应一旦提交（大文件流式下载、异常转换）就不能再加头。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String traceId = TraceContext.accept(request.getHeader(TraceContext.HEADER));
        MDC.put(TraceContext.MDC_KEY, traceId);
        response.setHeader(TraceContext.HEADER, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            // Tomcat 线程复用：不清就会让下一个请求的日志冒用这个追踪号
            MDC.remove(TraceContext.MDC_KEY);
        }
    }
}
