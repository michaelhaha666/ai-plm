package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 生命周期模板。对应 {@code md_lifecycle_template} 表。
 *
 * <p>模板自身带大版本（{@code templateRev}）：管理员改配置即产生新版本，
 * 已经引用老模板的物料<b>不会被追溯改写</b>。这就是为什么
 * {@code part_revision.lifecycle_template_id} 是 NOT NULL 的 —— 版本必须"记得"
 * 自己出生时用的是哪一版规则。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_lifecycle_template")
public class MdLifecycleTemplate extends BaseAuditEntity {

    private String templateCode;

    private String name;

    /** 模板自身大版本 */
    private String templateRev;

    /** 新建对象时的初始状态 */
    private String initialStateCode;

    private String description;

    private Boolean isActive;
}
