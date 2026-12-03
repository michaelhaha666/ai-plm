package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 文档-物料关联。挂在**物料大版本**上（UC-DOC-01 AC-2：物料升版后绑定仍指向旧版，不自动跟随）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_part_link")
public class DocPartLink extends BaseAuditEntity {

    /** DESCRIBES = 描述（图纸描述该件）/ REFERENCE = 参考 */
    private String linkType;

    private Long partRevisionId;

    private Long docId;

    /** NULL = 跟随文档最新版本 */
    private Long docRevisionId;

    private Long resolvedRevisionId;

    private Boolean isPrimary;

    private String category;
}
