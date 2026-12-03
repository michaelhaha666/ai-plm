package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 把 IBA 挂到软类型上。
 *
 * <p>{@code required / searchable / defaultValue} 为可空的<b>覆写</b>值：
 * 非空则覆盖 md_iba 上的同名定义（同一属性挂不同类型可有不同必填要求），
 * 为空则继承 md_iba 的定义。
 */
public record BindIbaCmd(
        @NotNull(message = "属性 id 不能为空")
        Long ibaId,

        Boolean required,

        Boolean searchable,

        String defaultValue,

        Integer sortOrder
) {
}
