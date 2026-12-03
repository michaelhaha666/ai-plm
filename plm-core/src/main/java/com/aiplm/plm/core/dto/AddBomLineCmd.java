package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 新增一行 BOM。
 *
 * <p>{@code lineNumber} 允许为空 —— 为空时由服务端按"父节点下最大行号 + 10"自动维护。
 * 前端拖拉排序时不会给行号，只有从 Excel 导入才带原始行号。
 *
 * <p>{@code afterLineId} 用来表达"插在这一行之后"：拖拉排序落到后端就是
 * "目标行的新位置"，而不是"整棵重排"。用行号间隔（10/20/30）实现，避免每次插入都重写全表行号。
 */
public record AddBomLineCmd(

        Long structureId,

        /** 为空 = 自动取父节点下最大行号 + 10 */
        @Size(max = 20)
        String lineNumber,

        @NotNull(message = "子件不能为空")
        Long childPartId,

        /** null = 非精确引用（跟随子件最新大版本）；非空 = 锁定到该大版本 */
        Long childRevisionId,

        @DecimalMin(value = "0", message = "用量不能为负")
        BigDecimal quantity,

        @Size(max = 30)
        String unit,

        @Size(max = 500)
        String findNumber,

        @Size(max = 30)
        String referenceDesignatorType,

        Boolean optional,

        Boolean phantom,

        /** 插到这一行之后；为空 = 追加到末尾 */
        Long afterLineId,

        @Size(max = 500)
        String remark
) {
}
