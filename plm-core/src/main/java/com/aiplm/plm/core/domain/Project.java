package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;

/** Project. Table {@code project}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("project")
public class Project extends BaseAuditEntity {

    private String projectNo;

    private String name;

    /** Dictionary PROJECT_CATEGORY */
    private String category;

    /** DRAFT / ACTIVE / ON_HOLD / CLOSED / CANCELLED */
    private String stateCode;

    private Long managerId;

    /** Top part the project develops */
    private Long rootPartId;

    private LocalDate planStart;

    private LocalDate planEnd;

    private LocalDate actualStart;

    private LocalDate actualEnd;

    private String description;
}
