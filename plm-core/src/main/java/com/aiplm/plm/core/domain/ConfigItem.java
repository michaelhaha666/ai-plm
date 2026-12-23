package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Configurable product. Table {@code config_item}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("config_item")
public class ConfigItem extends BaseAuditEntity {

    private String itemCode;

    private String name;

    /** Part whose BOM contains the lines of every variant */
    private Long rootPartId;

    /** View and effectivity defaults: {"view":"DESIGN"} */
    private String configSpec;

    private String description;
}
