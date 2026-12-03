package com.aiplm.plm.core.dto;

/**
 * 一条导入校验错误。
 *
 * <p>错误报告包含：{@code rowNo + colKey + fieldName + ruleCode + message}。
 * 这五个里<b>缺任何一个都会让人多跑一轮</b>：
 * <ul>
 *   <li>只有 {@code message} 没有 {@code rowNo}/{@code colKey} → 300 行里找哪一行</li>
 *   <li>没有 {@code ruleCode} → 用户问"为什么这行不行"，客服答不出依据（规则在 docs/11）</li>
 *   <li>没有 {@code rawValue} → 用户看不出系统读到的到底是不是他填的（
 *       常见情况是单元格里有不可见字符或格式问题）</li>
 * </ul>
 * {@code severity} = ERROR 阻断提交 / WARN 可提交但提示。分开是因为有些问题
 * （如"单位为空，已按 PCS 处理"）不该拦人。
 */
public record ImportErrorVO(
        Integer rowNo,
        String colKey,
        String fieldName,
        String ruleCode,
        String message,
        String rawValue,
        String severity
) {
}
