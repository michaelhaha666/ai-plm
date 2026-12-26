package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.DocIteration;
import com.aiplm.plm.core.domain.SysConversionJob;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.dto.ConversionJobVO;
import com.aiplm.plm.core.dto.ConversionQueueStats;
import com.aiplm.plm.core.dto.ConversionRescanResultVO;
import com.aiplm.plm.core.dto.SubmitConversionCmd;
import com.aiplm.plm.core.job.ConversionSubmittedEvent;
import com.aiplm.plm.core.mapper.DocIterationMapper;
import com.aiplm.plm.core.mapper.SysConversionJobMapper;
import com.aiplm.plm.core.plugin.PluginRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.ConversionService;
import com.aiplm.plm.core.service.VaultFileService;
import com.aiplm.plm.core.spi.ConvertRequest;
import com.aiplm.plm.core.spi.ConvertedFile;
import com.aiplm.plm.core.spi.ConverterSpi;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Queue of file conversions, mainly previews. A job without a suitable converter is stored as
 * UNSUPPORTED rather than failed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConversionServiceImpl implements ConversionService {

    // 任务状态常量定义在 ConversionService 接口上（实现此接口自动继承），
    // 目的是让所有判定方引用同一个真相 —— 详见接口上的注释。

    static final String TYPE_CONVERTER = "CONVERTER";

    private final SysConversionJobMapper jobMapper;
    /** 转换成功后要回写"轻量化已就绪"，所以这里需要直接碰迭代行 */
    private final DocIterationMapper iterationMapper;
    private final VaultFileService vaultFileService;
    private final PluginRegistry pluginRegistry;
    /** 提交成功后通知消费者。用事件而不是直接调 worker，避免与 worker 形成依赖环 */
    private final ApplicationEventPublisher eventPublisher;
    private final AuditService auditService;

    /**
     * 同一任务最多被自动执行几次。
     *
     * <p>没有上限的后果不是理论问题：转换插件报错 → 任务置 FAILED → 人工点重试 →
     * 又失败 …… 这条路径是人工的、可控的；真正的风险在自动侧 ——
     * 僵尸回收会把超时任务放回队列，若某个任务每次都恰好在收尾前被杀，
     * 它就会被无限重放。上限把"无限"变成"最多 N 次之后停下来等人看"。
     *
     * <p>注意 {@link #retry} 会把计数<b>清零</b>：上限约束的是"自动重试"，
     * 不该惩罚"人工介入"—— 否则"装好插件点重试"这个核心场景会直接失效。
     */
    @Value("${plm.job.conversion.max-try:3}")
    private int maxTry;

    /** 上传即入队的总开关。关掉 = 回到"点开预览才转"的懒转换模式 */
    @Value("${plm.conversion.upload-enqueue:true}")
    private boolean uploadEnqueue;

    /** 超过这个体积的文件不在上传时转（默认 200MB）—— 大装配体应该等人点开再转 */
    @Value("${plm.conversion.upload-max-bytes:209715200}")
    private long uploadMaxBytes;

    /**
     * ★ 上传即入队（UC-DOC-08 AC-1）：文件上传成功这一刻就把它排进转换队列，
     * 而不是等人点开预览才补交。
     *
     * <p><b>三条约束，缺一条这个功能就会变成一个噪音发生器</b>：
     * <ol>
     *   <li><b>只有"有转换器接得住"的格式才入队。</b>
     *       不加这条，每个 .txt / .zip 都会排一条注定 UNSUPPORTED 的任务，
     *       队列里全是"本来就转不了"的行，真正失败的那一批就被淹没了。</li>
     *   <li><b>超过阈值不入队。</b>
     *       300MB 装配体转一次可能几十分钟；上传即转等于把"上传"和"重活"
     *       绑在一起。阈值以上的文件退回"点开再转" —— 那种文件用户本来就接受等。</li>
     *   <li><b>失败不影响上传本身。</b>
     *       这里任何异常都只记日志：转换是加速手段，不是上传的一部分。
     *       因为排队失败让用户连文件上传都失败，是把优化做成了故障。</li>
     * </ol>
     *
     * @return 排上队的任务（含幂等复用的旧任务）；没资格入队返回 null ——
     *         null 是"这次不需要转换"的如实表达，不是错误
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConversionJobVO enqueueForPreview(Long sourceFileId) {
        return doEnqueueForPreview(sourceFileId, UPLOAD_QUEUE_PRIORITY);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConversionJobVO requestPreview(Long sourceFileId) {
        ConversionJobVO job = doEnqueueForPreview(sourceFileId, DEFAULT_PRIORITY);
        if (job != null) {
            // submit() is idempotent and returns the job queued at upload time unchanged,
            // so its background priority has to be lifted explicitly.
            jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                    .eq(SysConversionJob::getId, job.id())
                    .eq(SysConversionJob::getState, ST_PENDING)
                    .gt(SysConversionJob::getPriority, DEFAULT_PRIORITY)
                    .set(SysConversionJob::getPriority, DEFAULT_PRIORITY));
        }
        return job;
    }

    /**
     * Queues a preview job if the format needs one. A failure to queue must not fail the upload, so
     * it is logged and null is returned.
     */
    private ConversionJobVO doEnqueueForPreview(Long sourceFileId, int priority) {
        if (!Boolean.TRUE.equals(uploadEnqueue)) {
            return null;
        }
        VaultFile src;
        try {
            src = vaultFileService.require(sourceFileId);
        } catch (RuntimeException e) {
            log.warn("上传即入队：源文件已不可读 file={}", sourceFileId);
            return null;
        }
        long size = src.getFileSize() == null ? 0L : src.getFileSize();
        if (size > uploadMaxBytes) {
            log.info("上传即入队跳过：文件 {} 共 {} 字节，超过阈值 {} —— 大文件仍按「点开预览再转」处理",
                    src.getFileName(), size, uploadMaxBytes);
            return null;
        }
        if (converterFor(src).isEmpty()) {
            // 没有转换器：不写任务行。写了就是给运维制造一批"必然 UNSUPPORTED"的队列垃圾。
            log.debug("上传即入队跳过：{} 没有可用的转换器", src.getFileName());
            return null;
        }
        UploadTarget target = targetOf(sourceExtOf(src));
        if (target == null) {
            return null;
        }
        try {
            // priority 给低一点：人主动点开预览（默认优先级）永远排在后台预热的这批前面 ——
            // 正在等人看的那一屏，优先级高于「将来可能有人看」的那一批。
            return submit(new SubmitConversionCmd(src.getId(), target.format, "PREVIEW",
                    null, null, priority));
        } catch (RuntimeException e) {
            // ★ 上传才是主流程，转换是锦上添花。这里不抛 —— 抛了用户会看到
            //   "文件上传失败"，而实际上文件已经存好了，只是没提前转。
            log.warn("上传即入队失败（不影响上传结果）file={} target={}：{}",
                    src.getFileName(), target.format, e.getMessage());
            return null;
        }
    }

    /**
     * 源格式 → 预览目标格式。
     *
     * <p>没有明确预览目标的格式一律不入队 —— 猜一个目标格式等于替用户做决定，
     * 转出来的东西既不是他想要的，又占了一份存储。
     */
    private static UploadTarget targetOf(String ext) {
        if (ext == null) {
            return null;
        }
        return switch (ext) {
            case "dwg", "dxf", "step", "stp", "iges", "igs", "sldprt", "sldasm",
                    "catpart", "catproduct", "prt", "asm", "x_t", "x_b" -> new UploadTarget("GLB");
            case "pdf" -> new UploadTarget("PNG");
            default -> null;
        };
    }

    private record UploadTarget(String format) {
    }

    /**
     * 上传预排任务的优先级：低于人主动请求的预览。
     *
     * <p>这是"上传即入队"唯一可能变坏的地方 —— 一批人同时上传会把队列塞满，
     * 于是有人点开预览时发现自己排在 200 个"备用任务"后面。
     * 优先级差一档就把这条路径堵死了。
     */
    // The queue is consumed in ascending priority order, so a larger number means "later".
    private static final int UPLOAD_QUEUE_PRIORITY = 200;

    /** Priority of a conversion that a user is waiting for. */
    private static final int DEFAULT_PRIORITY = 100;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConversionJobVO submit(SubmitConversionCmd cmd) {
        long tenantId = TenantContext.get();
        VaultFile src = vaultFileService.require(cmd.sourceFileId());
        String targetFormat = cmd.targetFormat().trim().toUpperCase();
        String purpose = StringUtils.hasText(cmd.purpose())
                ? cmd.purpose().trim().toUpperCase() : "PREVIEW";

        SysConversionJob exist = jobMapper.selectOne(Wrappers.<SysConversionJob>lambdaQuery()
                .eq(SysConversionJob::getTenantId, tenantId)
                .eq(SysConversionJob::getSourceFileId, src.getId())
                .eq(SysConversionJob::getTargetFormat, targetFormat)
                .eq(SysConversionJob::getPurpose, purpose)
                .last("LIMIT 1"));
        if (exist != null) {
            // 幂等：重复上传同一份文件不该排两次队。这里**不重置状态** ——
            // 一个 DONE 的任务被"重新提交"后变回 PENDING 会让已经拿到的产物消失，
            // 而用户的本意只是再传了一次同样的文件。
            return toVO(exist);
        }

        SysConversionJob job = new SysConversionJob();
        job.setTenantId(tenantId);
        job.setSourceFileId(src.getId());
        job.setTargetFormat(targetFormat);
        job.setPurpose(purpose);
        job.setOwnerType(StringUtils.hasText(cmd.ownerType())
                ? cmd.ownerType().toUpperCase() : null);
        job.setOwnerId(cmd.ownerId());
        job.setPriority(cmd.priority() == null ? DEFAULT_PRIORITY : cmd.priority());
        job.setTryCount(0);
        job.setRequestedBy(UserContext.get());

        // ---- 路由判定：在提交阶段就做完 ----
        Optional<PluginRegistry.Resolved<ConverterSpi>> converter = converterFor(src, job.getTargetFormat());
        if (converter.isEmpty()) {
            // 没有插件 → 直接落 UNSUPPORTED，**不是 FAILED**。
            // 给用户看的那句话（缺什么、去哪补）由 toVO → hintOf 统一产出，
            // 这里只负责把状态与事实写进行里 —— 提示不再是提交时才有的临时值，
            // 所以详情、列表、幂等重复提交都能拿到同一句话。
            job.setState(ST_UNSUPPORTED);
            job.setPluginCode(null);
            job.setErrorMessage("没有能处理 " + sourceExtOf(src) + " → " + targetFormat
                    + " 的转换器插件");
            job.setFinishedAt(LocalDateTime.now());
        } else {
            job.setState(ST_PENDING);
            job.setPluginCode(converter.get().pluginCode());
        }
        jobMapper.insert(job);

        // 通知消费者（异步执行器）立刻消费一次，把"上传后出预览"的延迟从
        // 一个轮询周期压到一次调度。
        //
        // ★ 只对真正排上队的任务发通知：UNSUPPORTED 的行没有转换器可跑，
        //   通知它只会让消费者白扫一遍。而且这里的判断依据是**刚写进库的那个状态**
        //   （上面两个分支之一），不是重新判断有没有插件 —— 保持单一真相。
        //
        // ★ 事件在事务内发布是安全的：监听方用的是 @TransactionalEventListener
        //   的 AFTER_COMMIT 阶段，会在本方法的事务提交后才真正执行。
        //   换成普通 @EventListener 的话，异步线程可能读到"还没有这行"的库，
        //   结果是空跑一次、延迟变得时快时慢（详见 ConversionJobWorker#onSubmitted）。
        if (ST_PENDING.equals(job.getState())) {
            eventPublisher.publishEvent(new ConversionSubmittedEvent(job.getId(), src.getId()));
        }

        // created_at 由 DB 维护（BaseTimeEntity 上标了 FieldStrategy.NEVER），
        // 插入后内存里这个字段还是 null。回读一次而不是自己填 ——
        // 自己填就等于有两个时间来源，而审计时间必须只有一个。
        return toVO(jobMapper.selectById(job.getId()));
    }

    @Override
    public ConversionJobVO get(Long jobId) {
        SysConversionJob job = require(jobId);
        return toVO(job);
    }

    @Override
    public List<ConversionJobVO> listByOwner(String ownerType, Long ownerId) {
        List<SysConversionJob> rows = jobMapper.selectList(Wrappers.<SysConversionJob>lambdaQuery()
                .eq(SysConversionJob::getTenantId, TenantContext.get())
                .eq(SysConversionJob::getOwnerType, ownerType.toUpperCase())
                .eq(SysConversionJob::getOwnerId, ownerId)
                .orderByDesc(SysConversionJob::getCreatedAt));
        return rows.stream().map(this::toVO).toList();
    }

    /**
     * 消费者主循环。
     *
     * <p><b>★ 本方法刻意不加 {@code @Transactional}，请勿顺手加上。</b>
     * 这里逐条处理任务，每条任务的成败互不相干 —— 第 3 个文件转换失败，
     * 不该把前 2 个已经成功的状态回滚掉，更不该把第 4 个也一起拖垮。
     * 加上 {@code @Transactional} 会让整批变成一个事务：一个插件抛异常，
     * 整批的状态回写全部回滚，而其中的文件已经真的写进存储了 ——
     * 那才是真正的数据不一致。每条 mapper 调用各自提交，是对的。
     *
     * <p>它也是<b>跨租户</b>的：查询里没有 {@code tenant_id} 条件，
     * 因为后台消费者不属于任何请求上下文，只能逐条从任务行还原租户
     * （见 {@link #restoreContext}）。这是整个链路里唯一允许跨租户读的地方，
     * 别把它"顺手修正"成按当前租户过滤 —— 那样多租户下其他租户的任务永远没人跑。
     */
    @Override
    public int processPending(int batchSize) {
        List<SysConversionJob> jobs = jobMapper.selectList(Wrappers.<SysConversionJob>lambdaQuery()
                .eq(SysConversionJob::getState, ST_PENDING)
                .orderByAsc(SysConversionJob::getPriority)
                .orderByAsc(SysConversionJob::getCreatedAt)
                .last("LIMIT " + Math.max(1, batchSize)));
        int done = 0;
        for (SysConversionJob job : jobs) {
            restoreContext(job);
            try {
                if (exhausted(job)) {
                    markExhausted(job);
                } else if (runOne(job)) {
                    // 只有"真的抢到并执行了"才计数。抢失败说明另一个消费者
                    // 正在处理同一行 —— 那不是本轮的产出，算进来会让调用方
                    // 误以为队列还在推进，进而空转循环。
                    done++;
                }
            } catch (Exception e) {
                log.warn("转换任务 {} 处理异常：{}", job.getId(), e.toString());
            } finally {
                clearContext();
            }
        }
        return done;
    }

    /**
     * 从任务行还原 ThreadLocal 上下文。
     *
     * <p>★ 后台线程没有请求上下文，{@code TenantContext} / {@code UserContext} 里
     * 拿到的是兜底值（租户 1、用户 0）。忘了还原的症状是渐进的：
     * 单租户时"看起来完全正常"（兜底值恰好就是 1），
     * 接第二个租户才暴露成"数据串了"，而那时已经有了一批需要手工纠正的历史数据。
     *
     * <p>用户上下文同样要还原，否则转换产物的 {@code created_by} 会记成 0（系统），
     * 而审计上希望能追到"是谁上传触发的这个转换"—— 任务行的
     * {@code requested_by} 就是为这个而存的。
     */
    private void restoreContext(SysConversionJob job) {
        TenantContext.set(job.getTenantId());
        UserContext.set(job.getRequestedBy());
    }

    /**
     * 清干净上下文。
     *
     * <p>必须放在 {@code finally} 里，而且必须<b>两个都清</b>：
     * 异步线程是从线程池里复用的，没清掉的租户会被下一个任务继承 ——
     * 症状是"某个任务的数据莫名其妙落到上一个任务的租户下"，
     * 出现频率取决于线程复用顺序，看起来完全随机。
     */
    private void clearContext() {
        TenantContext.clear();
        UserContext.clear();
    }

    private boolean exhausted(SysConversionJob job) {
        return job.getTryCount() != null && job.getTryCount() >= maxTry;
    }

    /**
     * 重试次数用尽 → 停下来等人看。
     *
     * <p>置 {@code FAILED} 而不是继续重试：无限重试会把日志刷满、
     * 把 CPU 吃光，而且对"插件本身有 bug"这类原因毫无帮助。
     * 置 FAILED 后 {@code hint} 会提示可以手动重试 ——
     * 人工修好根因之后，{@link #retry} 会把计数清零再跑。
     */
    private void markExhausted(SysConversionJob job) {
        int n = jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                .eq(SysConversionJob::getId, job.getId())
                .eq(SysConversionJob::getState, ST_PENDING)
                .set(SysConversionJob::getState, ST_FAILED)
                .set(SysConversionJob::getErrorMessage,
                        "已自动尝试 " + job.getTryCount() + " 次仍未成功，不再自动重试。"
                                + "修好根因后可手动重试（不必重新上传文件）")
                .set(SysConversionJob::getFinishedAt, LocalDateTime.now()));
        if (n > 0) {
            log.warn("转换任务 {} 达到自动重试上限 {}，已置为 FAILED 等待人工处理",
                    job.getId(), maxTry);
        }
    }

    /**
     * 把卡在 {@code RUNNING} 超时的任务放回队列。
     *
     * <p>回收条件里带 {@code state=RUNNING} 是必须的：否则会把一个已经
     * 正常跑完（DONE）的任务重新拉回队列再跑一遍。
     * 带 {@code started_at < deadline} 也是必须的：否则正在正常执行的任务
     * 会被误判、导致同一任务被两个线程同时跑。
     *
     * <p>写入 {@code error_message} 是为了让运维能看见"这次失败不是插件的问题，
     * 是进程被杀过"。不留痕的话，用户看到的只是一个曾经历经重试的任务，
     * 无从判断该不该重新提交。
     *
     * <p>它是跨租户的，理由见 {@link #processPending}。
     */
    @Override
    public int recoverStale(int timeoutMinutes) {
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(Math.max(1, timeoutMinutes));
        return jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                .eq(SysConversionJob::getState, ST_RUNNING)
                .lt(SysConversionJob::getStartedAt, deadline)
                .set(SysConversionJob::getState, ST_PENDING)
                .set(SysConversionJob::getStartedAt, null)
                .set(SysConversionJob::getFinishedAt, null)
                .set(SysConversionJob::getErrorMessage,
                        "任务在执行中超时未收尾（进程可能被强制终止），已自动放回队列重试"));
    }

    /**
     * 队列状态快照，按<b>当前租户</b>统计。
     *
     * <p>与 {@link #processPending} / {@link #recoverStale} 正好相反，
     * 这里是给人看的、由 HTTP 请求触发的，所以按当前租户过滤 ——
     * 租户 A 的运维没有理由看到租户 B 的队列规模。
     */
    @Override
    public ConversionQueueStats stats() {
        Long tenantId = TenantContext.get();

        List<Map<String, Object>> rows = jobMapper.selectMaps(new QueryWrapper<SysConversionJob>()
                .select("state", "COUNT(*) AS cnt")
                .eq("tenant_id", tenantId)
                .groupBy("state"));
        Map<String, Long> byState = new HashMap<>();
        long total = 0;
        for (Map<String, Object> row : rows) {
            // selectMaps 返回的 key 是结果集列标签（不受 map-underscore-to-camel-case 影响），
            // 所以这里是 state / cnt 而不是驼峰形式。
            long cnt = ((Number) row.get("cnt")).longValue();
            byState.put(String.valueOf(row.get("state")), cnt);
            total += cnt;
        }

        // 取最老的待处理任务的创建时间。
        //
        // ★ 这里**不能**用 MIN(created_at)：聚合查询在"没有匹配行"时会返回一行全 NULL，
        //   而 MyBatis 在 resultType=map 且整行所有列都被跳过（callSettersOnNulls 默认 false）
        //   时会返回 **null 元素**而不是空 Map —— 于是 oldest.get(0).get(...) 直接 NPE。
        //   要命的是"没有待处理任务"恰恰是**最常见**的情况（队列空），
        //   所以那个写法等于让这个接口平时就 500，只有在队列非空时才正常。
        //   改用 ORDER BY ... LIMIT 1：没有行就是空 List，不存在这个边界特例。
        List<Map<String, Object>> oldest = jobMapper.selectMaps(new QueryWrapper<SysConversionJob>()
                .select("created_at")
                .eq("tenant_id", tenantId)
                .eq("state", ST_PENDING)
                .orderByAsc("created_at")
                .last("LIMIT 1"));
        LocalDateTime oldestPendingAt = null;
        if (!oldest.isEmpty() && oldest.get(0) != null) {
            Object v = oldest.get(0).get("created_at");
            if (v != null) {
                oldestPendingAt = toLocalDateTime(v);
            }
        }

        return new ConversionQueueStats(
                byState.getOrDefault(ST_PENDING, 0L),
                byState.getOrDefault(ST_RUNNING, 0L),
                byState.getOrDefault(ST_DONE, 0L),
                byState.getOrDefault(ST_FAILED, 0L),
                byState.getOrDefault(ST_UNSUPPORTED, 0L),
                total,
                oldestPendingAt);
    }

    /**
     * 把驱动返回的时间值统一成 {@link LocalDateTime}。
     *
     * <p>不直接强转：JDBC 驱动对 {@code DATETIME} 的返回类型随版本和连接参数变化
     * （{@code LocalDateTime} / {@code Timestamp} 都见过），
     * 强转在换驱动版本时会变成运行期 {@code ClassCastException} ——
     * 而这是一个只读的运维查询，崩溃代价与服务不可用等价。
     */
    private static LocalDateTime toLocalDateTime(Object v) {
        if (v instanceof LocalDateTime dt) {
            return dt;
        }
        if (v instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime();
        }
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConversionJobVO retry(Long jobId) {
        SysConversionJob job = require(jobId);
        if (ST_DONE.equals(job.getState())) {
            throw BizException.of(ErrorCode.IMPORT_JOB_STATE_INVALID,
                    "任务已成功，无需重试。要重新生成请换一个 purpose 或用新版本文件");
        }
        // 重试时重新路由：这正是"装好插件后点重试即可"的实现。
        // 如果沿用上次的路由结果，UNSUPPORTED 的任务永远回不来。
        // 路由键是**源格式**（见 converterFor 的说明）
        VaultFile retrySrc = null;
        try {
            retrySrc = vaultFileService.require(job.getSourceFileId());
        } catch (RuntimeException e) {
            log.warn("重试时源文件已不可读：job={} file={}", job.getId(), job.getSourceFileId());
        }
        Optional<PluginRegistry.Resolved<ConverterSpi>> converter = converterFor(retrySrc, job.getTargetFormat());
        if (converter.isEmpty()) {
            jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                    .eq(SysConversionJob::getId, job.getId())
                    .set(SysConversionJob::getState, ST_UNSUPPORTED)
                    .set(SysConversionJob::getPluginCode, null)
                    .set(SysConversionJob::getErrorMessage,
                            "没有能处理 " + sourceExtOf(retrySrc) + " → " + job.getTargetFormat()
                                    + " 的转换器插件")
                    .set(SysConversionJob::getFinishedAt, LocalDateTime.now()));
            return toVO(jobMapper.selectById(job.getId()));
        }

        // ★ 三个字段必须显式写（而不是 updateById + setXxx）：
        //   ① tryCount 清零 —— maxTry 约束的是"自动重试"，不该惩罚人工介入。
        //      不清零的话，一个已自动失败 3 次的任务，人工点重试会被消费者立刻
        //      判定"次数用尽"再次置 FAILED，"装好插件点重试即可"直接失效。
        //   ② errorMessage 清空 —— 否则详情页会一直挂着上次的错误原因。
        //   ③ startedAt 清空 —— 它是僵尸回收的判据，留着旧值会让回收逻辑误判。
        //   前两项在旧的 updateById 写法下**根本不会生效**：MyBatis-Plus 默认的
        //   NOT_NULL 策略会跳过 null 字段，"置 null"被静默忽略。这类 bug 不报错、
        //   不告警，只让界面上的信息与真实状态长期不一致。
        jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                .eq(SysConversionJob::getId, job.getId())
                .set(SysConversionJob::getState, ST_PENDING)
                .set(SysConversionJob::getPluginCode, converter.get().pluginCode())
                .set(SysConversionJob::getTryCount, 0)
                .set(SysConversionJob::getErrorMessage, null)
                .set(SysConversionJob::getStartedAt, null)
                .set(SysConversionJob::getFinishedAt, null));

        // 回读而不是用内存里的 job：上面用的是一次条件更新，
        // 内存对象没有反映写入结果，直接 toVO 会把旧的状态/错误信息返回给前端。
        return toVO(jobMapper.selectById(job.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ConversionRescanResultVO rescan(List<String> states, String targetFormat, int limit) {
        List<String> want = (states == null || states.isEmpty())
                ? List.of(ST_UNSUPPORTED, ST_FAILED) : states;
        int max = limit <= 0 ? 200 : Math.min(limit, 1000);

        List<SysConversionJob> candidates = jobMapper.selectList(Wrappers.<SysConversionJob>lambdaQuery()
                .eq(SysConversionJob::getTenantId, TenantContext.get())
                .in(SysConversionJob::getState, want)
                .eq(StringUtils.hasText(targetFormat), SysConversionJob::getTargetFormat,
                        targetFormat == null ? null : targetFormat.toUpperCase())
                .orderByAsc(SysConversionJob::getId)
                .last("LIMIT " + max));

        int requeued = 0;
        int unsupported = 0;
        List<Long> sample = new ArrayList<>();
        for (SysConversionJob job : candidates) {
            // 路由键是源格式（见 converterFor）。批量重扫时逐条查一次源文件：
            // 候选上限 1000，而"重扫"本来就是低频运维动作 —— 为省这 1000 次主键查询
            // 去做批量预载，换来的是这段代码多一个必须与批量查询保持同步的分支。
            VaultFile src = null;
            try {
                src = vaultFileService.require(job.getSourceFileId());
            } catch (RuntimeException e) {
                log.warn("重扫时源文件已不可读：job={} file={}", job.getId(), job.getSourceFileId());
            }
            Optional<PluginRegistry.Resolved<ConverterSpi>> converter = converterFor(src, job.getTargetFormat());
            if (converter.isEmpty()) {
                // 仍然没有转换器：明确标成 UNSUPPORTED 并写下原因。
                // ★ 不跳过不写 —— "没写"会让这条任务一直挂着上一次的错误信息，
                //   运维看到的是"上次失败的原因"，而那次的原因（没装插件）现在可能已经不成立了。
                jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                        .eq(SysConversionJob::getId, job.getId())
                        .set(SysConversionJob::getState, ST_UNSUPPORTED)
                        .set(SysConversionJob::getPluginCode, null)
                        .set(SysConversionJob::getErrorMessage,
                                "重扫时仍没有能处理 " + sourceExtOf(src) + " → "
                                        + job.getTargetFormat() + " 的转换器插件")
                        .set(SysConversionJob::getFinishedAt, LocalDateTime.now()));
                unsupported++;
                continue;
            }
            // 与 retry 同一套字段处置：tryCount 清零（人工介入不该被自动重试的次数惩罚）、
            // 清掉旧错误与 startedAt（后者是僵尸回收的判据）
            jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                    .eq(SysConversionJob::getId, job.getId())
                    .set(SysConversionJob::getState, ST_PENDING)
                    .set(SysConversionJob::getPluginCode, converter.get().pluginCode())
                    .set(SysConversionJob::getTryCount, 0)
                    .set(SysConversionJob::getErrorMessage, null)
                    .set(SysConversionJob::getStartedAt, null)
                    .set(SysConversionJob::getFinishedAt, null));
            requeued++;
            if (sample.size() < 5) {
                sample.add(job.getId());
            }
        }
        log.info("转换任务批量重扫：候选 {} 条，重新排队 {} 条，仍无转换器 {} 条（target={}）",
                candidates.size(), requeued, unsupported, targetFormat);
        try (var scope = auditService.scope()) {
            // 目标类型用 FILE 而不是自造一个 "CONVERSION"：
            // AclTargets 里没有的类型不会报错，只会让这条审计在按类型查时永远查不到 ——
            // 而"批量把几百条任务重新排队"恰恰是事后要能查到是谁做的那类动作。
            auditService.human("RESCAN_CONVERSIONS", AclTargets.FILE, null, null,
                    kv("scanned", candidates.size(), "requeued", requeued,
                            "stillUnsupported", unsupported, "targetFormat", targetFormat));
        }
        return new ConversionRescanResultVO(requeued, unsupported, candidates.size(),
                targetFormat, sample);
    }

    // ------------------------------------------------------------------

    /**
     * 执行一个任务。返回<b>是否真的执行了</b>（false = 被别人抢走了）。
     *
     * <p><b>★ 抢占必须是 SQL 层的条件更新，不能是"先读后写"。</b>
     * 旧实现是 {@code job.setState(RUNNING)} 然后无条件 {@code updateById} ——
     * 它假设"取出来的任务没人会碰"，而这个假设只在"唯一消费者 + 单线程"下成立。
     * 一旦有两个触发源（本项目的轮询与上传事件就是两个）或两个实例，
     * 同一行会被两个线程同时捞到，于是<b>同一份文件被转换两遍</b>：
     * 产物按哈希去重所以看不出重复文件，但 {@code try_count} 会莫名跳 2、
     * {@code duration_ms} 记的是后一个的值 —— 典型的"没有明显报错但数据说不清"。
     *
     * <p>改成 {@code UPDATE ... WHERE id=? AND state='PENDING'} 并判影响行数之后，
     * 数据库成为唯一的仲裁者：只有把状态从 PENDING 改成 RUNNING 成功的那一方
     * 才继续往下跑。这也顺带让"多实例部署"这件事从"不行"变成"行"——
     * 至少在消费这一环上。
     *
     * <p>同理，收尾的更新也带 {@code state='RUNNING'} 条件，
     * 避免覆盖掉别人（比如僵尸回收）在同一行上做的修改。
     */
    /**
     * 按<b>源格式</b>选转换器 —— {@code sys_plugin.supported_keys} 的语义是"我能读什么"。
     *
     * <p>★ 2026-10-23 修正：此前用的是 {@code targetFormat}（目标格式）。
     * 后果是 {@code PDF} 这个目标命中了 PDF 光栅化插件（它的 keys 里也写着 {@code pdf}），
     * 于是 STEP 文件被丢给 PDFBox 解析，得到
     * {@code IOException: End-of-File, expected line at offset 21} 并被记成 <b>FAILED</b>。
     *
     * <p>这两种状态对运维的含义完全相反：{@code UNSUPPORTED} = 去装插件；
     * {@code FAILED} = 去查日志。而这个场景的真正原因是"没装几何内核"，
     * 恰恰是前者。更糟的是 {@code docs/14} 写的是"STEP 返回 UNSUPPORTED（有意行为）"，
     * 代码却在返回 FAILED —— 文档与实现相反，两边都不可信。
     *
     * <p>已知局限：同一源格式有多个目标（STEP→glTF / STEP→JT）时，元数据里没有
     * "目标格式"这一维，只能按 {@code priority} 取第一个。要支持并存得给插件加
     * target 声明；当前两个 CAD 插件都默认停用，先记为待办（docs/29）。
     */
    private Optional<PluginRegistry.Resolved<ConverterSpi>> converterFor(VaultFile src) {
        return converterFor(src, null);
    }

    /**
     * 路由键是<b>源格式</b>（见上面 convertFor 与 docs/20 坑 127），
     * {@code targetFormat} 只用于筛选"能写出这个目标"的插件。
     *
     * @param targetFormat 目标格式；null = 不限目标（能力自检之类的只读场景）
     */
    private Optional<PluginRegistry.Resolved<ConverterSpi>> converterFor(VaultFile src,
                                                                         String targetFormat) {
        String key = sourceExtOf(src);
        if (!StringUtils.hasText(key)) {
            // key 传 null 在 resolve 里表示"这个类型下随便取一个"——
            // 那正是最危险的默认：任何一个转换器都会被选中，然后拿不支持的内容去解析。
            return Optional.empty();
        }
        // ★ 走双键路由：STEP→glTF 与 STEP→JT 是两个插件，只按源格式筛会永远选中
        //   priority 更高的那个，另一个客户装了也用不上。
        return pluginRegistry.resolve2(TYPE_CONVERTER, key,
                targetFormat == null ? null : targetFormat.trim().toLowerCase(Locale.ROOT),
                ConverterSpi.class);
    }

    /** 源文件扩展名（小写）；取不到时返回 null，由调用方按"无法路由"处理 */
    private static String sourceExtOf(VaultFile f) {
        if (f == null) {
            return null;
        }
        if (StringUtils.hasText(f.getFileExt())) {
            return f.getFileExt().trim().toLowerCase(Locale.ROOT);
        }
        String name = f.getFileName();
        if (!StringUtils.hasText(name) || !name.contains(".")) {
            return null;
        }
        return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    /** Runs one claimed job and stores its result. Each job commits on its own. */
    private boolean runOne(SysConversionJob job) {
        // 路由键是**源格式**（见 converterFor）：它回答"这个插件能读什么"。
        // 源文件读不到时也在这里判掉 —— 没有源格式就没有路由依据，
        // 硬拿目标格式去路由正是把 STEP 交给 PDFBox 的那条路。
        VaultFile src = null;
        try {
            src = vaultFileService.require(job.getSourceFileId());
        } catch (RuntimeException e) {
            log.warn("转换任务的源文件已不可读：job={} file={}", job.getId(), job.getSourceFileId());
        }
        Optional<PluginRegistry.Resolved<ConverterSpi>> resolved = converterFor(src);
        if (resolved.isEmpty()) {
            // 排队期间插件被停用了，或者源格式没有任何插件声明能读。
            // 改成 UNSUPPORTED 而不是 FAILED —— 原因仍然是"没有能力处理"，不是"处理出错"。
            int n = jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                    .eq(SysConversionJob::getId, job.getId())
                    .eq(SysConversionJob::getState, ST_PENDING)
                    .set(SysConversionJob::getState, ST_UNSUPPORTED)
                    .set(SysConversionJob::getPluginCode, null)
                    .set(SysConversionJob::getErrorMessage, src == null
                            ? "源文件已不可读，无法确定用什么转换器"
                            : "没有能处理 " + sourceExtOf(src) + " → " + job.getTargetFormat()
                                    + " 的转换器插件")
                    .set(SysConversionJob::getFinishedAt, LocalDateTime.now()));
            return n > 0;
        }

        String pluginCode = resolved.get().pluginCode();

        // ---- 抢占 ----
        int claimed = jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                .eq(SysConversionJob::getId, job.getId())
                .eq(SysConversionJob::getState, ST_PENDING)
                .set(SysConversionJob::getState, ST_RUNNING)
                .set(SysConversionJob::getStartedAt, LocalDateTime.now())
                .set(SysConversionJob::getPluginCode, pluginCode)
                // 用 SQL 表达式自增而不是"读出旧值 +1 再写回"：
                // 后者在并发下会丢更新，前者由数据库保证原子。
                .setSql("try_count = try_count + 1"));
        if (claimed == 0) {
            log.debug("转换任务 {} 已被其他消费者抢占，本次跳过", job.getId());
            return false;
        }

        long t0 = System.currentTimeMillis();
        String finalState = ST_FAILED;
        String errorMessage = null;
        Long outputFileId = null;
        try {
            byte[] content = vaultFileService.read(src.getId());
            ConvertedFile out = resolved.get().impl().convert(new ConvertRequest(
                    src.getId(), src.getFileName(), src.getFileExt(), content,
                    job.getTargetFormat(), job.getPurpose(), null));

            // 产物也进仓库（同样按哈希去重）。产物是"生成的"，不是"某人上传的"，
            // 所以 sourceType 用 CONVERTED —— 审计上要能区分这两类。
            VaultFile produced = vaultFileService.store(
                    out.fileName() == null ? fallbackName(src, job) : out.fileName(),
                    out.mimeType(), out.content(), "CONVERTED");

            outputFileId = produced.getId();
            finalState = ST_DONE;
        } catch (Exception e) {
            // 走到这里才是真正的 FAILED：插件跑了但出错。error_message 里留原始异常，
            // 因为这一类问题必须能顺藤摸瓜到插件内部。
            errorMessage = truncate(e.getClass().getSimpleName() + ": " + e.getMessage(), 1000);
            log.warn("转换任务 {} 失败（插件 {}）：{}", job.getId(), pluginCode, e.toString());
        }

        // ---- 收尾 ----
        // 统一在 finally 之外、用一次带条件的更新收尾：状态、产物、错误、
        // 耗时、完成时间必须**一起**落库。旧实现把 errorMessage 的写入放在
        // updateById 里，而 MyBatis-Plus 默认的 NOT_NULL 策略会跳过 null 字段 ——
        // 于是"上一次失败、这一次成功"的任务会把上次的错误信息一直留着
        // （详情页显示"转换成功"却挂着一条错误原因）。用 wrapper 显式 set，
        // 成功时才能真正写 NULL 把它清掉。
        jobMapper.update(null, Wrappers.<SysConversionJob>lambdaUpdate()
                .eq(SysConversionJob::getId, job.getId())
                .eq(SysConversionJob::getState, ST_RUNNING)
                .set(SysConversionJob::getState, finalState)
                .set(SysConversionJob::getOutputFileId, outputFileId)
                .set(SysConversionJob::getErrorMessage, errorMessage)
                .set(SysConversionJob::getDurationMs, (int) (System.currentTimeMillis() - t0))
                .set(SysConversionJob::getFinishedAt, LocalDateTime.now()));

        // ★ 转换成功 = 轻量化产物已就绪，要把这件事写回文档迭代。
        //   放在这里（而不是"谁第一次点预览谁补"）是因为所有卖出去的"SLA"都依赖它：
        //   列表要显示"能不能直接预览"、发放要判断"能不能给电子版"、
        //   而它们都不会先替用户点一次预览。
        if (ST_DONE.equals(finalState)) {
            markLightweightReady(job);
        }
        return true;
    }

    /**
     * 回写 {@code doc_iteration.is_lightweight_ready}。
     *
     * <p>任务是挂在迭代上的（{@code owner_type=DOC_ITERATION}），所以这里知道该更新哪一行。
     * 没有归属的任务（例如直接按 fileId 提交的转换）不写 —— 那件事由它的提交方负责。
     */
    private void markLightweightReady(SysConversionJob job) {
        if (!"DOC_ITERATION".equalsIgnoreCase(job.getOwnerType()) || job.getOwnerId() == null) {
            return;
        }
        iterationMapper.update(null, Wrappers.<DocIteration>lambdaUpdate()
                .eq(DocIteration::getId, job.getOwnerId())
                .eq(DocIteration::getIsLightweightReady, Boolean.FALSE)
                .set(DocIteration::getIsLightweightReady, Boolean.TRUE));
    }

    private String fallbackName(VaultFile src, SysConversionJob job) {
        String base = src.getFileName() == null ? ("file-" + src.getId()) : src.getFileName();
        int i = base.lastIndexOf('.');
        if (i > 0) {
            base = base.substring(0, i);
        }
        return base + "." + job.getTargetFormat().toLowerCase();
    }

    private SysConversionJob require(Long jobId) {
        SysConversionJob job = jobMapper.selectById(jobId);
        if (job == null || !java.util.Objects.equals(job.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.NOT_FOUND, "转换任务不存在：" + jobId);
        }
        return job;
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * 给用户看的"下一步该做什么"。
     *
     * <p>★ 必须由**任务行本身**推导，而不是在提交时算好再当参数传进来。
     * 只在提交响应里带提示的后果是：轮询详情、列表、幂等重复提交这三条路径全拿不到，
     * 而 UNSUPPORTED 的任务恰恰就是靠这句提示告诉用户"去补哪个插件"——
     * 提示丢了，用户只看到一个没有解释的状态码。
     * （这就是验收里暴露出来的：第二次提交同一个 STEP 文件走了幂等分支，hint 直接变 null。）
     *
     * <p>推导成纯函数还有一个好处：重试路径、排队期间插件被停用这条路径
     * 不需要各自记得拼提示语，改文案也只改一处。
     */
    private static String hintOf(SysConversionJob j) {
        String fmt = j.getTargetFormat() == null ? "" : j.getTargetFormat().toLowerCase();
        if (ST_UNSUPPORTED.equals(j.getState())) {
            return "当前没有安装支持 " + j.getTargetFormat() + " 的转换器。"
                    + "请在 sys_plugin 里登记一条 CONVERTER 插件，并在 supported_keys 里加入 "
                    + fmt + "（登记后点重试即可，不必重新上传文件）";
        }
        if (ST_FAILED.equals(j.getState())) {
            return "转换失败：先看 errorMessage 定位原因；修好后点重试，不必重新上传文件";
        }
        return null;
    }

    private ConversionJobVO toVO(SysConversionJob j) {
        return new ConversionJobVO(
                j.getId(), j.getSourceFileId(), j.getTargetFormat(), j.getPurpose(),
                j.getPluginCode(), j.getOwnerType(), j.getOwnerId(), j.getOutputFileId(),
                j.getState(), j.getPriority(), j.getTryCount(), j.getDurationMs(),
                j.getErrorMessage(), j.getCreatedAt(), j.getStartedAt(), j.getFinishedAt(),
                hintOf(j));
    }
}
