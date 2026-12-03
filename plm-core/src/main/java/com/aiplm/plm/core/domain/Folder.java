package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 文档目录。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("folder")
public class Folder extends BaseAuditEntity {

    private Long ownerId;

    private String ownerType;

    private Long parentId;

    private String name;

    /** SYSTEM / USER */
    private String folderType;

    private String stageCode;

    private Integer sortOrder;
}
