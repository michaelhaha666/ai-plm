package com.aiplm.plm.core.dto;

import java.util.Map;

/**
 * 受控策略（密级/发放/打印/水印/下载 五类共用）。
 *
 * <p>★ 五类策略的形状一样：「在什么条件下（condition），做什么动作（action）」，
 * 所以共用一张表、一个 VO。加"下载管控"时 {@code policyType} 多一个取值，
 * {@code conditionJson}/{@code actionJson} 的语义由实现解释，<b>不改表结构、不改接口</b>。
 *
 * <p>{@code priority} 小者先；{@code stopOnHit} 命中后是否停止继续匹配。
 * 这两个一起决定"多条策略命中时听谁的" —— 不给的话，运维改了一条策略
 * 却看不到生效，因为被另一条更高优先级的盖住了。
 */
public record PolicyVO(
        Long id,
        String policyCode,
        String name,
        /** SECURITY / DISTRIBUTION / PRINT / WATERMARK / DOWNLOAD */
        String policyType,
        /** DOCUMENT / PART / BOM */
        String targetScope,
        String conditionJson,
        String actionJson,
        Integer priority,
        Boolean requireApproval,
        Boolean stopOnHit,
        Boolean enabled,
        String description
) {
}
