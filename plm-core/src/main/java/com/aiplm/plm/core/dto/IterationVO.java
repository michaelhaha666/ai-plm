package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 一个小版本（迭代）+ 它自己的属性值。
 *
 * <p><b>属性挂在小版本上，不挂在主数据上</b> —— 这是"检出→改属性→检入产生 A.2，
 * 且 A.1 仍可查可对比"能成立的前提。若属性挂 part，改完就没法回答"A.1 当时的材质是什么"。
 */
public record IterationVO(
        Long id,
        int iteration,
        String displayVersion,
        boolean checkedOut,
        Long checkedOutBy,
        /** 检出人显示名，前端直接展示，不必再查一次用户 */
        String checkedOutByName,
        LocalDateTime checkedOutAt,
        String remark,
        LocalDateTime createdAt,
        /** 该小版本的属性值。历史上每个小版本各存一份，互不影响 */
        List<IbaValueVO> attributes
) {
}
