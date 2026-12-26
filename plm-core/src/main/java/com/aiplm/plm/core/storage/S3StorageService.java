package com.aiplm.plm.core.storage;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.UploadObjectArgs;
import io.minio.errors.ErrorResponseException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * S3 协议对象存储。写入介质设为 {@code plm.storage.type=s3} 时启用。
 *
 * <p><b>它解决的唯一问题是多实例</b>：{@link LocalStorageService} 把字节放在
 * 进程所在机器的磁盘上，两个实例部署时 A 传的附件 B 读不到 —— 而 MySQL 元数据
 * 只有一份，所以从数据侧完全看不出异常，表现是"附件时有时无"。
 * 换成对象存储后，"字节在哪"与"进程在哪台机器"解耦。
 *
 * <p><b>与本地实现在语义上的三处差异</b>（都是介质特性决定的，不能假装没有）：
 * <ol>
 *   <li><b>{@code allocateTemp} 分配的是<b>本机</b>临时文件</b>，不是"存储同介质"。
 *       本地实现必须同介质，是为了让"归位"是一次原子的 {@code move}；
 *       S3 没有本地路径可 move，所以 {@link #putFromFile} 是"上传 + 删除临时文件"。
 *       上传本身（PUT Object）在 S3 侧是原子的：要么对象完整出现，要么不存在，
 *       不会出现"半个文件可读"。所以最终一致性不比本地实现差。</li>
 *   <li><b>没有"文件被占用"的可能</b>：同一个 key 重复 PUT 在 S3 上是幂等的覆盖。
 *       这里仍然保留"已存在就跳过"的判断，是为了省一次上传流量，而不是为了正确性。</li>
 *   <li><b>{@code size} 需要一次网络往返</b>（HEAD），本地实现是 {@code stat}。
 *       调用频次高的路径（下载前校验）要接受这点成本；对象存储的 HEAD 通常 <5ms。</li>
 * </ol>
 *
 * <p><b>启动期就校验连通性</b>：存储不可用时，应用"起来了"比"起不来"更糟 ——
 * 所有上传都会失败，而健康检查是绿的。所以这里做 {@code bucketExists}，
 * 失败直接抛异常让容器退出并由编排重启（compose 的 {@code restart: unless-stopped}）。
 * 校验带一个<b>有限重试窗口</b>（默认约 30 秒）：编排只保证存储"先启动"、不保证"先就绪"，
 * 没有这个窗口会出现"应用启动失败 → 重启 → 又失败"的启动循环，而真实原因只是差几秒。
 * 窗口用尽仍失败即退出，<b>不会</b>静默退回本地盘（那会造成两个实例写到两个地方的数据分裂）。
 *
 * <p><b>桶不存在时自动创建</b>：只对自建 MinIO 有意义（客户侧 AWS/OSS 通常预先建桶、
 * 且账号无 CreateBucket 权限）。创建失败会打 WARN 并按"桶不可用"处理，
 * 提示运维去手工建桶 —— 比抛一个 "Access Denied" 让人猜要清楚。
 */
@Slf4j
@Component
public class S3StorageService implements StorageService {

    @Value("${plm.storage.s3.endpoint:}")
    private String endpoint;

    @Value("${plm.storage.s3.access-key:}")
    private String accessKey;

    @Value("${plm.storage.s3.secret-key:}")
    private String secretKey;

    @Value("${plm.storage.s3.bucket:ai-plm-vault}")
    private String bucket;

    @Value("${plm.storage.s3.region:us-east-1}")
    private String region;

    /** 写入介质是否是 S3。不是的话本类只作为"历史介质"存在，不该要求凭据齐全 */
    @Value("${plm.storage.type:local}")
    private String configuredType;

    /**
     * 启动期探测桶的重试次数（默认 15 次 × 2s ≈ 30s 窗口）。
     *
     * <p>为什么需要重试：<b>容器编排的 {@code depends_on} 只保证"启动顺序"、不保证"就绪"</b>。
     * 对象存储进程通常先 listen 端口、再加载元数据，中间这段时间的请求会被直接
     * 关闭（okhttp 表现为 {@code unexpected end of stream} / {@code EOFException}）。
     * 应用若此刻启动就会失败退出、被编排重启、再失败 —— 表现为"启动循环"，
     * 而真实原因只是差了几秒。所以启动期给一个<b>有限</b>窗口。
     *
     * <p>为什么不干脆降级到本地盘：见 {@link #ensureBucket()} —— 静默换介质会造成数据分裂。
     * 重试次数用尽仍然抛异常，fail-fast 的语义没有变。
     */
    @Value("${plm.storage.s3.init-retry-times:15}")
    private int initRetryTimes;

    /** 启动期探测桶的重试间隔（毫秒），见 {@link #initRetryTimes} */
    @Value("${plm.storage.s3.init-retry-interval-ms:2000}")
    private long initRetryIntervalMs;

    private MinioClient client;

    private boolean isPrimary() {
        return "s3".equalsIgnoreCase(configuredType);
    }

    /**
     * Creates the client and makes sure the bucket exists. Missing settings stop the startup only
     * when S3 is the active storage.
     */
    @PostConstruct
    void init() {
        boolean primary = isPrimary();
        if (endpoint == null || endpoint.isBlank()) {
            if (primary) {
                throw new IllegalStateException("plm.storage.type=s3 但 plm.storage.s3.endpoint 为空。"
                        + "例：http://minio:9000 或 https://s3.ap-east-1.amazonaws.com");
            }
            log.info("[storage] 未配置 S3 endpoint，本实现仅注册为历史介质（当前写入介质={}）", configuredType);
            return;
        }
        if (accessKey == null || accessKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            if (primary) {
                throw new IllegalStateException("plm.storage.type=s3 但 access-key / secret-key 为空。"
                        + "凭据只应从环境变量或密钥管理注入，不要写进 application.yml。");
            }
            log.info("[storage] 未配置 S3 凭据，本实现仅注册为历史介质");
            return;
        }
        this.client = MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                .region(region)
                .build();
        if (!primary) {
            log.info("[storage] S3 历史介质已注册（endpoint={} bucket={}），当前写入介质={}", endpoint, bucket, configuredType);
            return;
        }
        ensureBucket();
    }

    /**
     * 确认桶可用；不存在则尝试创建。
     *
     * <p>失败抛异常（而不是 WARN）：写入介质不可用时，"能启动"是假象 ——
     * 用户第一次上传才会发现，而那时错误信息里只有 S3 的 XML 错误码。
     *
     * <p><b>只重试网络类异常</b>：{@code ErrorResponseException} 说明对端<b>已经应答了</b>，
     * 只是凭据或桶权限不对 —— 这是确定性问题，重试 15 次只会让启动慢 30 秒然后报同样的错。
     * 只有"连不上 / 连接被重置"才值得等。
     */
    private void ensureBucket() {
        int attempts = Math.max(1, initRetryTimes);
        long interval = Math.max(0L, initRetryIntervalMs);
        Exception last = null;
        for (int i = 1; i <= attempts; i++) {
            try {
                probeBucket();
                log.info("[storage] 类型=S3 endpoint={} bucket={} region={}（多实例共享同一桶）",
                        endpoint, bucket, region);
                return;
            } catch (ErrorResponseException e) {
                // 对端已应答 ⇒ 不是"没起来"，是凭据/权限问题，立即失败
                throw new IllegalStateException("S3 拒绝访问（已连通 ⇒ 属凭据或桶权限问题，不是没启动）：endpoint="
                        + endpoint + " bucket=" + bucket + "：" + e.getMessage()
                        + "。检查 access-key / secret-key 与该账号对桶的权限；"
                        + "若桶不存在且报 AccessDenied，通常是账号无 CreateBucket 权限，请由运维预先建桶。", e);
            } catch (Exception e) {
                last = e;
                if (i < attempts) {
                    log.warn("[storage] S3 尚未就绪（{}/{}）：{} —— {}ms 后重试（容器编排不保证存储比应用先就绪）",
                            i, attempts, e.getMessage(), interval);
                    sleepQuietly(interval);
                }
            }
        }
        // 窗口时长按实际等待时间算（attempts-1 次间隔）；不足 1 秒就报毫秒，
        // 否则会打出"约 0 秒仍失败"这种读起来像 bug 的话
        long windowMs = (long) Math.max(1, attempts - 1) * interval;
        String window = windowMs < 1000 ? windowMs + " 毫秒" : (windowMs / 1000) + " 秒";
        throw new IllegalStateException("S3 不可达：" + endpoint + "（bucket=" + bucket + "）："
                + (last == null ? "" : last.getMessage())
                + "。已重试 " + attempts + " 次 / 等待约 " + window + " 仍失败。"
                + "检查服务是否启动、网络与凭据；若是自建存储，确认其已完成初始化。", last);
    }

    /** 一次真实的桶探测：存在则跳过，不存在则创建 */
    private void probeBucket() throws Exception {
        boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
        if (!exists) {
            try {
                client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                log.info("[storage] 已创建 S3 桶 {}", bucket);
            } catch (Exception createEx) {
                throw new IllegalStateException("S3 桶 " + bucket + " 不存在且创建失败（可能是账号无 CreateBucket 权限）："
                        + createEx.getMessage() + "。请由运维预先建桶后重启。", createEx);
            }
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public String type() {
        return "S3";
    }

    @Override
    public String describeRoot() {
        return "s3://" + endpoint + "/" + bucket;
    }

    @Override
    public void putFromFile(String key, Path source) {
        requireClient();
        try {
            if (source == null || !Files.exists(source)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "待上传的临时文件不存在：" + source);
            }
            // "已存在就跳过"只为省流量：key 由内容哈希生成 ⇒ 已存在即字节相同
            if (exists(key)) {
                Files.deleteIfExists(source);
                return;
            }
            client.uploadObject(UploadObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .filename(source.toString())
                    .contentType("application/octet-stream")
                    .build());
            // 上传成功后删除本地临时文件：这是 putFromFile "move" 语义在对象存储上的等价物。
            // 不删会堆在磁盘上 —— 大文件上传几次就能把容器写满，且没有任何报错。
            Files.deleteIfExists(source);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "上传到对象存储失败：" + e.getMessage());
        }
    }

    @Override
    public void putBytes(String key, byte[] content) {
        requireClient();
        if (content == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文件内容为空");
        }
        try {
            if (exists(key)) {
                return;
            }
            try (ByteArrayInputStream in = new ByteArrayInputStream(content)) {
                client.putObject(PutObjectArgs.builder()
                        .bucket(bucket)
                        .object(key)
                        .stream(in, content.length, -1)
                        .contentType("application/octet-stream")
                        .build());
            }
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "写入对象存储失败：" + e.getMessage());
        }
    }

    @Override
    public InputStream openStream(String key) {
        requireClient();
        try {
            return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (ErrorResponseException e) {
            throw notFoundOrElse(key, e);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.NOT_FOUND, "读取对象存储失败（" + key + "）：" + e.getMessage());
        }
    }

    @Override
    public byte[] readAllBytes(String key) {
        // try-with-resources 是必须的：S3 的响应流不关会把连接留在池里，
        // 泄漏到一定数量后所有请求都卡在"等待可用连接"，且日志里没有任何线索。
        try (InputStream in = openStream(key)) {
            return in.readAllBytes();
        } catch (BizException e) {
            throw e;
        } catch (IOException e) {
            throw BizException.of(ErrorCode.NOT_FOUND, "读取对象存储失败（" + key + "）：" + e.getMessage());
        }
    }

    @Override
    public boolean exists(String key) {
        requireClient();
        try {
            client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            return true;
        } catch (ErrorResponseException e) {
            return false;
        } catch (Exception e) {
            // 网络异常不能当成"不存在"：那会让上层以为文件丢了并触发补写，
            // 补写又失败，最后报出来的错误与真实原因（S3 不可达）完全无关。
            throw BizException.of(ErrorCode.PARAM_INVALID, "查询对象存储失败（" + key + "）：" + e.getMessage());
        }
    }

    @Override
    public long size(String key) {
        requireClient();
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
            return stat.size();
        } catch (ErrorResponseException e) {
            return -1L;
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "查询对象大小失败（" + key + "）：" + e.getMessage());
        }
    }

    @Override
    public Path allocateTemp() {
        // 注意：这不是"存储同介质"（见类注释第 1 条）。放在系统临时目录，
        // 因为上传是"先落临时文件 → 算哈希 → 上传"，临时区只在归档前有意义。
        try {
            Path dir = Paths.get(System.getProperty("java.io.tmpdir"), "plm-s3");
            Files.createDirectories(dir);
            return Files.createTempFile(dir, "up-", ".part");
        } catch (IOException e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "创建临时文件失败：" + e.getMessage());
        }
    }

    @Override
    public void delete(String key) {
        requireClient();
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "删除对象失败（" + key + "）：" + e.getMessage());
        }
    }

    private void requireClient() {
        if (client == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "当前实例未启用 S3 介质（缺 endpoint 或凭据），无法读写 S3 上的文件。"
                            + "请检查 plm.storage.s3.* 配置。");
        }
    }

    private BizException notFoundOrElse(String key, ErrorResponseException e) {
        String code = e.errorResponse() == null ? "" : e.errorResponse().code();
        if ("NoSuchKey".equals(code) || "NoSuchBucket".equals(code)) {
            return BizException.of(ErrorCode.NOT_FOUND,
                    "文件内容缺失（元数据存在但对象存储里没有）：" + key + "（" + describeRoot() + "）");
        }
        return BizException.of(ErrorCode.NOT_FOUND, "读取对象存储失败（" + key + "）：" + code);
    }
}
