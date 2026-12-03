package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 「减人」指标本底快照（{@code ai_metric_baseline}，V1_38）。只追加：本底改了就不可考。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ai_metric_baseline")
public class AiMetricBaseline extends BaseTimeEntity {

    private Integer windowDays;

    private LocalDateTime windowStart;

    private LocalDateTime windowEnd;

    private String metricsJson;

    /** 数据来源与用途（必填） */
    private String note;
}
