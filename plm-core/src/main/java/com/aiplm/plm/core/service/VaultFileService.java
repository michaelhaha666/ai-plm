package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.VaultFile;

import java.io.InputStream;

/**
 * 文件仓库（内容寻址 + 引用计数）。
 *
 * <p>两条不可动摇的规则：
 * <ol>
 *   <li><b>同内容只存一份</b>（SHA-256）。一份 200MB 的图纸被 10 个版本引用，
 *       磁盘上只有一份；代价是写入前要算哈希（一次全量读，可接受）。</li>
 *   <li><b>引用计数归零才允许物理删</b>。这是唯一允许删文件的判据 ——
 *       绝不提供"按文件名删"的入口：同名不同内容是常态，
 *       而删掉一份仍被引用的 blob 的症状是"某张图纸过几天打不开"，极难回溯。</li>
 * </ol>
 *
 * <p>{@code storagePath} 一律相对路径。存绝对路径的后果是把存储迁到 NAS 之后
 * 所有历史文件失联，而库里没有批量修复的线索。
 */
public interface VaultFileService {

    /**
     * 入库（按内容去重），内容已在内存中。
     *
     * <p>适用于导入的 Excel、转换产物这类"本来就要整体处理"的内容。
     * <b>上传路径不要用它</b> —— 用户上传的可能是几百 MB 的装配体，
     * {@code MultipartFile.getBytes()} 会把它整个读进堆内存。
     * 上传走 {@link #storeStream}。
     */
    VaultFile store(String fileName, String mimeType, byte[] content, String sourceType);

    /**
     * 流式入库（按内容去重）。
     *
     * <p>实现要点：先落到与存储同介质的临时文件、<b>边写边算 SHA-256</b>，
     * 再用哈希去重；未命中才把临时文件 move 到最终位置。
     * 因此<b>堆内存占用与文件大小无关</b> —— 这是它可以承载大图纸的原因。
     *
     * @param declaredSize 声明的大小，仅用于日志与告警比对（真实大小以实际落盘为准）
     */
    VaultFile storeStream(String fileName, String mimeType, InputStream in,
                          long declaredSize, String sourceType);

    /** 按 id 取元数据；不存在抛 FILE 类错误 */
    VaultFile require(Long fileId);

    /**
     * 按 id 取内容（整体读）。
     *
     * <p>只用于水印、格式转换、Excel 解析这类<b>必须拿到完整内容</b>的处理
     * （PDFBox 需要随机访问、POI 需要 seek）。<b>下载接口不要用它</b>，
     * 走 {@link #openStream}，否则响应体大小等于文件大小、全在堆里。
     */
    byte[] read(Long fileId);

    /**
     * 按 id 取内容（流式）。<b>调用方负责关闭</b>。
     *
     * <p>同时做租户与软删校验 —— 否则"任意 fileId 都能下载"就成了越权读取。
     */
    InputStream openStream(Long fileId);

    /** 内容存在性检查（不读内容），用于"用哈希判重"的场景 */
    VaultFile findByHash(String contentHash);

    /** 引用 +1（被文档版本、BOM、转换产物引用时调用） */
    void retain(Long fileId);

    /** 引用 -1；归零时才算真正可回收（本方法不立即物理删，只把计数降到 0） */
    void release(Long fileId);

    /** 扩展名（小写、不含点）。用于转换路由 —— 不带点的形式在库里要统一 */
    String extOf(String fileName);
}
