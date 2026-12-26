package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Inspection result referenced from the PLM. Table {@code quality_inspection}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("quality_inspection")
public class QualityInspection extends BaseAuditEntity {

    /** Number of the inspection report, often from an external system */
    private String inspectionNo;

    /** INCOMING / PROCESS / FINAL / FIRST_ARTICLE */
    private String inspectionType;

    private Long partId;

    private Long partRevisionId;

    /** quality_issue.id */
    private Long issueId;

    private String batchNo;

    /** PASS / FAIL / CONCESSION */
    private String result;

    private BigDecimal inspectedQty;

    private BigDecimal defectQty;

    private LocalDate inspectedOn;

    private String externalUrl;

    private String remark;
}
