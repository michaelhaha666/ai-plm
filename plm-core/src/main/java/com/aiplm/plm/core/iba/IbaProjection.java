package com.aiplm.plm.core.iba;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 把 IBA 原始值翻译成 {@code md_iba_value} 的三列投影，并做约束校验。
 *
 * <p>这个类是整个"可扩展属性"能力的核心：加一个属性不改表、不改代码，
 * 但值必须能<b>被检索</b>，否则属性就只是装饰。
 */
public final class IbaProjection {

    /**
     * 数值文本编码的偏移量 = 10^18。
     *
     * <p>对应 {@code md_iba_value.value_num DECIMAL(24,6)} 的整数位宽（24-6=18 位）。
     */
    private static final BigDecimal OFFSET = new BigDecimal("1000000000000000000");

    private static final int INT_DIGITS = 19;
    private static final int FRAC_DIGITS = 6;
    private static final int NUM_TEXT_WIDTH = INT_DIGITS + 1 + FRAC_DIGITS;

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private IbaProjection() {
    }

    /**
     * 投影结果。
     *
     * @param json 全量值（唯一真相）
     * @param text 文本投影；{@code null} 表示该属性不可检索、无需落投影
     * @param num  数值投影；非数值类型为 {@code null}
     */
    public record Projection(String json, String text, BigDecimal num) {
    }

    /**
     * 计算三列投影。
     *
     * @param dataType        md_iba.data_type
     * @param rawValue        客户端传入的原始值（null / 空串视为"未填"）
     * @param constraintsJson md_iba.constraints_json，可空
     * @param searchable      是否落文本投影
     * @param mapper          用于 JSON 序列化
     */
    public static Projection project(String dataType,
                                     Object rawValue,
                                     String constraintsJson,
                                     boolean searchable,
                                     ObjectMapper mapper) {
        if (rawValue == null || (rawValue instanceof String s && s.isBlank())) {
            return new Projection(null, null, null);
        }

        String type = dataType == null ? "STRING" : dataType.toUpperCase(Locale.ROOT);
        JsonNode constraints = parseConstraints(constraintsJson, mapper);

        JsonNode jsonNode;
        String text;
        BigDecimal num = null;

        switch (type) {
            case "INTEGER" -> {
                BigInteger bi = toBigInteger(rawValue);
                jsonNode = JsonNodeFactory.instance.numberNode(bi);
                BigDecimal dec = new BigDecimal(bi);
                checkRange(dec, constraints);
                num = dec;
                text = searchable ? encodeNumericText(dec) : null;
            }
            case "DECIMAL" -> {
                BigDecimal dec = toBigDecimal(rawValue);
                checkRange(dec, constraints);
                jsonNode = JsonNodeFactory.instance.numberNode(dec);
                num = dec;
                text = searchable ? encodeNumericText(dec) : null;
            }
            case "BOOLEAN" -> {
                boolean b = toBoolean(rawValue);
                jsonNode = JsonNodeFactory.instance.booleanNode(b);
                // 布尔也做文本投影，让"是否 xxx"能作为检索条件
                text = searchable ? (b ? "1" : "0") : null;
            }
            case "DATE" -> {
                LocalDate d = toDate(rawValue);
                jsonNode = JsonNodeFactory.instance.textNode(DATE_FMT.format(d));
                text = searchable ? DATE_FMT.format(d) : null;
            }
            case "DATETIME" -> {
                LocalDateTime dt = toDateTime(rawValue);
                jsonNode = JsonNodeFactory.instance.textNode(DATETIME_FMT.format(dt));
                text = searchable ? DATETIME_FMT.format(dt) : null;
            }
            case "ENUM" -> {
                String s = String.valueOf(rawValue).trim();
                checkEnum(s, constraints);
                jsonNode = JsonNodeFactory.instance.textNode(s);
                text = searchable ? s : null;
            }
            case "STRING", "URL", "REFERENCE" -> {
                String s = String.valueOf(rawValue).trim();
                checkRegex(s, constraints);
                jsonNode = JsonNodeFactory.instance.textNode(s);
                text = searchable ? s : null;
            }
            default -> throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "不支持的属性类型：" + dataType);
        }

