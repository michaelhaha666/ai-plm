package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * 计量单位。对应 {@code md_unit} 表。
 *
 * <p>注意它<b>不是</b>一张纯字典表：带了 {@code is_si / base_unit_code / factor / unit_shift}，
 * 表达的是量纲换算关系。现在的 P1 界面只用到 {@code unit_code + name} 做下拉，
 * 但换算语义必须从第一天就在库里 —— 等 BOM 用量汇总、采购单位与库存单位不一致时
 * 再回头加这几列，历史数据的 factor 就只能靠人工补，而人工补的数字没人敢信。
 *
 * <p>继承 {@link BaseEntity} 而不是 BaseAuditEntity：该表没有 created_by/created_at 列。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_unit")
public class MdUnit extends BaseEntity {

    private String unitCode;

    private String name;

    /** 量纲：COUNT / MASS / LENGTH / TIME… */
    private String quantityType;

    /** 是否为该量纲的 SI 基准单位 */
    private Boolean isSi;

    /** 同量纲基准单位编码；{@code base = value × factor + unit_shift} */
    private String baseUnitCode;

    private BigDecimal factor;

    private BigDecimal unitShift;

    private Integer sortOrder;
}
