package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 新建 IBA 属性定义。
 *
 * <p>{@code searchable} 决定值是否落 {@code value_text} 投影。
 * 若客户之后想按某属性检索，必须先把这里改成 true 并重算已有值的投影
 * （投影不会自动补历史数据 —— 这一点在 docs 里写明了，不要以为改个开关就完事）。
 */
public record CreateIbaCmd(
        @NotNull(message = "属性编码不能为空")
        String ibaCode,

        @NotNull(message = "属性名称不能为空")
        String name,

        /** STRING / INTEGER / DECIMAL / BOOLEAN / DATE / DATETIME / ENUM / URL / REFERENCE */
        String dataType,

        String defaultValue,

        /** {"min":0,"max":100,"regex":"...","enum":["A","B"]} */
        String constraintsJson,

        Boolean searchable,

        Boolean required,

        String description,

        Integer sortOrder
) {
}
