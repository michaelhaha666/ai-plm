package com.aiplm.plm.web.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * 开发期跨域。生产由 Nginx 同源代理，不依赖这里。
 *
 * <p><b>为什么用 {@link CorsFilter} 而不是 {@code WebMvcConfigurer#addCorsMappings}？</b>
 * 后者由 DispatcherServlet 内部处理，而 {@code JwtAuthFilter} 是 Servlet 过滤器、跑在它之前 ——
 * 认证失败时过滤器直接写出响应、根本到不了 DispatcherServlet，
 * 于是浏览器收到一个<b>没有 CORS 头</b>的 200，前端只会报一个含糊的跨域错误，
 * 完全看不到真正的"未登录"。这类问题排查起来很费时间，所以跨域必须放在过滤器链最前面。
 *
 * <p>刻意<b>不</b>用 {@code allowedOrigins("*")} 配合 {@code allowCredentials(true)}：
 * 浏览器会直接拒绝这个组合，而不少项目为了"先跑起来"改成 {@code allowedOriginPatterns("*")}，
 * 等于把凭证带到了任意站点。这里只放本机来源。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    /** 复用异步线程池，别让 MVC 异步请求自建线程 —— 见 {@link #configureAsyncSupport} */
    private final AsyncTaskExecutor taskExecutor;

    @Value("${plm.web.async-timeout-ms:600000}")
    private long asyncTimeoutMs;

    public WebMvcConfig(@Qualifier("taskExecutor") AsyncTaskExecutor taskExecutor) {
        this.taskExecutor = taskExecutor;
    }

    /**
     * Spring MVC 异步请求的执行器与超时。
     *
     * <p><b>为什么必须显式配这两项</b>：{@code FileController#download} 返回
     * {@code ResponseEntity<StreamingResponseBody>}，Spring 会在<b>另一个线程</b>
     * 上执行那个 lambda。这条链路既不经过 {@link AsyncConfig#taskExecutor} 的
     * {@code @Async} 代理，也不经过调度器 —— 它是<b>第三套</b>线程来源，
     * 不配就等于用默认值，而默认值有两个坑：
     *
     * <ol>
     *   <li><b>执行器默认是 {@code SimpleAsyncTaskExecutor}</b>：不复用线程，
     *       每个下载请求新建一个线程且没有上限。100 个人同时下载大图纸 = 100 个新线程。
     *       （对比：{@code @Async} 那边我们已经换成有界池了，这里不换就会不对称 ——
     *       同一份代码里两种线程策略，是最容易让人误判的那种不一致。）</li>
     *   <li><b>默认超时来自容器，Tomcat 是 30 秒。</b>这是一个<b>真会发作</b>的问题：
     *       超过 30 秒没传完，Servlet 容器直接结束异步请求、切断响应流。
     *       现象是浏览器报"网络错误"、服务器侧只有一条含糊的异步超时，
     *       而文件本身完好、元数据完好 —— 排查会一路怀疑到网络和存储上去。
     *       内网传 400MB 只要几秒，所以只有慢链路或超大装配体才会撞上，
     *       属于"测试环境永远绿、客户现场偶发"的那类问题。</li>
     * </ol>
     *
     * <p>超时取 10 分钟：按 1MB/s 的保守链路带宽估算，600MB 上传上限对应的文件
     * 刚好能传完并留有余量。它是<b>兜底</b>而不是预期耗时 —— 正常下载是秒级的，
     * 真正需要"很久"的情况本来就该失败（比如客户端掉线，但 TCP 还没超时）。
     */
    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setTaskExecutor(taskExecutor);
        configurer.setDefaultTimeout(asyncTimeoutMs);
    }

    /**
     * Allows browser calls from local development servers only. In production nginx serves UI and
     * API from one origin.
     */
    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilter() {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOriginPatterns(List.of("http://localhost:*", "http://127.0.0.1:*"));
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        cfg.setExposedHeaders(List.of("X-Trace-Id"));
        cfg.setAllowCredentials(true);
        cfg.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);

        FilterRegistrationBean<CorsFilter> bean = new FilterRegistrationBean<>(new CorsFilter(source));
        // 必须早于 JwtAuthFilter，否则未登录响应会缺 CORS 头
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return bean;
    }
}
