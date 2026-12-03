package com.aiplm.plm.core.dto;

/**
 * 类型上的一个字段（= 一条 md_type_iba 与 md_iba 合并后的结果）。
 *
 * <p><b>这就是"表单自动出现字段"的数据源</b>：新建物料时前端拉这个列表渲染表单，
 * 不需要任何前端硬编码。挂钩关系、必填、默认值都在这里定死，前端只负责画。
 *
 * <p>覆写规则：md_type_iba 上的 required / searchable / defaultValue 若非空则<b>优先</b>，
 * 否则回落到 md_iba 的同名定义 —— 于是"材质"挂在机械件上必填、挂标准件上选填是可行的。
 */
public record TypeFieldVO(
        Long ibaId,
        String ibaCode,
        String name,
        /** STRING / INTEGER / DECIMAL / BOOLEAN / DATE / DATETIME / ENUM / URL / REFERENCE */
        String dataType,
        boolean required,
        boolean searchable,
        String defaultValue,
        /** {"min":..,"max":..,"regex":"..","enum":[..]}，前端据此做输入限制 */
        String constraintsJson,
        String description,
        int sortOrder
) {
}
