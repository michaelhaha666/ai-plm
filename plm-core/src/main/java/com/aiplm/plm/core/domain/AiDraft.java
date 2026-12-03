package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseTimeEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * AI 起草-确认（L2）的草稿。对应 {@code ai_draft} 表（V1_16）。
 *
 * <p>无 {@code deleted_at}：草稿是一次作业的记录，走到终态即历史 —— 继承 {@link BaseTimeEntity}。
 * 确认前<b>业务表零变化</b>，草稿只活在这张表里（docs/21 §3.5、验收 3）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ai_draft")
public class AiDraft extends BaseTimeEntity {

    private String opCode;

    /** PENDING / CONFIRMED / REJECTED / STALE / FAILED / EXPIRED */
    private String status;

    private String targetType;

    private Long targetId;

    private String targetName;

    private String summary;

    private String payloadJson;

    private String finalPayloadJson;

    private Boolean modified;

    private String beforeJson;

    /** L3 执行后快照（V1_30）：撤销前重算现状与它比，执行后又被人改过就拒绝撤销 */
    private String afterJson;

    private String previewJson;

    private String reason;

    /** 确认后的执行回执（如导入任务号）。由 {@code DraftAction.apply} 返回，供确认者接着做下一步 */
    private String resultJson;

    /** L3 执行时是否被抽中人工复核（V1_30） */
    private Boolean sampled;

    /** PENDING / PASS / FAIL；非抽中的为 null */
    private String reviewState;

    private Long reviewedBy;

    private LocalDateTime reviewedAt;

    private Long undoneBy;

    private LocalDateTime undoneAt;

    private String undoReason;

    private Integer autonomyLevel;

    private String aiSessionId;

    private String modelRef;

    private String promptVersion;

    private Long confirmedBy;

    private LocalDateTime decidedAt;

    private LocalDateTime expiresAt;
}
