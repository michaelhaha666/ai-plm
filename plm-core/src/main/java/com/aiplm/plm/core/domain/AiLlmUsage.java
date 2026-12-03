package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * 一次模型调用的用量与折算金额（{@code ai_llm_usage}，V1_31）—— 月度预算闸门的依据。
 *
 * <p>发起人记在 {@code created_by}（审计四列，V1_10 规则）。
 *
 * <p>★ 只记成功的调用：失败的调用厂商不计费，记进来会让"本月已花"虚高、提前把 AI 关掉。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ai_llm_usage")
public class AiLlmUsage extends BaseTimeEntity {

    private String pluginCode;

    /** 厂商返回的实际模型名（别名会被转到新模型，以这里为准） */
    private String model;

    private String dataLevel;

    private Integer promptTokens;

    private Integer completionTokens;

    /** 按插件单价折算；单价未配时为 null */
    private BigDecimal costCny;

    private Integer durationMs;
}
