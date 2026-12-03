package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 物料使用统计。
 *
 * <p>★ <b>{@code stale} 必须由服务端算好再给，不能让前端自己比时间</b>：
 * "这份统计还算不算数"的判断涉及"统计之后 BOM 有没有再改过"，
 * 那是服务端的知识。交给前端只能用 refreshedAt 与"当前时间"比，
 * 于是刚重建完的统计在界面上显示"5 分钟前更新"（看起来像过期），
 * 而三个月没动过的统计因为没人改 BOM 反而毫无提示。
 *
 * <p>{@code generalReason} 是给"为什么它是/不是通用件"的人话解释。
 * 判定结论不给理由，用户只能去翻阈值配置 —— 而阈值本身也是可配的，
 * 所以理由里必须带上当时用的阈值。
 */
public record PartUsageStatVO(
        String partId,
        String partNumber,
        String partName,
        /** 被多少个产品型号使用 —— 通用件判定的依据 */
        Integer modelCount,
        /** 被引用的 BOM 行总数 */
        Integer usageCount,
        LocalDateTime lastUsedAt,
        Boolean generalPart,
        /** 判定时使用的阈值（跨机型数下限） */
        Integer generalThreshold,
        /** 人话：为什么是/不是通用件 */
        String generalReason,
        LocalDateTime refreshedAt,
        /** 统计之后 BOM 是否又变过；true 表示这份数已过期，应重算 */
        Boolean stale
) {
}
