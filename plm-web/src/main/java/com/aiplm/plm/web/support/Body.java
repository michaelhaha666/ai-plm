package com.aiplm.plm.web.support;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Reads typed values from a request body. Ids arrive as strings because JavaScript cannot hold 64-bit
 * integers. A missing, null or blank value gives null; a malformed one is reported with its field name.
 */
public final class Body {

    private Body() {
    }

    public static String text(JsonNode b, String field) {
        JsonNode v = b == null ? null : b.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    public static Long id(JsonNode b, String field) {
        return parse(b, field, Long::valueOf, "不是合法的 id");
    }

    public static Integer integer(JsonNode b, String field) {
        return parse(b, field, Integer::valueOf, "应为整数");
    }

    public static BigDecimal decimal(JsonNode b, String field) {
        return parse(b, field, BigDecimal::new, "应为数字");
    }

    public static LocalDate date(JsonNode b, String field) {
        String s = text(b, field);
        try {
            return s == null || s.isBlank() ? null : LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, field + " 应为 yyyy-MM-dd");
        }
    }

    /** True or false, or {@code fallback} when the field is missing. */
    public static boolean bool(JsonNode b, String field, boolean fallback) {
        JsonNode v = b == null ? null : b.get(field);
        return v == null || v.isNull() ? fallback : v.asBoolean(fallback);
    }

    /** JSON text of a nested object or array, or null. */
    public static String json(JsonNode b, String field) {
        JsonNode v = b == null ? null : b.get(field);
        return v == null || v.isNull() ? null : v.toString();
    }

    public static List<Long> ids(JsonNode b, String field) {
        List<Long> out = new ArrayList<>();
        for (JsonNode n : list(b, field)) {
            try {
                out.add(Long.valueOf(n.asText().trim()));
            } catch (NumberFormatException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, field + " 里有不合法的 id");
            }
        }
        return out;
    }

    /** Elements of an array field; empty when the field is missing. */
    public static List<JsonNode> list(JsonNode b, String field) {
        List<JsonNode> out = new ArrayList<>();
        JsonNode v = b == null ? null : b.get(field);
        if (v != null && v.isArray()) {
            v.forEach(out::add);
        }
        return out;
    }

    private static <T> T parse(JsonNode b, String field, Function<String, T> parser, String error) {
        String s = text(b, field);
        try {
            return s == null || s.isBlank() ? null : parser.apply(s.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, field + " " + error);
        }
    }
}
