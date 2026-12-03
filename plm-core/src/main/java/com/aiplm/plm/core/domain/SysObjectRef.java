package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 通用跨域引用。对应 {@code sys_object_ref} 表。
 *
 * <p><b>为什么工艺不能给 bom_line 加一个 {@code process_ref} 列：</b>
 * 那样接第二个域（项目、质量、MES）又要加列，加第三次就该重构了。
 * 这里做成"引用位"：{@code (owner, domain_code, ref_type, ref_code)}，
 * 接新域 = 插一行 {@code sys_ref_domain}，不动表结构。
 *
 * <p>{@code refCode} 存<b>业务编码</b>而不是外部主键 —— 外部系统换库/重装时
 * 主键会变，业务编码是稳定的对齐键。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_object_ref")
public class SysObjectRef extends BaseAuditEntity {

    /** PART_REVISION / BOM_LINE / BOM_STRUCTURE / DOC_REVISION / CHANGE_ITEM */
    private String ownerType;

    private Long ownerId;

    private String domainCode;

    /** PROCESS_ROUTE / PROJECT_TASK / QUALITY_ORDER… */
    private String refType;

    /** 被引用对象的业务编码（跨系统稳定键） */
    private String refCode;

    private String refName;

    private String refRevision;

    private String refUrl;

    private String refPayload;

    /** MANUAL / SYNCED / STALE */
    private String syncState;

    private java.time.LocalDateTime syncedAt;

    private Boolean isPrimary;

    private Integer sortOrder;

    private String remark;
}
