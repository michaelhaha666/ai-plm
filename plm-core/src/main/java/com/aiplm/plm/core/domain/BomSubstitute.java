package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * BOM 行级替代件（局部替代）。对应 {@code bom_substitute} 表。
 *
 * <p>三种替代的分工（这是客户实际会问"我该用哪个"的地方）：
 * <ul>
 *   <li><b>行级替代</b>（本表）—— 只在父件这一行的上下文内有效。
 *       同一个件在另一张 BOM 上可能不允许被替代。</li>
 *   <li><b>全局替代</b>（{@code part_alternate}）—— 挂在物料主数据上，不限 BOM。</li>
 *   <li><b>成组替代</b>（{@code bom_substitute_group}）—— 一组件整体换型
 *       （如电源模块换型要配套换 5 个件）。</li>
 * </ul>
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("bom_substitute")
public class BomSubstitute extends BaseAuditEntity {

    /** 挂载点：某一行 BOM */
    private Long bomLineId;

    /** 被替代方（= 该行的 child_part） */
    private Long sourcePartId;

    /** 替代件 */
    private Long substitutePartId;

    /** EQUIVALENT 完全等同 / PARTIAL 部分可替 / COMPLETE 完全替代 / SUBSTITUTE 备选 */
    private String substituteType;

    /** 1 个原件的替换用量（可为分数） */
    private java.math.BigDecimal quantity;

    private String unit;

    /** 多替代件时优先序，越小越先 */
    private Integer priority;

    private Boolean enabled;

    private String remark;
}
