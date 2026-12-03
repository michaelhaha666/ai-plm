package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 编码规则。对应 {@code md_number_rule} 表。
 * 一条规则由若干有序的段组成（见 {@link MdNumberSegment}）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_number_rule")
public class MdNumberRule extends BaseAuditEntity {

    private String ruleCode;

    private String name;

    /** 适用的 OOTB 根类型（PART / DOCUMENT…）；空 = 通用 */
    private String applicableType;

    /**
     * 适用的分类（md_classification.id）；NULL = 不限分类。
     *
     * <p>★ 有这一列之后，选规则的顺序是「分类精确匹配 → 类型的默认规则」，
     *    而不是"一个类型只能有一条规则"。后者在实际客户那儿的结果永远是
     *    "为了给标准件单独一个号段，不得不把编码规则写成一个 IF 表达式"。
     */
    private Long applicableClassificationId;

    private Boolean enabled;
}
