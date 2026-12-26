package com.aiplm.plm.core.storage;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;

/**
 * 本地磁盘存储。
 *
 * <p>适用于单机部署与开发环境。多实例部署时必须换成共享介质的实现
 * （S3 / MinIO / NFS），否则会出现"A 传的附件 B 读不到"——
 * 而这个症状从数据库侧完全看不出来，因为元数据是共享的。
 *
 * <p><b>★ 为什么本类不再用 {@code @ConditionalOnProperty} 限定</b>：
 * 原来它只在 {@code plm.storage.type=local} 时注册，于是切到 s3 之后这个 bean
 * 直接消失 —— 而 {@code vault_file} 里历史行的 {@code storage_type} 仍是 {@code LOCAL}。
 * 注释写着"两种介质可以共存"，代码却只能加载一种：历史附件全部"内容缺失"。
 * 现在它<b>始终注册</b>，由 {@link StorageRegistry} 决定谁是写入介质；
 * 切换存储后旧文件仍能按 {@code storage_type} 找到本实现读出来。
 *
 * <p>代价是 {@code @PostConstruct} 不能再"无条件硬校验可写"：S3 部署的机器上
 * 本地存储根可能根本不该存在。所以校验分两档 ——
 * 作为<b>写入介质</b>时硬失败，作为<b>历史介质</b>时只告警。
 */
@Slf4j
@Component
public class LocalStorageService implements StorageService {

    /**
     * 存储根目录。默认 {@code var/vault}（不进版本库）。
     *
     * <p>用"账号 / 两级散列"的子目录结构，理由有两个很实际的：
     * <ol>
     *   <li>单目录堆几十万个文件时，文件系统的目录项查找会明显变慢（ext4/NTFS 都如此）；</li>
     *   <li>将来按项目或租户拆分存储时，只要改这一级目录，不用动已有数据。</li>
     * </ol>
     *
     * <p><b>默认值是相对路径，这是危险的</b>：解析结果取决于进程的工作目录
     * （{@code mvn spring-boot:run} 的工作目录是模块目录、{@code java -jar} 是项目根），
     * 于是"换个方式启动"就等于换了一个存储根，而 MySQL 元数据是同一份 ——
     * 表现为附件突然"内容缺失"。所以启动时必须把解析后的绝对路径打进日志。
     */
    @Value("${plm.vault.root:var/vault}")
    private String root;

    /** 配置的写入介质；用来判断本实现是"主"还是"历史只读" */
    @Value("${plm.storage.type:local}")
    private String configuredType;

    /** 临时区：与存储同介质，保证"归位"这一步是原子的 move 而不是跨分区复制 */
    private static final String TMP_DIR = ".tmp";

    private final SecureRandom random = new SecureRandom();

    /** Logs the storage folder at startup and fails early if it cannot be written. */
    @PostConstruct
    void logRoot() {
        boolean isPrimary = "local".equalsIgnoreCase(configuredType) || configuredType == null || configuredType.isBlank();
        log.info("[storage] 类型=LOCAL 存储根目录 = {}（配置项 plm.vault.root={}，当前{}写入介质）",
                describeRoot(), root, isPrimary ? "为" : "不是");
        try {
            Files.createDirectories(rootAbs());
            Files.createDirectories(rootAbs().resolve(TMP_DIR));
        } catch (IOException e) {
            if (isPrimary) {
                // 启动期就把话说清楚：写不了盘的话，后面所有上传都会失败，
                // 而且失败点离这里很远（用户点上传时），排查成本高得多。
                throw new IllegalStateException("存储根目录不可写：" + describeRoot(), e);
            }
            // 非写入介质：这个目录只是用来读历史 LOCAL 文件的，建不出来不影响启动。
            // 真去读时 openStream 会给出"内容缺失"，比在这里阻止启动更贴近事实。
            log.warn("[storage] 本地历史介质目录不可用（{}）：{}。当前写入介质不是 LOCAL，"
                    + "若库里存在 storage_type=LOCAL 的历史文件，它们将无法读取 —— "
                    + "这是预期中的降级，不是故障。", describeRoot(), e.getMessage());
        }
    }

    @Override
    public String type() {
        return "LOCAL";
    }

    @Override
    public String describeRoot() {
        return rootAbs().toString();
    }

    private Path rootAbs() {
        return Paths.get(root).toAbsolutePath().normalize();
    }

