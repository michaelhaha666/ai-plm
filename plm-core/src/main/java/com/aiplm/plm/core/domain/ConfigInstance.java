package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;

/** Configured product with its BOM. Table {@code config_instance}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("config_instance")
public class ConfigInstance extends BaseAuditEntity {

    private Long configItemId;

    private String instanceNo;

    /** Order or customer the configuration is for */
    private String name;

    /** Chosen value of each variable */
    private String selectionJson;

    /** BOM the instance was made from */
    private Long structureId;

    /** Resulting BOM, frozen when the instance was made */
    private String treeJson;

    private Integer nodeCount;

    private LocalDate effectiveDate;

    private String serialNo;

    private String remark;
}
