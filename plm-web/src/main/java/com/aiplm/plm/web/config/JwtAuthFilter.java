package com.aiplm.plm.web.config;

import com.aiplm.plm.core.service.AuthService;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.security.JwtTokenService;
import com.aiplm.plm.core.security.LoginUser;
import com.aiplm.plm.core.security.SecurityProperties;
import com.aiplm.plm.web.security.PublicDemoAccess;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/**
 * 认证过滤器：把 JWT 解成租户与操作人写进 ThreadLocal。
 *
 * <p>它替换了 P1-1 的 {@code ContextFilter}（那个版本直接信任请求头里的
 * {@code X-User-Id}，只能算占位实现）。下游 Service 一行没改 ——
 * 这正是当初先把 {@code TenantContext} 抽出来的意义。
 *
 * <p><b>两个刻意的设计：</b>
 * <ol>
 *   <li><b>失败也返回 HTTP 200</b>，错误码放响应体（{@code 70001}）。
 *       与全项目"HTTP 状态码恒为 200"的约定一致（见 docs/13 §5.6），
 *       前端只需一套错误分支。</li>
 *   <li><b>开发用请求头旁路带开机自检</b>：{@code dev-header-auth} 打开时，
 *       如果 active profile 不是 dev，直接拒绝启动（见 {@link #verifyDevBypassSafety()}）。
 *       "忘了关开发后门"是这类系统最经典的生产事故，靠人记得是靠不住的，
 *       必须让它在启动时就炸掉。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String HEADER_AUTH = "Authorization";
    public static final String BEARER = "Bearer ";
    public static final String HEADER_TENANT_ID = "X-Tenant-Id";
    public static final String HEADER_USER_ID = "X-User-Id";

    /**
     * 无需登录即可访问的路径（前缀匹配）。
     *
     * <p>{@code /actuator/prometheus} 在这里放行，安全性由<b>网络拓扑</b>保证而不是鉴权：
     * nginx 只代理 {@code /api/} 与 {@code /mcp}，{@code /actuator} 不出公网；
     * Prometheus 从容器内网直连。若把指标端点也要求 JWT，抓取端就得内置账号密码
     * （轮换、泄漏面更大），而指标里只有 URL 模板与计数，没有业务数据。
     * <b>部署前提</b>：如果客户把 8080 直接暴露到公网，这条放行就变成信息泄漏 ——
     * docs/24 把"只暴露 nginx"写成了硬要求，原因就在这里。
     */
    private static final List<String> PUBLIC_PATHS = List.of(
            "/api/auth/login",
            "/api/meta/",
            "/actuator/health",
            "/actuator/prometheus",
            "/error"
    );

    private final JwtTokenService jwtTokenService;
    private final AuthService authService;
    private final SecurityProperties props;
    private final ObjectMapper objectMapper;
    private final Environment environment;

    /**
     * Refuses to start when a development bypass is enabled outside the dev profile or on a public
     * demo.
     */
    @PostConstruct
    void verifyDevBypassSafety() {
        if (props.isPublicDemo() && (props.isDevHeaderAuth() || props.isAclBootstrapAllow())) {
            throw new IllegalStateException("公网演示实例必须关闭开发鉴权旁路和 ACL 初始放行");
        }
        if (!props.isDevHeaderAuth()) {
            return;
        }
        boolean devProfile = Arrays.asList(environment.getActiveProfiles()).contains("dev");
        if (!devProfile) {
            throw new IllegalStateException(
                    "plm.security.dev-header-auth=true 但当前 profile 不是 dev（实际="
                            + Arrays.toString(environment.getActiveProfiles())
                            + "）。该开关允许用请求头冒充任意用户，绝不可在生产开启。"
                            + "请改为 false，或用 --spring.profiles.active=dev 启动。");
        }
        log.warn("⚠ 开发模式：dev-header-auth 已开启，可用 {} / {} 请求头冒充身份。"
                + "生产环境本开关会直接导致启动失败", HEADER_TENANT_ID, HEADER_USER_ID);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            String path = request.getRequestURI();
            if (props.isPublicDemo() && !PublicDemoAccess.allows(request.getMethod(), path)) {
                writeUnauth(response, BizException.of(ErrorCode.FORBIDDEN));
                return;
            }
            if (isPublic(path) || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
                // 公开路径也要给出租户上下文：登录接口需要知道往哪个租户里查用户
                applyTenantOnly(request);
                filterChain.doFilter(request, response);
                return;
            }

            String header = request.getHeader(HEADER_AUTH);
            if (header != null && header.startsWith(BEARER)) {
                try {
                    LoginUser user = jwtTokenService.parse(header.substring(BEARER.length()).trim());
                    if (props.isPublicDemo() && !props.getPublicDemoUsername().equals(user.username())) {
                        throw BizException.of(ErrorCode.FORBIDDEN);
                    }
                    TenantContext.set(user.tenantId() == null ? TenantContext.DEFAULT_TENANT_ID : user.tenantId());
                    UserContext.set(user.userId());
                    authService.assertActive(user.userId());
                    filterChain.doFilter(request, response);
                    return;
                } catch (BizException e) {
                    writeUnauth(response, e);
                    return;
                }
            }

            if (props.isDevHeaderAuth()) {
                String uid = request.getHeader(HEADER_USER_ID);
                if (uid != null && !uid.isBlank()) {
                    applyTenantOnly(request);
                    UserContext.set(Long.parseLong(uid.trim()));
                    filterChain.doFilter(request, response);
                    return;
                }
            }

            writeUnauth(response, BizException.of(ErrorCode.UNAUTHENTICATED));
        } finally {
            // Tomcat 线程复用，漏清理会让下一个请求读到上一个请求的身份 ——
            // 多租户系统最典型的串号事故，必须在 finally 里清
            TenantContext.clear();
            UserContext.clear();
        }
    }

    /**
     * PLM-MCP 端点：不走 JWT，由 {@code McpController} 自己用 API Key 鉴权（Key 决定租户与用户，失败回 HTTP 401）。
     * ★ 精确匹配，不用前缀：将来出现 /mcp-xxx 之类的路由时，不能被这条豁免顺带放行。
     */
    private static final String MCP_PATH = "/mcp";

    private boolean isPublic(String path) {
        return MCP_PATH.equals(path) || PUBLIC_PATHS.stream().anyMatch(path::startsWith);
    }

    /** 仅设置租户（不含操作人），供登录等公开接口使用 */
    private void applyTenantOnly(HttpServletRequest request) {
        String tid = request.getHeader(HEADER_TENANT_ID);
        if (tid == null || tid.isBlank()) {
            TenantContext.set(TenantContext.DEFAULT_TENANT_ID);
            return;
        }
        try {
            TenantContext.set(Long.parseLong(tid.trim()));
        } catch (NumberFormatException e) {
            TenantContext.set(TenantContext.DEFAULT_TENANT_ID);
        }
    }

    private void writeUnauth(HttpServletResponse response, BizException e) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json;charset=UTF-8");
        R<Void> body = R.fail(e.getCode(), e.getMessage());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
