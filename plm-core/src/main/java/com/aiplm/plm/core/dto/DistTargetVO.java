package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 一份受控副本。
 *
 * <p>{@code partNumber}/{@code docTitle} 这类冗余展示字段由服务端补全：
 * 副本台账是要打印出来签字的，"副本 3 号 → 文档 id=18234"这种形式没法签收。
 */
public record DistTargetVO(
        String id,
        String distributionId,
        String docRevisionId,
        /** 受控副本编号，回收追溯的钥匙 */
        String copyNo,
        String granteeType,
        String granteeId,
        /** USER/ROLE/ORG 时的展示名；EXTERNAL 时即外部单位/姓名 */
        String granteeName,
        String ackState,
        LocalDateTime ackAt,
        String ackBy,
        String ackSignatureId,
        LocalDateTime recallAt,
        String recallReason,
        // ---- 展示用冗余（join 而来，不落库）----
        String docNumber,
        String docTitle,
        String revisionLabel,
        LocalDateTime createdAt
) {
}
