package com.aiplm.plm.core.dto;

import java.math.BigDecimal;

/**
 * 工艺域写操作的入参集合（路线 / 工序 / 工步 / PBOM 行）。
 *
 * <p><b>为什么 {@code routeCode} 可以为空</b>：工艺路线编码走规则 9110 自动发号
 * （R + 年月 + 4 位流水），但客户历史数据里往往已有自己的路线编码 ——
 * 迁移时必须能指定。所以"空则发号、非空则用给定的"，而不是强制其一。
 */
public final class ProcessRouteCmd {

    private ProcessRouteCmd() {
    }

    /**
     * 建路线。
     *
     * @param partRevisionId 必填：挂大版本不挂物料
     * @param routeCode      空 = 按规则 9110 自动发号
     * @param routeType      MAIN / REWORK / PROTO / ALT，空 = MAIN
     * @param siteCode       空 = {@code *}（未分站点）
     */
    public record Create(
            Long partRevisionId,
            String routeCode,
            String routeName,
            String routeType,
            String siteCode,
            Long sourceEbomStructureId,
            String remark
    ) {
    }

    /** 改路线表头（只有「编制中」可改） */
    public record Update(
            String routeName,
            String remark
    ) {
    }

    /**
     * 新增/修改工序。
     *
     * @param setupTimeMin 准终时间 Te（分钟，一批一次）
     * @param runTimeMin   单件时间 Tp（分钟，一件一次）
     * @param batchSize    摊派批量 n；空 = 1（不摊派，最保守）
     */
    public record SaveOperation(
            String opNo,
            String opName,
            String opType,
            String workCenterCode,
            BigDecimal setupTimeMin,
            BigDecimal runTimeMin,
            Integer batchSize,
            Boolean isKeyOp,
            Boolean isInspectionOp,
            Long sourcePartId,
            Long outPartId,
            String remark
    ) {
    }

    /**
     * 新增/修改工步。
     *
     * @param paramJson 工艺参数键值对 JSON 串；新增参数不需要改表
     * @param toolCode  工装编码，只存引用不校验（工装库在 MES）
     */
    public record SaveStep(
            String stepNo,
            String stepText,
            String paramJson,
            String toolCode,
            String gaugeCode
    ) {
    }

    /**
     * 新增/修改 PBOM 行。{@code operationId} 必填 —— 行挂工序，不挂父件。
     *
     * @param quantity  净用量，损耗不折进来
     * @param scrapRate 损耗率 0~1，独立于数量
     */
    public record SaveLine(
            Long operationId,
            String lineNumber,
            Long childPartId,
            Long childRevisionId,
            BigDecimal quantity,
            String unit,
            BigDecimal scrapRate,
            String itemRole,
            String findNumber,
            String remark
    ) {
    }
}
