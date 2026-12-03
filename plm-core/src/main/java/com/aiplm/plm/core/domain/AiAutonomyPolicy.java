package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * AI 自治级别（L0~L4）。对应 {@code ai_autonomy_policy} 表（V1_15）。
 *
 * <p>级别是<b>数据</b>，不是代码（docs/21 §3.6 规则 1）：升降级 = 改一行，不发版。
 * 三条硬规则（签字位 ≤ L2、不可撤销 ≤ L2、当前 ≤ 上限）同时由服务层校验与表上的
 * CHECK 约束兜底 —— 直接改库绕过服务也提不了权。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ai_autonomy_policy")
public class AiAutonomyPolicy extends BaseAuditEntity {

    private String opCode;

    private String name;

    /** PART / BOM / DOC / CHG / MD / SYS（与 AclTargets 同一套取值） */
    private String moduleCode;

    /** READ / WRITE */
    private String opKind;

    private Integer currentLevel;

    private Integer maxLevel;

    /** 签字位：发布 / ECO 批准 / 权限变更 / 对外下发 */
    private Boolean signoff;

    private Boolean undoable;

    private BigDecimal sampleRate;

    private String promoteRuleJson;

    private String demoteRuleJson;

    private String description;
}
