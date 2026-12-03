package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotNull;

import java.util.Map;

/**
 * 保存属性值。用于 create 时带属性、以及检出后改属性。
 *
 * <p>{@code values} 的 key 是 {@code iba_code}，value 是原值（字符串/数字/布尔）。
 * 之所以用 Map 而不是每属性一个字段：属性是<b>数据</b>，不是接口契约 ——
 * 客户明天加一个属性，接口不应该跟着改。
 */
public record SaveAttributesCmd(
        @NotNull(message = "属性集合不能为空")
        Map<String, Object> values
) {
}
