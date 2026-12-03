package com.aiplm.plm.core.spi;

/**
 * 导入校验扩展点：在模板 {@code rules_json} 之外，允许客户挂自定义校验。
 *
 * <p><b>为什么模板规则之外还要留接口</b>：
 * {@code rules_json} 覆盖的是"字段级 + 跨字段"的通用规则（长度、正则、
 * 前缀映射、组合必填）。但客户总有数据库查得到的业务约束 ——
 * "这个料号必须在 ERP 里存在"、"这张图号不能被另一个项目占用"。
 * 这类规则<b>不是数据能表达的</b>（它要访问 PLM 之外的系统），所以必须给代码留口子。
 *
 * <p>区分标准很清楚：
 * <ul>
 *   <li>改规则不改代码 → {@code rules_json}（例如客户说"RAW- 改成必须大写"）</li>
 *   <li>规则要访问 PLM 之外 → 本接口（例如客户说"要跟 ERP 对账"）</li>
 * </ul>
 * 把第二条也硬塞进 JSON 会滋生出一种伪 DSL，最后既不好用也不好维护。
 *
 * <p>{@code severity} 允许返回 WARN：导入要能表达"这条看着不对，但允许提交"，
 * 否则现场一定会绕过校验，校验就白做了。
 */
public interface ImportValidatorSpi extends PlmSpi {

    /**
     * 校验一行（{@code fields} 是列字母 → 值）。
     *
     * @param tplCode 模板编码，同一个插件可服务多个模板
     * @param rowNo   行号（原样回传给用户，所以要用 Excel 里看到的行号）
     * @param fields  已按模板映射好的字段
     * @return 该行的校验结果；无问题时返回空列表
     */
    java.util.List<Finding> validate(String tplCode, int rowNo,
                                     java.util.Map<String, Object> fields);

    /** 一条校验发现 */
    record Finding(String ruleCode, String fieldName, String colKey,
                   String message, String rawValue, String severity) {

        public static Finding error(String ruleCode, String message) {
            return new Finding(ruleCode, null, null, message, null, "ERROR");
        }

        public static Finding warn(String ruleCode, String message) {
            return new Finding(ruleCode, null, null, message, null, "WARN");
        }
    }
}
