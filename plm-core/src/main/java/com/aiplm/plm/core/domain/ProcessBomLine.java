package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * PBOM 行。对应 {@code process_bom_line} 表。
 *
 * <p><b>★ 挂工序（{@code operation_id}）不挂父件</b>：
 * 同一个零件可以在总装站投一次、在测试站再投一次（备件/调试件），
 * 如果行挂在父件上，"投两次"这件事只能靠两条 quantity 相加表达，
 * 而下发给 MES 的时候没人知道该在哪一站领料。
 *
 * <p><b>★ 损耗率单独一列，不折进 quantity</b>：
 * 折进数量后，"2 个"里有多少是报废余量就永久丢了 ——
 * 采购按折后数量买、工艺按折前算，两边永远对不上账。
 * 这里 {@code quantity} 恒为净用量，{@code scrap_rate} 独立存放，
 * 需要毛用量时由读取方按 {@code quantity / (1 - scrap_rate)} 自己算。
 *
 * <p><b>追溯字段</b>（{@code sourceLineNumber} / {@code sourceStructureId}）：
 * 反向 diff 靠"行号 + 物料"双匹配，缺一个就会出现"改了行号 = 删一行 + 加一行"的假差异。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_bom_line")
public class ProcessBomLine extends BaseAuditEntity {

    private Long routeId;

    /** ★ 挂工序：同一零件可在多站各投一次 */
    private Long operationId;

    private String lineNumber;

    private Long childPartId;

    private Long childRevisionId;

    /** 净用量；损耗不折进来 */
    private BigDecimal quantity;

    private String unit;

    /** 损耗率 0~1，独立列 */
    private BigDecimal scrapRate;

    /** NORMAL / CONSUMABLE / TOOLING / PACK / PROCESS_PART / OUTSOURCE / SHORTAGE */
    private String itemRole;

    private String findNumber;

    /** 来源于 EBOM 的哪一行（反向 diff 的双匹配键之一） */
    private String sourceLineNumber;

    /** 来源于哪个 EBOM 结构（持续同步的锚点） */
    private Long sourceStructureId;

    private String remark;
}
