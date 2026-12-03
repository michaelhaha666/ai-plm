package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * L1 建议留痕（{@code ai_suggestion}，V1_39）：AI 给的候选与人的选择。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ai_suggestion")
public class AiSuggestion extends BaseTimeEntity {

    private String opCode;

    private String targetType;

    private Long targetId;

    private String targetName;

    private String candidatesJson;

    /** PENDING / ADOPTED / DISMISSED */
    private String status;

    private Integer chosenIndex;

    /** 多选时选中的全部序号（JSON 数组） */
    private String chosenJson;

    private Long decidedBy;

    private LocalDateTime decidedAt;

    private String modelRef;

    private String promptVersion;

    private String aiSessionId;
}
