package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * ERP 回读的成本 / 库存<b>只读投影</b>（{@code part_erp_projection}，UC-INT-02 AC-1）。
 *
 * <p>只有回读任务写它，PLM 侧没有任何修改接口 —— 成本和库存的主人是 ERP。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_erp_projection")
public class PartErpProjection extends BaseTimeEntity {

    private Long partId;

    private String sysCode;

    private String sourceSystem;

    private String erpItemCode;

    private BigDecimal stdCost;

    private String currency;

    private BigDecimal stockQty;

    private String stockUnit;

    private LocalDateTime syncedAt;

    private String rawJson;
}
