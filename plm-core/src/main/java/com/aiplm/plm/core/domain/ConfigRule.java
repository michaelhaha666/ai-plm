package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Condition on a BOM line, or constraint on a selection. Table {@code config_rule}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("config_rule")
public class ConfigRule extends BaseAuditEntity {

    private Long configItemId;

    /** LINE = when a BOM line is used, QUANTITY = how many, CONSTRAINT = what a selection has to satisfy */
    private String ruleType;

    /** LINE and QUANTITY: the line is found by parent, child and number, because a new BOM revision has new line ids */
    private Long parentPartId;

    private Long childPartId;

    private String lineNumber;

    /** e.g. VOLTAGE == "380" && POWER >= 5 */
    private String expression;

    /** Shown when a constraint is violated */
    private String message;

    private Integer sortOrder;
}
