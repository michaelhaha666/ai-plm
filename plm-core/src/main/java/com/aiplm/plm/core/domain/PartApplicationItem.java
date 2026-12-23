package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Requested part. Table {@code part_application_item}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_application_item")
public class PartApplicationItem extends BaseAuditEntity {

    /** part_application.id */
    private Long applicationId;

    private Integer lineNo;

    private String name;

    /** md_type_definition.id */
    private Long typeId;

    private Long classificationId;

    private String unit;

    private String sourceType;

    private String description;

    /** Attribute code to value, passed on when the part is created */
    private String attributesJson;

    /** Part created on approval */
    private Long partId;
}
