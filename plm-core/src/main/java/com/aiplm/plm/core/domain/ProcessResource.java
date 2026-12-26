package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;

/** Equipment, fixtures, tools and gauges. Table {@code process_resource}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_resource")
public class ProcessResource extends BaseAuditEntity {

    private String resourceCode;

    private String name;

    /** EQUIPMENT / FIXTURE / CUTTER / GAUGE / MOLD */
    private String resourceType;

    private String spec;

    private String workCenterCode;

    /** Pieces on hand */
    private Integer quantity;

    /** AVAILABLE / MAINTENANCE / DISABLED */
    private String stateCode;

    /** Gauges and equipment past this date are not available */
    private LocalDate calibrationDue;

    private String remark;
}
