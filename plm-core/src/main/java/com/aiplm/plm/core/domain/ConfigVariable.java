package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Variable of a configurable product. Table {@code config_variable}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("config_variable")
public class ConfigVariable extends BaseAuditEntity {

    /** config_item.id */
    private Long configItemId;

    /** Name used in conditions, e.g. VOLTAGE */
    private String varCode;

    private String name;

    /** ENUM / NUMBER / BOOL */
    private String valueType;

    /** ENUM: [{"value":"380","label":"380 V"}]; NUMBER: {"min":0,"max":10} */
    private String optionsJson;

    private String defaultValue;

    private Boolean required;

    private Integer sortOrder;
}
