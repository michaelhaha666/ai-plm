package com.aiplm.plm.core.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 工艺路线视图（含工序 / 工步 / PBOM 行的完整三层）。
 *
 * <p><b>{@code tcMin} 是算出来的，不是查出来的</b>：
 * {@code Tc = Tp + Te / n}。它出现在 VO 里、不出现在表里 ——
 * 这样"改了批量但单件工时没跟着变"这种脏数据在结构上就不可能存在。
 */
public record ProcessRouteVO(
        Long id,
        String routeCode,
        String routeName,
        String routeType,
        String siteCode,
        String stateCode,
        String versionLabel,
        Long partId,
        String partNumber,
        String partName,
        Long partRevisionId,
        String partRevision,
        Long sourceEbomStructureId,
        String contentHash,
        LocalDateTime publishedAt,
        String remark,
        int operationCount,
        /** 整条路线的单件累计工时（Σ Tc），排产直接用这个数 */
        BigDecimal totalTcMin,
        List<OperationVO> operations
) {

    public record OperationVO(
            Long id,
            String opNo,
            String opName,
            String opType,
            String workCenterCode,
            BigDecimal setupTimeMin,
            BigDecimal runTimeMin,
            Integer batchSize,
            /** Tc = Tp + Te / n，读时算 */
            BigDecimal tcMin,
            Boolean isKeyOp,
            Boolean isInspectionOp,
            Long sourcePartId,
            String sourcePartNumber,
            Long outPartId,
            String outPartNumber,
            String remark,
            List<StepVO> steps,
            List<LineVO> lines
    ) {
    }

    public record StepVO(
            Long id,
            String stepNo,
            String stepText,
            String paramJson,
            String toolCode,
            String gaugeCode
    ) {
    }

    public record LineVO(
            Long id,
            String lineNumber,
            Long childPartId,
            String childPartNumber,
            String childPartName,
            Long childRevisionId,
            String childRevision,
            BigDecimal quantity,
            String unit,
            BigDecimal scrapRate,
            String itemRole,
            String findNumber,
            String sourceLineNumber
    ) {
    }
}
