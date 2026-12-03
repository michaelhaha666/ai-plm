package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 生效性。对应 {@code effectivity} 表。
 *
 * <p><b>单表 + 判别列，而不是 docdoku 的 JOINED 继承</b>：MySQL 没有表继承，
 * 照搬会变成"每次 BOM 展开都必做的多表 LEFT JOIN"，而展开是全系统最热的路径。
 * 四种粒度用 {@code effectivityType} 区分，约束靠 CHECK：
 * <pre>
 *   DATE   —— 某日期之后生产的机器用新件（最常见）
 *   SERIAL —— 从序列号 SN-100 之后用新件（单台追溯）
 *   LOT    —— 从批次号 LOT-2026Q1 之后用新件
 *   UNIT   —— 针对具体机号/配置（无需起止值）
 * </pre>
 *
 * <p>挂载关系在 {@link EffectivityRef}：同一条生效性可以同时挂到多个 BOM 行上。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("effectivity")
public class Effectivity extends BaseAuditEntity {

    private String effectivityCode;

    private String name;

    /** DATE / SERIAL / LOT / UNIT */
    private String effectivityType;

    /** 归属的配置项（产品/机型） */
    private Long configurationItemId;

    private java.time.LocalDateTime startDate;

    /** NULL = 无限期 */
    private java.time.LocalDateTime endDate;

    private String startSerial;

    private String endSerial;

    private String startLot;

    private String endLot;

    private String remark;
}