    /**
     * key → 绝对路径。
     *
     * <p><b>必须防目录穿越</b>：{@code storage_path} 是数据库里的数据，理论上可被写坏
     * （或被人为改坏）。一旦被写成 {@code ../../etc/passwd}，下载接口就成了任意文件读取。
     * 校验方式是"解析后的绝对路径必须仍在根目录之下"—— 用字符串前缀比较是不够的，
     * 因为 {@code ..} 只有在规范化之后才显现。
     */
    private Path resolve(String key) {
        if (key == null || key.isBlank()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "存储 key 为空");
        }
        Path base = rootAbs();
        Path p = base.resolve(key).normalize();
        if (!p.startsWith(base)) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "非法的存储路径（越出仓库根目录）：" + key);
        }
        return p;
    }

    @Override
    public void putFromFile(String key, Path source) {
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            if (Files.exists(target)) {
                // key 由内容哈希生成 ⇒ 已存在即字节相同，无需覆盖。
                // 覆盖的真实代价：可能打断正在读它的线程（Windows 上直接抛"文件被占用"）。
                return;
            }
            try {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                // 同介质时 ATOMIC_MOVE 总能成功；失败通常是文件系统不支持（如某些网络盘）。
                // 退化为普通 move：仍然不是"复制"，不会让内存随文件大小增长。
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "写入文件失败：" + ex.getMessage());
        }
    }

    @Override
    public void putBytes(String key, byte[] content) {
        if (content == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文件内容为空");
        }
        Path p = resolve(key);
        try {
            Files.createDirectories(p.getParent());
            if (!Files.exists(p)) {
                Files.write(p, content);
            }
        } catch (IOException ex) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "写入文件失败：" + ex.getMessage());
        }
    }

    @Override
    public InputStream openStream(String key) {
        Path p = resolve(key);
        if (!Files.exists(p)) {
            throw missing(key, p);
        }
        try {
            return Files.newInputStream(p);
        } catch (IOException ex) {
            throw BizException.of(ErrorCode.NOT_FOUND, "打开文件失败：" + ex.getMessage());
        }
    }

    @Override
    public byte[] readAllBytes(String key) {
        Path p = resolve(key);
        if (!Files.exists(p)) {
            throw missing(key, p);
        }
        try {
            return Files.readAllBytes(p);
        } catch (IOException ex) {
            throw BizException.of(ErrorCode.NOT_FOUND, "读取文件失败：" + ex.getMessage());
        }
    }

    @Override
    public boolean exists(String key) {
        return Files.exists(resolve(key));
    }

    @Override
    public long size(String key) {
        Path p = resolve(key);
        if (!Files.exists(p)) {
            return -1L;
        }
        try {
            return Files.size(p);
        } catch (IOException ex) {
            return -1L;
        }
    }

    @Override
    public Path allocateTemp() {
        Path dir = rootAbs().resolve(TMP_DIR);
        try {
            Files.createDirectories(dir);
            return dir.resolve(System.nanoTime() + "-" + Long.toHexString(random.nextLong()) + ".part");
        } catch (IOException ex) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "创建临时文件失败：" + ex.getMessage());
        }
    }

    @Override
    public void delete(String key) {
        Path p = resolve(key);
        try {
            Files.deleteIfExists(p);
        } catch (IOException ex) {
            // 删除失败不该让上层事务回滚：元数据已经决定要撤，残留的 blob 是无主垃圾，
            // 交给巡检任务清理比在这里抛异常更合理（抛了会导致"元数据删不掉"）。
            log.warn("[storage] 物理文件删除失败，残留将由巡检清理：key={} err={}", key, ex.getMessage());
        }
    }

    /**
     * 内容缺失 —— 存储层最需要立刻报警的状态。
     *
     * <p>报错里必须同时带上<b>相对 key</b>、<b>解析后的绝对路径</b>与<b>当前存储根</b>：
     * 这三条都在，才能一眼看出"上传时的根"与"现在读的根"不是同一个目录；
     * 否则运维只会看到一句"找不到文件"，然后在磁盘上瞎找。
     */
    private BizException missing(String key, Path resolved) {
        return BizException.of(ErrorCode.NOT_FOUND,
                "文件内容缺失（元数据存在但存储路径下找不到）：" + key
                        + "；当前存储根=" + describeRoot() + "，解析后=" + resolved
                        + "。若与上传时的工作目录不同，请核对配置项 plm.vault.root。");
    }
}
