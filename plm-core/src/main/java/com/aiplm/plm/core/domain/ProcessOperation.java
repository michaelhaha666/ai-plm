package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * 工序。对应 {@code process_operation} 表。工艺路线的第二层（路线 → <b>工序</b> → 工步）。
 *
 * <p><b>工时为什只存两个数 + 一个批量</b>（口径 7，客户 2026-10-24 拍板）：
 * <pre>
 *   Te = setup_time_min   准终时间，一批一次
 *   Tp = run_time_min     单件时间，一件一次（Ts 布置工作地 / Tr 休息生理已含在 Tp 里）
 *   n  = batch_size       摊派批量
 *   Tc = Tp + Te / n      <b>不存列，读时算</b>
 * </pre>
 * 不存 Tc 的理由很具体：存了之后有人改了 n 却忘了改 Tc，
 * 于是"同一道工序，单件工时 11.5 分钟"和"批量 20"这两个事实在库里同时为真，
 * 而排产按哪个算都有一半是错的。算出来的值不会有第二份真相。
 *
 * <p><b>实际工时不在 PLM</b>：由 MES 报工统计，PLM 只做只读投影。
 * 混进来会让"定额"与"实做"两个口径在一个字段里打架。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_operation")
public class ProcessOperation extends BaseAuditEntity {

    private Long routeId;

    /** 10/20/30…，留间隔便于插站（插 15 不用重排后面所有工序） */
    private String opNo;

    private String opName;

    /** MACHINING / ASSEMBLY / INSPECT / OUTSOURCE / TRANSFER / STORE */
    private String opType;

    private String workCenterCode;

    /** 准终时间 Te（分钟，一批一次） */
    private BigDecimal setupTimeMin;

    /** 单件时间 Tp（分钟，一件一次） */
    private BigDecimal runTimeMin;

    /** 摊派批量 n；客户未给时默认 1（= 不摊派，最保守） */
    private Integer batchSize;

    private Boolean isKeyOp;

    private Boolean isInspectionOp;

    /** 投什么料 */
    private Long sourcePartId;

    /** 产出什么（工艺件/中间件在此产生） */
    private Long outPartId;

    private String remark;
}
