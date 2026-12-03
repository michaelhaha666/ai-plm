package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 文件仓库（内容寻址 + 引用计数）。对应 {@code vault_file} 表。
 *
 * <p>★ <b>{@code contentHash} 是 SHA-256，同内容只存一份</b>：
 * {@code uk} 建立在 {@code content_hash} 上（{@code idx_vf_hash}），
 * 上传时先算哈希、命中就只 {@code refCount + 1}。
 * 一份 200MB 的图纸被 10 个文档版本引用，磁盘上只有一份。
 *
 * <p>{@code refCount} 归零才允许物理删 —— 这是<b>唯一</b>允许删文件的判据。
 * 不要提供"按文件名删"的入口：同名不同内容的文件是常态，
 * 而删掉一个还被引用的 blob 的症状是"某张图纸打不开"，且要很久以后才被发现。
 * {@code isCheckedIn} 与引用计数是两件事：前者是人的操作（编辑中不许别人改），
 * 后者是系统的账（还有没有人引用）。
 *
 * <p>{@code storagePath} 必须是<b>相对路径</b>。存绝对路径的后果是
 * 把存储迁到 NAS 后所有历史文件全部失联 —— 而这时数据库里没有任何线索能批量修复。
 * {@code storageType} + {@code storageBucket} 才是定位存储位置的地方。
 *
 * <p>{@code sourceType} 区分 UPLOAD / URL / CAD_SYNC：
 * 由 CAD 系统同步进来的文件（{@code CAD_SYNC}）在业务上不是"某个人上传的"，
 * 审计与责任归属不同，别把它当成上传处理。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("vault_file")
public class VaultFile extends BaseAuditEntity {

    /** 对应列 file_name（NOT NULL） */
    private String fileName;

    /** 对应列 file_ext */
    private String fileExt;

    /** 对应列 file_size（NOT NULL） */
    private Long fileSize;

    /** 对应列 mime_type */
    private String mimeType;

    /** LOCAL/NAS/S3/MinIO（NOT NULL） */
    private String storageType;

    /** 对应列 storage_bucket */
    private String storageBucket;

    /** 相对路径，禁止绝对路径（迁库会断）（NOT NULL） */
    private String storagePath;

    /** SHA-256，同文件只存一份（NOT NULL） */
    private String contentHash;

    /** 引用计数，归零才允许物理删（NOT NULL） */
    private Integer refCount;

    /** 对应列 is_checked_in（NOT NULL） */
    private Boolean isCheckedIn;

    /** UPLOAD/URL/CAD_SYNC（NOT NULL） */
    private String sourceType;

    /** 对应列 source_url */
    private String sourceUrl;
}
