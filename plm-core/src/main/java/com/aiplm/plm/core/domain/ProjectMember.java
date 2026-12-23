package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Project team. Table {@code project_member}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("project_member")
public class ProjectMember extends BaseAuditEntity {

    private Long projectId;

    private Long userId;

    /** Free text, e.g. mechanical design */
    private String memberRole;
}
