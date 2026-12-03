package com.aiplm.plm.core.dto;

import java.util.Map;

/**
 * 迁移阶段的状态与结果。
 *
 * <p>{@code jobNo} 非空表示这个阶段已经真的跑过一次 preview ——
 * 之后无论是复查错误清单还是正式提交，都凭它取回同一份结论，
 * 不会在"看错误"和"提交"之间出现两份不同的判断。
 */
public record MigrationStageVO(
        Long id,
        Integer seq,
        String stageCode,
        String tplCode,
        Long fileId,
        Map<String, String> colMapping,
        Boolean autoNumber,
        String jobNo,
        String state,
        Integer totalRows,
        Integer okRows,
        Integer errorRows,
        String message
) {
}
