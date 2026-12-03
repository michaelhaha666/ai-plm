package com.aiplm.plm.web.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 异步执行与定时调度的<b>唯一装配点</b>。
 *
 * <p>在这之前，全仓 <b>0 个</b> {@code @Async} / {@code @Scheduled} / {@code @Cacheable}，
 * 唯一的"异步"是 {@code sys_conversion_job} 表本身 —— 表建好了、消费者
 * （{@code ConversionService#processPending}）也写好了，但没有任何东西会去调用它。
 * 表现是：用户上传一份 PDF，预览任务永远停在 {@code PENDING}，
 * 除非运维记得手动 curl 一次 {@code POST /api/files/conversions/process-pending}。
 * 本类补的就是那个"调用者"，以及让它能安全常驻运行的那些条件。
 *
 * <h2>为什么必须自定义线程池，而不是直接用 {@code @EnableAsync} 的默认值</h2>
 * 默认执行器是 {@code SimpleAsyncTaskExecutor} —— 它<b>不复用线程</b>，
 * 每次任务新建一个线程且没有上限。PLM 的场景是"一次上传触发一次转换"，
 * 批量上传 200 个文件就是 200 个线程，直接把机器打死。
 * 所以必须换成有界队列 + 固定上限的 {@code ThreadPoolTaskExecutor}。
 *
 * <h2>三个刻意的取舍</h2>
 * <ol>
 *   <li><b>拒绝策略用 {@code CallerRunsPolicy}，不用默认的 {@code AbortPolicy}。</b>
 *       队列满时默认策略往调用方抛 {@code RejectedExecutionException} ——
 *       上传请求直接 500，而用户根本没做错什么。
 *       {@code CallerRunsPolicy} 让提交线程自己把任务跑完，形成<b>背压</b>：
 *       上传变慢，但任务一个都不会丢。
 *       （另两个 {DiscardPolicy, DiscardOldestPolicy} 连考虑都不用考虑：
 *       它们<b>静默丢弃</b>任务，而"任务凭空消失"正是本类要消灭的现象。）</li>
 *   <li><b>优雅停机必须打开。</b>
 *       {@code waitForTasksToCompleteOnShutdown} 默认是 {@code false}：
 *       停机时正在跑的转换会被直接中断，而任务已经写成了 {@code RUNNING} 状态、
 *       {@code finally} 里那句回写来不及执行 —— 于是库里留下一行永远不动的
 *       {@code RUNNING} 僵尸。值为 {@code true} 时线程池会先把在跑的任务做完。
 *       等待上限取 15 秒，<b>必须小于</b> {@code spring.lifecycle.timeout-per-shutdown-phase}
 *       （配置里是 20s）：否则生命周期已经超时强制退出、这边还在等，日志上会看到
 *       "线程池还在等"和"进程已退出"同时出现，排查时很费解。</li>
 *   <li><b>调度线程池固定 1 个线程。</b>
 *       本项目只有维护类定时任务（转换队列轮询、僵尸回收），量小且互不依赖；
 *       单线程保证<b>同一个任务不会有两个实例同时在跑</b>，省掉一类并发问题。
 *       真正耗时的工作（一次转换）由 {@link #taskExecutor()} 上的异步线程做，
 *       调度线程只负责"发起"，不会被长时间占用。</li>
 * </ol>
 *
 * <h2>bean 名字不是随便起的</h2>
 * {@code taskExecutor} / {@code taskScheduler} 是 Spring 的<b>约定名</b>：
 * {@code @EnableAsync} 与 {@code @EnableScheduling} 的后处理器按名字查找这两个 bean，
 * 找不到才退化为按类型取唯一 bean。写成别的名字（如 {@code plmExecutor}）
 * 在只有一个候选时也能工作，但一旦将来多出一个 {@code TaskExecutor}
 * （比如某个 starter 自带一个），就会静默换成那个 —— 异步任务跑到别人的池里，
 * 现象是"线程名对不上"，很难联想到是 bean 名字的问题。按约定命名，不给它这个机会。
 *
 * <h2>另见</h2>
 * {@code WebMvcConfig#configureAsyncSupport} —— Spring MVC 的异步请求
 * （大文件下载用的 {@code StreamingResponseBody}）跑在<b>第三套</b> executor 上，
 * 与上面两个都不是同一个，必须单独指过来，原因写在那里。
 */
@Configuration
@EnableAsync
@EnableScheduling
public class AsyncConfig {

    private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class);

    /** 与 graceful shutdown 的 20s 生命周期上限配合，必须留出余量 */
    private static final int AWAIT_TERMINATION_SECONDS = 15;

    @Value("${plm.async.core-pool-size:2}")
    private int corePoolSize;

    @Value("${plm.async.max-pool-size:4}")
    private int maxPoolSize;

    @Value("${plm.async.queue-capacity:200}")
    private int queueCapacity;

    /**
     * 异步任务执行器：承载"上传后立即触发转换"这类由请求踢一脚的后台工作。
     *
     * <p>容量取的是<b>并发转换数</b>而不是"上传数"：线程池里真正在跑的是
     * PDF 光栅化，而它是 CPU 密集的（PDFBox 渲染），
     * 核心 2 / 上限 4 对应"本机 2~4 核"，再多只是互相抢 CPU。
     * 队列 200 是缓冲批量上传用的 —— 队列满时按上面的策略退化为同步执行，
     * 不会丢任务，只是上传变慢。
     */
    @Bean(name = "taskExecutor")
    public ThreadPoolTaskExecutor taskExecutor() {
        ThreadPoolTaskExecutor exec = new ThreadPoolTaskExecutor();
        exec.setCorePoolSize(corePoolSize);
        exec.setMaxPoolSize(maxPoolSize);
        exec.setQueueCapacity(queueCapacity);
        exec.setThreadNamePrefix("plm-async-");
        exec.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        // ★ 追踪号和身份都要跟着任务走，不能只带追踪号。
        //   TenantContext / UserContext 是 ThreadLocal，@Async 落到池里另一个线程后
        //   会退成默认值（租户 1 / 系统账号 0），于是任何带 ACL 的下游动作
        //   都被判"需要 XX 权限，当前 (none)"而拒绝。表现是
        //   "发布成功了、自动发放没做"——异常又被监听器按纪律吞掉只留一行日志，
        //   不到日志里翻永远发现不了。
        //   在装配点修一次（AsyncConfig 是唯一装配点），而不是让每个监听器
        //   自己记着把身份塞进事件再塞回来 —— 那样下一个监听器必然再踩一遍。
        exec.setTaskDecorator(task -> {
            Runnable traced = com.aiplm.plm.common.trace.TraceContext.propagate(task);
            Long tenant = com.aiplm.plm.common.constant.TenantContext.peek();
            Long user = com.aiplm.plm.common.constant.UserContext.peek();
            return () -> {
                Long prevTenant = com.aiplm.plm.common.constant.TenantContext.peek();
                Long prevUser = com.aiplm.plm.common.constant.UserContext.peek();
                try {
                    if (tenant != null) {
                        com.aiplm.plm.common.constant.TenantContext.set(tenant);
                    } else {
                        com.aiplm.plm.common.constant.TenantContext.clear();
                    }
                    if (user != null) {
                        com.aiplm.plm.common.constant.UserContext.set(user);
                    } else {
                        com.aiplm.plm.common.constant.UserContext.clear();
                    }
                    traced.run();
                } finally {
                    // 线程池线程复用：必须还原，否则下一个任务带着上一个请求的身份跑
                    if (prevTenant != null) {
                        com.aiplm.plm.common.constant.TenantContext.set(prevTenant);
                    } else {
                        com.aiplm.plm.common.constant.TenantContext.clear();
                    }
                    if (prevUser != null) {
                        com.aiplm.plm.common.constant.UserContext.set(prevUser);
                    } else {
                        com.aiplm.plm.common.constant.UserContext.clear();
                    }
                }
            };
        });
        exec.setWaitForTasksToCompleteOnShutdown(true);
        exec.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        // 显式 initialize()：@Bean 方法里手工 new 出来的 ThreadPoolTaskExecutor
        // 由 Spring 负责调用 afterPropertiesSet，但显式调用一次可以让下面这行日志
        // 打在容器启动早期、与"线程池到底建起来没有"的疑问对齐。
        // （重复 initialize 是幂等的，Spring 只会再调一次。）
        exec.initialize();
        log.info("异步线程池已装配：core={} max={} queue={} 拒绝策略=CallerRuns 线程名前缀=plm-async-",
                corePoolSize, maxPoolSize, queueCapacity);
        return exec;
    }

    /**
     * 定时调度器：驱动所有 {@code @Scheduled}。单线程，理由见类注释。
     *
     * <p>{@code removeOnCancelPolicy(true)} 与 {@code setPoolSize(1)} 是一组的：
     * 单线程调度器上，被取消的任务若不移除，会一直占着队列头部空转 ——
     * 本项目暂时没有动态取消的场景，但这是线程池调度器的已知行为，
     * 关掉它只省一次判断，留着则省一次将来的排查。
     */
    @Bean(name = "taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler sch = new ThreadPoolTaskScheduler();
        sch.setPoolSize(1);
        sch.setThreadNamePrefix("plm-sched-");
        sch.setRemoveOnCancelPolicy(true);
        sch.setWaitForTasksToCompleteOnShutdown(true);
        sch.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        sch.initialize();
        log.info("调度器已装配：pool=1 线程名前缀=plm-sched-");
        return sch;
    }
}
