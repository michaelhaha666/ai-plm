package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/** Text of the current file of each document. Table {@code doc_text_index}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_text_index")
public class DocTextIndex extends BaseIdEntity {

    private Long docId;

    /** Primary file of the latest iteration when it was indexed */
    private Long fileId;

    /** INDEXED / NO_TEXT / UNSUPPORTED / FAILED */
    private String state;

    /** Extracted text */
    private String content;

    private Integer charCount;

    /** Why there is no text, or how much was read */
    private String note;

    private LocalDateTime indexedAt;
}
