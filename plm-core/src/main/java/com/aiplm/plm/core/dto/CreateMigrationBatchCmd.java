package com.aiplm.plm.core.dto;

import java.util.List;
import java.util.Map;

/**
 * 建一个迁移批次的入参。
 *
 * <p><b>为什么阶段要显式带 seq 而不是靠数组顺序</b>：
 * 这份定义会<b>落库并可能被反复重跑</b>（改映射 → 重跑）。
 * 靠数组顺序意味着"顺序"只存在于当次请求的 JSON 里，
 * 下次重跑要重新传一整个数组，而且没法只补跑第 3 阶段。
 * 带上 seq 之后每个阶段有稳定身份，可以单独重试。
 *
 * @param autoNumber 该阶段空编码是否自动发号（来图制造场景），受能力门控
 * @param colMapping 列映射覆盖 {列字母: 字段名}；null / 空 = 用模板默认映射
 */
public record CreateMigrationBatchCmd(
        String name,
        String remark,
        boolean commitMode,
        List<StageDef> stages
) {

    public record StageDef(
            Integer seq,
            String stageCode,
            String tplCode,
            Long fileId,
            Map<String, String> colMapping,
            Boolean autoNumber
    ) {
    }
}
