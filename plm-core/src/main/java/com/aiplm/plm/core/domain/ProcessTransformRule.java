package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * EBOM → PBOM 转换规则。对应 {@code process_transform_rule} 表。
 *
 * <p><b>规则是数据，不是代码</b>（与 {@code sys_import_template.rules_json} 同一套做法）：
 * 七类动作的<b>判断条件</b>会变（哪类原材料损耗 3% 还是 5%、包材编码什么前缀），
 * 而<b>动作</b>是稳定的。条件抽成 {@code when_json} 后工艺主管改损耗率不用发版；
 * 动作抽成 {@code strategy} 后新增一种动作才需要写代码 —— 这正是两者的边界。
 *
 * <p><b>review 三档必须区分</b>：
 * <ul>
 *   <li>{@code AUTO} —— 直接进候选，可整体确认；</li>
 *   <li>{@code CONFIRM} —— <b>默认不落库</b>，必须逐条勾选。虚拟件消解属于这一档：
 *       漏一个，车间就少一件，而系统不会有任何报错；</li>
 *   <li>{@code MANUAL} —— 系统不产出候选，只出待办。工艺件新增、父子重构属于这一档：
 *       规则与 AI 都替不了，假装能自动才是真的危险。</li>
 * </ul>
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_transform_rule")
public class ProcessTransformRule extends BaseAuditEntity {

    private String ruleCode;

    private String name;

    private Integer seq;

    /** 策略实现码，注册表分派（绝不写 switch） */
    private String strategy;

    /** 命中条件 JSON */
    private String whenJson;

    /** 动作参数 JSON */
    private String thenJson;

    /** AUTO / CONFIRM / MANUAL */
    private String review;

    private Boolean enabled;

    private String remark;
}
