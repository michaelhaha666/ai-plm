package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Material quota formulas. Table {@code process_quota_formula}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_quota_formula")
public class ProcessQuotaFormula extends BaseAuditEntity {

    private String formulaCode;

    private String name;

    /** [{"code":"D","label":"直径","unit":"mm","default":50}] */
    private String paramsJson;

    /** Blank weight in kg */
    private String grossExpr;

    /** Finished weight in kg; optional, gives the utilisation */
    private String netExpr;

    private String remark;

    private Boolean enabled;
}
