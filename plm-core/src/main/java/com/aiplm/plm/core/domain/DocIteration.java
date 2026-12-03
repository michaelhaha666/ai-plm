package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 文档小版本（A.1 / A.2 …）。检出 = 降旧 + 建工作副本（与物料一致，见 PartServiceImpl#doCheckOut）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_iteration")
public class DocIteration extends BaseAuditEntity {

    private Long docRevisionId;

    private Integer iteration;

    private String displayVersion;

    private Boolean checkedOut;

    private Long checkedOutBy;

    private LocalDateTime checkedOutAt;

    private String checkedOutComment;

    private Boolean latest;

    /** 主文件 → vault_file。每个小版本恰好一份；换文件 = 新小版本 */
    private Long primaryFileId;

    private Long derivedFromIterationId;

    private String cadTool;

    private String cadNativeName;

    private String sheetSize;

    private Integer sheetCount;

    private String scale;

    private String author;

    private String material;

    private String weight;

    private Boolean isLightweightReady;

    private String remark;
}
