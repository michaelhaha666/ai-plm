package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 类型定义。对应 {@code md_type_definition} 表。
 *
 * <p>把"内置实体"和"客户自定义软类型"放在同一张表里用 {@code type_kind} 区分，
 * 而不是建两张表 —— 因为对上层（挂 IBA、绑策略、建物料）来说它们是同一种东西。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_type_definition")
public class MdTypeDefinition extends BaseAuditEntity {

    private String typeCode;

    private String name;

    /** OOTB=内置实体 / SOFT_TYPE=软类型 */
    private String typeKind;

    /** 父类型，软类型可多层继承 */
    private Long parentId;

    /** 所属 OOTB 根：PART / DOCUMENT / CHANGE 等 */
    private String rootTypeCode;

    /** 业务域：产品主数据 / 结构设计 / 电子设计… */
    private String domainCode;

    private String icon;

    private String description;

    private Integer sortOrder;

    private Boolean enabled;
}
