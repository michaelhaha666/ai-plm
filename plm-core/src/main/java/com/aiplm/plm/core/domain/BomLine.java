package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * BOM 行。对应 {@code bom_line} 表。
 *
 * <p><b>非精确引用</b>（{@code childRevisionId == null}）= 跟随子件最新大版本，
 * 用于设计阶段；<b>精确引用</b>（非空）= 锁定到某个大版本，用于已发布基线。
 * {@code resolvedRevisionId} 是解析缓存，避免每次展开都去算"最新"。
 *
 * <p>行号 {@code lineNumber} 用 10/20/30 留间隔，是为了插行时不必重排全表 ——
 * 这是 PLM 里少有的"看起来老土但省掉大量写放大"的做法。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("bom_line")
public class BomLine extends BaseAuditEntity {

    private Long structureId;

    /** BOM 行号 10/20/30…（同结构内唯一，uk_bom_line_no） */
    private String lineNumber;

    /** 子件主数据 */
    private Long childPartId;

    /** NULL = 非精确引用（跟随最新）；非空 = 锁定到该大版本 */
    private Long childRevisionId;

    /** 非精确引用的解析缓存 */
    private Long resolvedRevisionId;

    private java.math.BigDecimal quantity;

    private String unit;

    /** 位号/件号标注，电子件如 R1,R2,C5 */
    private String findNumber;

    /** 位号类型：单一/范围/列表 */
    private String referenceDesignatorType;

    /** 可选件：非必备装配件 */
    private Boolean optional;

    /** 虚拟件：不产生实物，展开时下钻 */
    private Boolean phantom;

    private Integer sortOrder;

    private String remark;

    /** 单位成本快照（仅冗余，权威在 ERP） */
    private java.math.BigDecimal unitCost;
}
