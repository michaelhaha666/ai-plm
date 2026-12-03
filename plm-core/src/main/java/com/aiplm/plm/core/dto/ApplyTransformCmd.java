package com.aiplm.plm.core.dto;

import java.math.BigDecimal;

/**
 * 把确认过的候选落成 PBOM 行。
 *
 * <p><b>为什么要把整行数据回传，而不是只回传"候选编号"</b>：
 * 只回编号意味着服务端要<b>用当时的规则重新算一遍</b>。而规则是数据，
 * 从预览到确认之间工艺主管完全可能改了一条规则的损耗率 ——
 * 于是"你确认的 3%"和"实际写进去的 5%"不是同一个东西，且没人查得出来。
 * 回传整行 + 服务端重校验（子件已发布、路线可编辑）才是既能审计又不会错位的做法。
 */
public record ApplyTransformCmd(
        Long structureId,
        /**
         * 候选编号，仅用于回填"这一行来自哪条规则"，不参与计算。
         */
        java.util.List<Item> items
) {

    public record Item(
            Integer candidateNo,
            String ruleCode,
            String sourceLineNumber,
            Long operationId,
            Long childPartId,
            BigDecimal quantity,
            String unit,
            BigDecimal scrapRate,
            String itemRole,
            Boolean include
    ) {
    }
}
