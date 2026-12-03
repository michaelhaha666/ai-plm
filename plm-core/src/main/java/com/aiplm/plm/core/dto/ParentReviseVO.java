package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 父件反查批量升版。
 *
 * <p><b>★★ 必须两阶段（先预览、人勾选、再执行）</b>：
 * 反查出来的父件是<b>机器算的连带影响</b>，不是人评估过的清单。
 * 一键全升的后果是一次小改动连带升掉半棵树，没人审得过来 ——
 * 而"清单上写着"在追责时等于"人确认过"。
 *
 * <p>★ 预览里带 {@code blockedReason}：已发布的父件、正被别人检出的父件
 * 升不了（或升了会覆盖别人的改动）。这些必须在<b>点执行之前</b>说清，
 * 而不是执行到一半抛异常。
 */
public record ParentReviseVO(
        String partId,
        String partNumber,
        String partName,
        /** 当前大版本 */
        String currentRevision,
        /** 反查到的父件 */
        List<Parent> parents,
        /** 反查是否被上限截断 */
        Boolean truncated,
        Integer maxDepth
) {

    public record Parent(
            String partId,
            String partNumber,
            String partName,
            Integer depth,
            String currentRevision,
            /** 升版后的版本标签（预览时由版本规则算出） */
            String nextRevision,
            String stateCode,
            /** 非空 = 这个父件现在不能升；原因写在这里，执行前就要看得见 */
            String blockedReason,
            /** 该父件的 BOM 是否会被带到新版本 */
            Boolean bomCarry
    ) {
    }

    /** 执行结果。★ 成功与跳过分开返回 —— 混在一起就分不清"升了"和"没升" */
    public record Result(
            String partId,
            Integer revisedCount,
            Integer skippedCount,
            List<String> revised,
            List<String> skipped,
            Integer bomCarried
    ) {
    }
}