        String json;
        try {
            json = mapper.writeValueAsString(jsonNode);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "属性值序列化失败：" + e.getMessage());
        }
        return new Projection(json, text, num);
    }

    /**
     * 数值 → 定宽可排序文本。
     *
     * <p><b>为什么需要它</b>：{@code value_text} 是字符串列，直接存 "9" 和 "10"，
     * 字符串排序会把 "10" 排在 "9" 前面 —— 于是"按重量 &gt; 5 检索"这类需求没法用索引。
     *
     * <p><b>做法</b>：把值加上偏移量 10^18 变成非负数，再定宽补零（整数位 19 位、小数位 6 位），
     * 于是<b>字典序 == 数值序</b>，包括负数（-1 编码后小于 0 编码后）。
     * 宽度 26，远小于 VARCHAR(500) 的容量。
     */
    public static String encodeNumericText(BigDecimal value) {
        BigDecimal scaled = value.setScale(FRAC_DIGITS, RoundingMode.HALF_UP);
        BigDecimal shifted = scaled.add(OFFSET);
        if (shifted.signum() < 0) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "数值超出可编码范围（|值| 需 < 10^18）：" + value.toPlainString());
        }
        BigDecimal[] qr = shifted.divideAndRemainder(BigDecimal.ONE);
        BigInteger intPart = qr[0].toBigInteger();
        BigInteger fracPart = qr[1].movePointRight(FRAC_DIGITS)
                .setScale(0, RoundingMode.HALF_UP).toBigInteger();

        String intStr = intPart.toString();
        if (intStr.length() > INT_DIGITS) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "数值超出可编码范围（|值| 需 < 10^18）：" + value.toPlainString());
        }
        StringBuilder sb = new StringBuilder(NUM_TEXT_WIDTH);
        sb.append("0".repeat(INT_DIGITS - intStr.length())).append(intStr);
        sb.append('.');
        String fracStr = fracPart.toString();
        sb.append("0".repeat(Math.max(0, FRAC_DIGITS - fracStr.length()))).append(fracStr);
        return sb.toString();
    }

    /** 数值查询条件的反向编码：范围查询的上下界也要编码成同样的定宽文本 */
    public static String encodeNumericTextForQuery(BigDecimal value) {
        return encodeNumericText(value);
    }

    /**
     * {@link #project} 的反向操作：把 {@code value_json} 解析回可再次投影的原值。
     *
     * <p>什么时候需要它：把某个属性的 {@code searchable} 从 0 改成 1 之后，
     * 库里已有的值的 {@code value_text} 是空的，必须**重算投影**才能被检索到。
     * 重算的输入只能来自 {@code value_json}（它是唯一真相），
     * 从 {@code value_text} 反推是错的 —— 那正是要被重写的列。
     *
     * <p>返回类型刻意是 {@code Object}：投影函数本身会按 {@code dataType} 再做一次
     * 转换（{@code toBigDecimal} / {@code toBoolean} / {@code String.valueOf}），
     * 所以这里给 Number / Boolean / String 都能被正确消费。
     */
    public static Object parseRaw(String json, ObjectMapper mapper) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = mapper.readTree(json);
            if (node == null || node.isNull()) {
                return null;
            }
            if (node.isNumber()) {
                // 走 decimalValue 而不是 doubleValue：金额/重量这类值用 double 会丢精度
                return node.decimalValue();
            }
            if (node.isBoolean()) {
                return node.booleanValue();
            }
            return node.asText();
        } catch (Exception e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "属性值 JSON 解析失败，无法重算投影：" + json);
        }
    }

    // ------------------------------------------------------------------
    // 类型转换与校验
    // ------------------------------------------------------------------

    private static BigInteger toBigInteger(Object raw) {
        if (raw instanceof Number n) {
            return new BigDecimal(n.toString()).toBigInteger();
        }
        try {
            return new BigDecimal(String.valueOf(raw).trim()).toBigIntegerExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "不是合法的整数：" + raw);
        }
    }

    private static BigDecimal toBigDecimal(Object raw) {
        try {
            return new BigDecimal(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "不是合法的数值：" + raw);
        }
    }

    private static boolean toBoolean(Object raw) {
        if (raw instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "true", "1", "y", "yes", "是" -> true;
            case "false", "0", "n", "no", "否" -> false;
            default -> throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "不是合法的布尔值：" + raw);
        };
    }

    private static LocalDate toDate(Object raw) {
        String s = String.valueOf(raw).trim();
        try {
            // 允许只给日期部分
            return s.length() > 10 ? LocalDateTime.parse(s.replace(' ', 'T')).toLocalDate()
                    : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "不是合法的日期（应 yyyy-MM-dd）：" + raw);
        }
    }

    private static LocalDateTime toDateTime(Object raw) {
        String s = String.valueOf(raw).trim();
        try {
            return s.contains("T") ? LocalDateTime.parse(s)
                    : LocalDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss]"));
        } catch (DateTimeParseException e) {
            try {
                return LocalDate.parse(s).atStartOfDay();
            } catch (DateTimeParseException e2) {
                throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                        "不是合法的日期时间（应 yyyy-MM-dd HH:mm:ss）：" + raw);
            }
        }
    }

    private static JsonNode parseConstraints(String json, ObjectMapper mapper) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            // 约束配置本身写坏了属于配置错误，直接抛出，不要静默跳过校验
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "属性约束配置不是合法 JSON：" + json);
        }
    }

    private static void checkRange(BigDecimal v, JsonNode c) {
        if (c == null) {
            return;
        }
        if (c.hasNonNull("min") && v.compareTo(new BigDecimal(c.get("min").asText())) < 0) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "小于允许的最小值 " + c.get("min").asText() + "：" + v.toPlainString());
        }
        if (c.hasNonNull("max") && v.compareTo(new BigDecimal(c.get("max").asText())) > 0) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                    "大于允许的最大值 " + c.get("max").asText() + "：" + v.toPlainString());
        }
    }

    private static void checkRegex(String v, JsonNode c) {
        if (c == null || !c.hasNonNull("regex")) {
            return;
        }
        String pattern = c.get("regex").asText();
        try {
            if (!Pattern.compile(pattern).matcher(v).matches()) {
                throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                        "值不符合格式要求：" + v + "（要求 " + pattern + "）");
            }
        } catch (PatternSyntaxException e) {
            throw BizException.of(ErrorCode.IBA_VALUE_INVALID, "属性约束里的正则写错了：" + pattern);
        }
    }

    private static void checkEnum(String v, JsonNode c) {
        if (c == null || !c.has("enum") || !c.get("enum").isArray()) {
            return;
        }
        for (JsonNode allowed : c.get("enum")) {
            if (allowed.asText().equals(v)) {
                return;
            }
        }
        throw BizException.of(ErrorCode.IBA_VALUE_INVALID,
                "值不在允许的枚举内：" + v + "，允许：" + c.get("enum"));
    }
}
