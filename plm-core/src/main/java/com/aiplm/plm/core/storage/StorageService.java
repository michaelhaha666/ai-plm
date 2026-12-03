package com.aiplm.plm.core.storage;

import java.io.InputStream;
import java.nio.file.Path;

/**
 * 文件内容存储的抽象。
 *
 * <p><b>为什么需要这一层</b>：在此之前，{@code VaultFileServiceImpl} 直接对本地磁盘做
 * {@code Files.write / Files.readAllBytes}。这带来两个不可回避的限制：
 * <ol>
 *   <li><b>无法水平扩展</b>：文件落在进程所在机器的磁盘上，两个实例部署时
 *       A 传的文件 B 读不到。表现是"附件时有时无"，而 MySQL 元数据只有一份，
 *       所以从数据上看不出任何异常。</li>
 *   <li><b>大文件爆内存</b>：读取走 {@code byte[]}，一张 300MB 的装配体
 *       会在一次请求里占 300MB 堆，几个人同时上传就是 OOM。</li>
 * </ol>
 *
 * <p><b>边界在哪</b>：本接口只管"字节去哪里、怎么取回来"。
 * 元数据（{@code vault_file} 表）、去重（SHA-256）、引用计数都不在这一层 ——
 * 它们与具体存储介质无关，换存储时不该跟着改。
 *
 * <p><b>key 的形态</b>：一律是<b>相对路径</b>（如 {@code 1/90/3e/903e….xlsx}），
 * 由上层按"租户/两级散列/哈希"生成。存绝对路径的代价是把存储迁到 NAS 之后
 * 所有历史文件失联，而库里没有批量修复的线索。实现方负责把它解析成自己介质上的位置。
 */
public interface StorageService {

    /**
     * 存储类型标识，写入 {@code vault_file.storage_type}
     * （如 {@code LOCAL} / {@code S3} / {@code MINIO}）。
     *
     * <p>这一列已经存在，所以换存储实现时**不需要改表** —— 历史行继续指向历史介质，
     * 新行指向新介质，可以共存、可以按需搬迁。
     */
    String type();

    /**
     * 当前存储位置的**绝对**可读描述，用于启动日志与出错信息。
     *
     * <p>值得单独暴露：存储根默认是相对路径时，解析结果取决于进程工作目录，
     * "换个方式启动"就等于换了一个存储根。运维必须能一眼看到现在解析到哪。
     */
    String describeRoot();

    /**
     * 把源文件搬进存储（流式，不经内存）。
     *
     * <p><b>已存在则不覆盖</b>：key 由内容哈希生成 ⇒ 已存在意味着字节必然相同。
     * 覆盖反而危险 —— 可能打断正在读它的线程（Windows 上直接抛"文件被占用"）。
     *
     * @param key      相对路径
     * @param source   源文件；实现方应尽力用 move 而不是 copy（同介质时零拷贝）
     */
    void putFromFile(String key, Path source);

    /** 写入少量字节（转换产物、缩略图这类）。内容较大时请走 {@link #putFromFile} */
    void putBytes(String key, byte[] content);

    /**
     * 流式读。**调用方负责关闭**。
     */
    InputStream openStream(String key);

    /**
     * 整体读。
     *
     * <p>保留它的理由：水印、格式转换、Excel 导入这类处理<b>必须拿到完整内容</b>
     * （PDFBox 需要随机访问、POI 需要 seek）。这些路径用 byte[] 是合理的，
     * 不合理的是把下载/上传也照这样写。
     */
    byte[] readAllBytes(String key);

    boolean exists(String key);

    /** 字节数；不存在返回 -1（调用方据此区分"空文件"与"没有文件"） */
    long size(String key);

    /**
     * 分配一个与存储**同介质**的临时文件路径。
     *
     * <p>为什么必须由存储实现来分配、而不是随手用 {@code Files.createTempFile}：
     * 系统临时目录往往在另一个分区，跨分区 move 会退化成"复制 + 删除"，
     * 既不原子也可能失败在中途。上传是"先落临时文件、算完哈希再归位"，
     * 归位这一步必须是原子的。
     */
    Path allocateTemp();

    /** 物理删除。只应由"引用计数归零"的回收流程调用 */
    void delete(String key);
}
