package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 通用附件（可挂任意对象）。对应 {@code attachment} 表。
 *
 * <p>这张表在 {@code V1_0} 就建好了，但<b>一直到 E30 都没有实体、没有服务、没有接口</b> ——
 * 结果就是 PRD UC-CHG-01 AC-2「提交变更问题时带证据附件」在代码里
 * <b>没有任何一条路径</b>：证据只能写进 {@code description} 的文字里，
 * 而"现场照片 / 8D 报告 / 客诉单扫描件"进不了系统，改完三个月没人记得当时看到了什么。
 *
 * <p><b>为什么挂"任意对象"而不是给每个业务对象建一张附件表</b>：
 * 附件关心的东西在所有业务对象上都是一样的 —— 文件是谁、什么用途、第几个。
 * 给 issue / 变更单 / 物料各建一张表，代价是三套上传、三套权限、三套删除语义，
 * 而三套之间一定会有一套忘了判"删掉的附件该不该退文件引用计数"。
 *
 * <p><b>为什么继承 {@link BaseEntity} 而不是 {@code BaseAuditEntity}</b>：
 * {@code attachment} 只有 {@code created_by / created_at}，<b>没有 updated_by / updated_at</b>。
 * 若按习惯继承审计基类，MyBatis-Plus 会把 {@code updated_by} 拼进 UPDATE 的 SET，
 * 直接报 1054 Unknown column —— 而这类错误只在真正执行到那条 SQL 时才炸，
 * 加行/改行/软删三条路径里最容易被漏掉的是软删。所以这里<b>手动声明 createdBy</b>，
 * 不硬套基类。
 *
 * <p><b>{@code ownerType} 必须收敛在 {@code AttachmentService} 的白名单里</b>：
 * 这张表能挂任何东西，正因为如此，一旦有人随手传了个没定义过的 ownerType，
 * "这个附件归谁"就变成了查不出来的孤儿数据。白名单是唯一能保证
 * 每一行都有一条已知归属规则的办法。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("attachment")
public class Attachment extends BaseEntity {

    /** 归属对象类型：见 AttachmentService 的 OWNERS 白名单 */
    private String ownerType;

    /** 归属对象 id */
    private Long ownerId;

    /** 电子仓库文件 */
    private Long fileId;

    /** 主文件/附件/预览图/轻量化 —— 同一份文件对不同业务对象用途不同，所以记在这里 */
    private String purpose;

    private Integer sortOrder;

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
