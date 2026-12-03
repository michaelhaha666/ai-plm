package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 文档大版本（A / B …）。生命周期状态挂在大版本上。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_revision")
public class DocRevision extends BaseAuditEntity {

    private Long docId;

    private String revision;

    private String securityLevelCode;

    /** 出生时固化的生命周期模板 */
    private Long lifecycleTemplateId;

    private String stateCode;

    private Boolean latest;

    private LocalDateTime releasedAt;

    private Long releasedBy;

    private Long changeOrderId;

    private String description;
}
