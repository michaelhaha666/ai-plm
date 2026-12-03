package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 电子签章记录（{@code doc_signature}，UC-DOC-07）。签的是"文件摘要 + 签署位 + 位置"，不落私钥。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_signature")
public class DocSignature extends BaseAuditEntity {

    private Long docRevisionId;

    private Long docIterationId;

    private Long fileId;

    /** 签署位，字典 SIGN_SLOT（DESIGN/CHECK/REVIEW/APPROVE/STANDARDIZE） */
    private String slotCode;

    private Long signerId;

    private String signerName;

    private String pluginCode;

    private String algoCode;

    private String certSerial;

    private String signatureValue;

    /** 被签文件 SHA-256 */
    private String contentDigest;

    private String positionJson;

    private LocalDateTime signedAt;

    private String timestampToken;

    /** UNVERIFIED / VALID / INVALID / REVOKED */
    private String verifyState;

    private LocalDateTime verifiedAt;
}
