package com.aiplm.plm.core.dto;

/**
 * IBA 属性定义视图（配置界面用）。
 */
public record IbaDefVO(
        Long id,
        String ibaCode,
        String name,
        String dataType,
        String defaultValue,
        String constraintsJson,
        boolean searchable,
        boolean required,
        String description,
        int sortOrder,
        boolean enabled
) {
}
