package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * BOM 结构头。
 *
 * <p>带上 {@code hasSnapshot} 是给前端做"打开方式"判断的：有快照就走快照读（一次查一行），
 * 没有就说明这棵 BOM 还没发布过，只能走编辑态展开（递归）。
 * 让前端自己猜"该不该递归"会导致已发布的树也被递归一遍 —— 正是验收第 5 条要避免的。
 */
public record BomStructureVO(
        Long id,
        Long parentPartRevisionId,
        String parentPartNumber,
        String parentPartName,
        /** 父件大版本号 A/B/C */
        String parentRevision,
        /** 视图：DESIGN / MANUFACTURE / PURCHASE / SERVICE … */
        String viewCode,
        String viewName,
        /** 草稿 INWORK / 已发布 RELEASED */
        String stateCode,
        String source,
        String sourceRef,
        Integer nodeCount,
        Integer maxDepth,
        LocalDateTime publishedAt,
        /** 是否已有预展开快照（决定读路径） */
        Boolean hasSnapshot,
        /**
         * 站点 / 工厂。{@code '*'} = 通用（未分站点）。
         *
         * <p>与 viewCode 一起构成本结构头的"变体身份"：
         * 同一个父件大版本可以同时存在「DESIGN/*」「MANUFACTURE/SH」「MANUFACTURE/NJ」三棵。
         */
        String siteCode,
        /** 产线。{@code '*'} = 该站点下全产线通用 */
        String lineCode
) {
}
