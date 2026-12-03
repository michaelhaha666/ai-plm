package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.mapper.VaultFileMapper;
import com.aiplm.plm.core.service.VaultFileService;
import com.aiplm.plm.core.storage.StorageRegistry;
import com.aiplm.plm.core.storage.StorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 文件仓库实现。
 *
 * <p><b>职责边界（重构后）</b>：本类只管"元数据 + 去重 + 引用计数"这三件与介质无关的事；
 * 字节的存放与取回全部委托给 {@link StorageService}。
 * 这样换存储（本地盘 → S3/MinIO/NFS）时不需要动这个类，
 * 而 {@code vault_file.storage_type} 列会让历史行与新增行可以共存。
 *
 * <p><b>一个刻意的残留问题</b>：文件落盘发生在数据库事务<b>内部</b>。
 * 若事务回滚，已经归位的物理文件就成了无主 blob（反之在 insert 前落盘也一样）。
 * 彻底消除它需要引入二阶段提交或"先写元数据为 PENDING 再补内容"的状态机，
 * 成本明显高于收益。当前的取舍是：宁可留下可被巡检回收的孤儿 blob，
 * 也不要让"文件写成功了但元数据丢了"—— 后者用户完全无法感知。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VaultFileServiceImpl implements VaultFileService {

    private final VaultFileMapper vaultMapper;
    /** 按 vault_file.storage_type 路由到具体介质；不能直接注入 StorageService（见 StorageRegistry 类注释） */
    private final StorageRegistry storageRegistry;

    // ------------------------------------------------------------------
    // 入库
    // ------------------------------------------------------------------

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VaultFile store(String fileName, String mimeType, byte[] content, String sourceType) {
        if (content == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文件内容为空");
        }
        String hash = sha256(content);
        return persist(fileName, mimeType, sourceType, hash, content.length,
                key -> storageRegistry.primary().putBytes(key, content));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VaultFile storeStream(String fileName, String mimeType, InputStream in,
                                 long declaredSize, String sourceType) {
        if (in == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文件内容为空");
        }
        Path tmp = storageRegistry.primary().allocateTemp();
        String hash;
        long actualSize;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            // DigestInputStream 让"落盘"和"算哈希"合并成一次遍历 ——
            // 不需要为了算哈希先读一遍内存，这是内存占用与文件大小解耦的关键。
            try (InputStream dis = new DigestInputStream(new BufferedInputStream(in), md);
                 OutputStream out = Files.newOutputStream(tmp)) {
                dis.transferTo(out);
            }
            hash = HexFormat.of().formatHex(md.digest());
            actualSize = Files.size(tmp);
        } catch (Exception ex) {
            deleteQuietly(tmp);
            throw BizException.of(ErrorCode.PARAM_INVALID, "接收上传文件失败：" + ex.getMessage());
        }
        if (declaredSize > 0 && declaredSize != actualSize) {
            // 不拦截，只记录：某些客户端（含部分浏览器与代理）的 content-length 本来就不可靠，
            // 以实际落盘字节为准才是对的。但差异值得留痕，它常是"传输被截断"的第一信号。
            log.warn("[vault] 上传声明大小与实际不符：declared={} actual={} file={}",
                    declaredSize, actualSize, fileName);
        }
        try {
            return persist(fileName, mimeType, sourceType, hash, actualSize,
                    key -> storageRegistry.primary().putFromFile(key, tmp));
        } finally {
            // 去重命中时 putFromFile 没被调用，临时文件还在，必须清掉。
            // 未命中时它已被 move 走，这里是 no-op —— 两种情况用同一句收尾，不必分叉。
            deleteQuietly(tmp);
        }
    }

    /**
     * 入库的共同后半段：去重 → （必要时补写物理文件）→ 加引用或新建元数据。
     *
     * @param writer 把内容写到指定 key 的动作；两种入库路径的唯一差异就在这里
     */
    private VaultFile persist(String fileName, String mimeType, String sourceType,
                              String hash, long size, Consumer<String> writer) {
        long tenantId = TenantContext.get();

        // 先按哈希查：命中就只加引用计数。这是"同内容只存一份"的落点。
        // 注意查重**不按文件名**，同名不同内容必须各存一份（否则会串图）。
        VaultFile exist = vaultMapper.selectOne(Wrappers.<VaultFile>lambdaQuery()
                .eq(VaultFile::getTenantId, tenantId)
                .eq(VaultFile::getContentHash, hash)
                .eq(VaultFile::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (exist != null) {
            StorageService holder = storageRegistry.byType(exist.getStorageType());
            if (!holder.exists(exist.getStoragePath())) {
                // ★ 哈希命中只证明"内容应该一样"，**不证明内容还在**。
                //   存储根目录若是相对路径，解析结果取决于进程工作目录，
                //   换一种启动方式就会指向另一个目录，而 MySQL 元数据仍是同一份 ——
                //   于是老文件的物理体"消失"。若这里直接短路返回，坏状态会**永久化**：
                //   同内容反复上传只会复用那条坏元数据、永远不补写文件，
                //   用户看到的是"这个附件永远打不开"，连重传都救不回来。
                //   内容哈希相同 ⇒ 字节必然一致，所以补写是安全的。
                log.warn("[vault] 元数据命中但物理文件缺失，已按原内容补写：fileId={} path={} 当前存储根={}",
                        exist.getId(), exist.getStoragePath(), holder.describeRoot());
                writer.accept(exist.getStoragePath());
            }
            vaultMapper.update(null, Wrappers.<VaultFile>lambdaUpdate()
                    .eq(VaultFile::getId, exist.getId())
                    .setSql("ref_count = ref_count + 1")
                    .set(VaultFile::getUpdatedBy, UserContext.get()));
            exist.setRefCount((exist.getRefCount() == null ? 0 : exist.getRefCount()) + 1);
            return exist;
        }

        String rel = relativePath(tenantId, hash, fileName);
        writer.accept(rel);

        VaultFile e = new VaultFile();
        e.setTenantId(tenantId);
        e.setFileName(safeName(fileName));
        e.setFileExt(extOf(fileName));
        e.setFileSize(size);
        e.setMimeType(mimeType);
        // 不再硬编码 "LOCAL"：换存储实现时这一列会自动写对，
        // 历史行继续指向历史介质，两种介质可以共存（这正是这一列存在的意义）。
        e.setStorageType(storageRegistry.primary().type());
        e.setStorageBucket(null);
        e.setStoragePath(rel);
        e.setContentHash(hash);
        e.setRefCount(1);
        e.setIsCheckedIn(true);
        e.setSourceType(StringUtils.hasText(sourceType) ? sourceType.toUpperCase() : "UPLOAD");
        e.setDeletedAt(0L);
        e.setCreatedBy(UserContext.get());
        vaultMapper.insert(e);
        return e;
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    @Override
    public VaultFile require(Long fileId) {
        if (fileId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文件 id 不能为空");
        }
        VaultFile f = vaultMapper.selectById(fileId);
        if (f == null || !Objects.equals(f.getTenantId(), TenantContext.get())
                || !Objects.equals(f.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "文件不存在：" + fileId);
        }
        return f;
    }

    @Override
    public byte[] read(Long fileId) {
        VaultFile f = require(fileId);
        return storageRegistry.byType(f.getStorageType()).readAllBytes(f.getStoragePath());
    }

    @Override
    public InputStream openStream(Long fileId) {
        // 先过 require：租户隔离与软删校验都在这里，漏掉它"任意 id 都能下载"就是越权读取。
        // 流由调用方关闭；本方法自己不改动任何上下文，所以即使后续在别的线程里消费也没问题。
        VaultFile f = require(fileId);
        return storageRegistry.byType(f.getStorageType()).openStream(f.getStoragePath());
    }

    // ------------------------------------------------------------------
    // 引用计数
    // ------------------------------------------------------------------

    @Override
    public VaultFile findByHash(String contentHash) {
        if (!StringUtils.hasText(contentHash)) {
            return null;
        }
        return vaultMapper.selectOne(Wrappers.<VaultFile>lambdaQuery()
                .eq(VaultFile::getTenantId, TenantContext.get())
                .eq(VaultFile::getContentHash, contentHash)
                .eq(VaultFile::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void retain(Long fileId) {
        int n = vaultMapper.update(null, Wrappers.<VaultFile>lambdaUpdate()
                .eq(VaultFile::getId, fileId)
                .eq(VaultFile::getDeletedAt, 0L)
                .setSql("ref_count = ref_count + 1"));
        if (n == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND, "文件不存在：" + fileId);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void release(Long fileId) {
        // 用 GREATEST 挡住负数：引用计数变负意味着某处多减了一次，
        // 而负数的表现是"这个文件永远不会被回收"（也永远不会被正数命中），
        // 属于那种不报错但一直漏的问题。
        vaultMapper.update(null, Wrappers.<VaultFile>lambdaUpdate()
                .eq(VaultFile::getId, fileId)
                .eq(VaultFile::getDeletedAt, 0L)
                .setSql("ref_count = GREATEST(ref_count - 1, 0)"));
    }

    // ------------------------------------------------------------------

    @Override
    public String extOf(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            return null;
        }
        int i = fileName.lastIndexOf('.');
        if (i < 0 || i == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * 相对 key 的生成规则。
     *
     * <p>形如 {@code 1/90/3e/903e….xlsx}：租户 / 两级散列 / 哈希加原扩展名。
     * <b>这个格式不可随意更改</b>——库里已有历史文件的 storage_path 就是它，
     * 而 storage_path 是"文件在哪"的唯一线索，改格式等于让历史文件失联。
     */
    private String relativePath(long tenantId, String hash, String fileName) {
        // 两级散列：前 2 位 / 第 3-4 位。同一秒内上传大量文件时，散列分布比日期分布更均匀。
        String ext = extOf(fileName);
        String suffix = ext == null ? "" : "." + ext;
        return String.format("%d/%s/%s/%s%s",
                tenantId, hash.substring(0, 2), hash.substring(2, 4), hash, suffix);
    }

    private String sha256(byte[] content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(content));
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "计算文件摘要失败：" + e.getMessage());
        }
    }

    private void deleteQuietly(Path p) {
        if (p == null) {
            return;
        }
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // 临时文件清理失败不影响业务正确性：它在 .tmp 子目录下，
            // 不会被任何 key 命中，也不会被当成正式文件读出来。
        }
    }

    /** 去掉路径分隔符，防止上传文件名里带上目录导致落盘位置失控 */
    private String safeName(String fileName) {
        if (!StringUtils.hasText(fileName)) {
            return "unnamed";
        }
        String n = fileName.replace('\\', '/');
        int i = n.lastIndexOf('/');
        if (i >= 0) {
            n = n.substring(i + 1);
        }
        return n.length() > 255 ? n.substring(0, 255) : n;
    }
}
