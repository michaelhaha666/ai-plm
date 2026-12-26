package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Duplicate-check rule per class. Table {@code md_dup_rule}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_dup_rule")
public class MdDupRule extends BaseAuditEntity {

    private String name;

    /** Applies to this class and everything below; NULL = default rule */
    private Long classificationId;

    /** Fields that together identify a duplicate: NAME, TYPE, UNIT, CATEGORY, SOURCE, IBA:<code> */
    private String keyFields;

    /** WARN = tell the user, BLOCK = refuse to create the part */
    private String action;

    private Boolean enabled;

    private String remark;
}
