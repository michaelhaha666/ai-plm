package com.aiplm.plm.core.dto;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * 用量汇总的一行（本月 / 按模型各一行）。
 *
 * <p>用可变 POJO 而不是 record：MyBatis 把结果集映射到 record 需要构造参数名对齐，
 * 列别名一改就静默变成 null —— 而这种 null 在页面上显示为 "0"，看不出是没数据还是没映射上。
 * 有 setter 的 POJO 至少会在"列名改了"时报错。
 */
@Getter
@Setter
public class LlmUsageSummary {

    private String pluginCode;
    private Long calls;
    /** 输入 + 输出 token 合计 */
    private Long promptTokens;
    private Long completionTokens;
    private BigDecimal costCny;

    public Long tokens() {
        return (promptTokens == null ? 0L : promptTokens) + (completionTokens == null ? 0L : completionTokens);
    }
}
