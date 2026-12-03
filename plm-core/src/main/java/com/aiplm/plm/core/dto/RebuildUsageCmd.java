package com.aiplm.plm.core.dto;

/**
 * 重建物料使用统计。
 *
 * <p>★ <b>{@code generalPartMinModels} 是参数而不是常量</b>：
 * "被几个机型用到才算通用件"没有行业统一答案 ——
 * 有的客户说 3，有的说 5，还有的按"是否跨产品系列"算。
 * 写死成常量，客户改口径就要发版；而这是典型的"改数据是配置、改代码是发版"的分界。
 *
 * <p>缺省值来自能力开关 {@code MD_USAGE_STAT} 的 {@code config_json}，
 * 再兜底 3 —— 三层而不是两层，是因为"开关没配"与"客户没传"是两种缺失，
 * 都兜到同一个数上没问题，但只有一层兜底时无法表达"我们没有默认值"这件事。
 *
 * <p>{@code classificationId} 为空 = 全量重建；非空 = 只重建该分类（含子孙）下的物料。
 * 全量重建在 15 万物料量级上是分钟级操作，日常不该用，但必须留着（初次上线、口径变更后）。
 */
public record RebuildUsageCmd(
        /** 跨机型数达到多少算通用件；null = 取能力开关配置，再兜底 3 */
        Integer generalPartMinModels,
        /** null = 全量 */
        String classificationId,
        /** 只重建指定物料（变更影响分析后局部刷新用） */
        java.util.List<String> partIds
) {
}
