package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Baselines a change refers to. Table {@code change_baseline_ref}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_baseline_ref")
public class ChangeBaselineRef extends BaseAuditEntity {

    /** change_item.id */
    private Long changeId;

    /** bom_baseline.id */
    private Long baselineId;

    /** BEFORE = configuration before the change, AFTER = result of the change, RELATED = other */
    private String refRole;

    private String remark;
}
