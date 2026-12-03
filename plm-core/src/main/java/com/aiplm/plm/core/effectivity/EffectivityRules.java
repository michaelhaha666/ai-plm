package com.aiplm.plm.core.effectivity;

import com.aiplm.plm.core.domain.Effectivity;
import com.aiplm.plm.core.dto.EffectivityQuery;

import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 生效性的匹配规则（四种粒度的判定与渲染）。
 *
 * <p>抽成独立类而不是塞进 Service 的原因：这套判定是<b>纯函数</b>，
 * 却是"要不要把这一行显示出来"的唯一依据 —— 判错的后果是备料漏件。
 * 独立出来才能被穷举测试（各种边界：无起点、无终点、序列号跨位数）。
 *
 * <p><b>三态判定</b>，不是布尔：{@link Match#YES} / {@link Match#NO} / {@link Match#UNKNOWN}。
 * 中间态是必须的 —— 用户只给了日期，某行的生效性是按批次算的，
 * 这时既不能说"生效"也不能说"失效"。用 boolean 只能二选一，
 * 而"信息不足时回 false"就等于悄悄隐藏了行（见 {@link EffectivityQuery} 的说明）。
 */
public final class EffectivityRules {

    /** 三态匹配结果 */
    public enum Match {
        /** 明确在生效区间内 */
        YES,
        /** 明确在生效区间外 */
        NO,
        /** 该维度没有查询条件，判定不了 */
        UNKNOWN;

        public boolean isNotExcluded() {
            // 只有 NO 才排除。UNKNOWN 一律保留 —— 见类注释
            return this != NO;
        }
    }

    /** 形如 ABC-100 / 2026Q1 / SN12 的"前缀 + 数字"，取出来做数值比较 */
    private static final Pattern PREFIX_NUM = Pattern.compile("^(.*?)(\\d+)\\s*$");

    private EffectivityRules() {
    }

    /**
     * 序号/批次码的比较。返回负数表示 {@code a} 早于 {@code b}。
     *
     * <p><b>为什么不能直接字符串比</b>：{@code "SN-100" < "SN-88"} 在字典序下为真，
     * 而工程上 88 号机比 100 号机早——判错会导致"从 100 号起换新件"这句话
     * 在 88~99 号机上被误判成已经换过。这是生效性最典型的一类错误。
     *
     * <p>规则：拆成（前缀, 数字）两段。前缀按字典序，数字按数值。
     * 拆不出数字的（如 {@code "LOT-A"} 与 {@code "LOT-B"}）退回字典序 ——
     * 那时字典序是对的。
     */
    public static int compareCode(String a, String b) {
        if (a == null && b == null) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }
        Matcher ma = PREFIX_NUM.matcher(a.trim());
        Matcher mb = PREFIX_NUM.matcher(b.trim());
        boolean na = ma.matches();
        boolean nb = mb.matches();
        if (!na || !nb) {
            return a.trim().compareToIgnoreCase(b.trim());
        }
        String pa = ma.group(1);
        String pb = mb.group(1);
        int pc = pa.compareToIgnoreCase(pb);
        if (pc != 0) {
            return pc;
        }
        // 比较数字时用 BigInteger 语义（去前导零后按长度再按字典序），
        // 避免 parseInt 在超长序号上溢出
        String da = stripLeadingZeros(ma.group(2));
        String db = stripLeadingZeros(mb.group(2));
        if (da.length() != db.length()) {
            return da.length() - db.length();
        }
        return da.compareTo(db);
    }

    private static String stripLeadingZeros(String s) {
        int i = 0;
        while (i < s.length() - 1 && s.charAt(i) == '0') {
            i++;
        }
        return s.substring(i);
    }

    /**
     * 判定一条生效性在当前查询上下文下是否"在区间内"。
     *
     * <p>每种粒度只看自己那一维：
     * <ul>
     *   <li>DATE：起点必填（DDL 的 CHECK 保证），终点可空 = 无限期</li>
     *   <li>SERIAL / LOT：只给起点的情况很常见（"从 SN-100 起都用新件"）</li>
     *   <li>UNIT：没有起止字段，只按配置项匹配</li>
     * </ul>
     */
    public static Match matches(Effectivity e, EffectivityQuery q) {
        if (e == null) {
            return Match.UNKNOWN;
        }
        if (q == null) {
            return Match.UNKNOWN;
        }
        String type = e.getEffectivityType() == null ? "" : e.getEffectivityType().toUpperCase();
        switch (type) {
            case "DATE" -> {
                if (q.asOf() == null) {
                    return Match.UNKNOWN;
                }
                if (e.getStartDate() != null && q.asOf().isBefore(e.getStartDate())) {
                    return Match.NO;
                }
                if (e.getEndDate() != null && q.asOf().isAfter(e.getEndDate())) {
                    return Match.NO;
                }
                return Match.YES;
            }
            case "SERIAL" -> {
                if (q.serial() == null || q.serial().isBlank()) {
                    return Match.UNKNOWN;
                }
                return inRange(q.serial(), e.getStartSerial(), e.getEndSerial());
            }
            case "LOT" -> {
                if (q.lot() == null || q.lot().isBlank()) {
                    return Match.UNKNOWN;
                }
                return inRange(q.lot(), e.getStartLot(), e.getEndLot());
            }
            case "UNIT" -> {
                // UNIT 型没有起止字段，只按"归属配置项"匹配。
                // 若生效性没绑配置项，则视为对全部配置生效（UNKNOWN → 保留）。
                if (q.configItemId() == null || e.getConfigurationItemId() == null) {
                    return Match.UNKNOWN;
                }
                return e.getConfigurationItemId().equals(q.configItemId()) ? Match.YES : Match.NO;
            }
            default -> {
                // 未知类型不要静默放行也不是静默拦截：UNKNOWN 会让调用方在界面上提示
                // "这条生效性类型无法识别"，比悄悄按"永远生效"处理要好
                return Match.UNKNOWN;
            }
        }
    }

    private static Match inRange(String value, String start, String end) {
        if (start != null && compareCode(value, start) < 0) {
            return Match.NO;
        }
        if (end != null && compareCode(value, end) > 0) {
            return Match.NO;
        }
        return Match.YES;
    }

    /**
     * 人话摘要。界面上的小图标与提示文案用它，避免每处客户端各拼一遍。
     *
     * <p>例：{@code 2026-06-01 起} / {@code 至 2026-12-31} / {@code SN-100 之后} /
     * {@code 批次 LOT-2026Q1 ~ LOT-2026Q4}
     */
    public static String label(Effectivity e, boolean exclusion) {
        if (e == null) {
            return "";
        }
        String type = e.getEffectivityType() == null ? "" : e.getEffectivityType().toUpperCase();
        String suffix = exclusion ? "（排除）" : "";
        String body;
        switch (type) {
            case "DATE" -> body = rangeText(fmt(e.getStartDate()), fmt(e.getEndDate()), "起", "至");
            case "SERIAL" -> body = rangeText(e.getStartSerial(), e.getEndSerial(), "之后", "至");
            case "LOT" -> body = rangeText(e.getStartLot(), e.getEndLot(), "之后", "至");
            case "UNIT" -> body = e.getConfigurationItemId() == null
                    ? "全部配置" : ("配置项 #" + e.getConfigurationItemId());
            default -> body = "生效性类型未知";
        }
        return body + suffix;
    }

    private static String rangeText(String start, String end, String startWord, String endWord) {
        if (start != null && end != null) {
            return start + " " + endWord + " " + end;
        }
        if (start != null) {
            return start + " " + startWord;
        }
        if (end != null) {
            return endWord + " " + end;
        }
        return "始终";
    }

    private static String fmt(LocalDateTime t) {
        return t == null ? null : t.toLocalDate().toString();
    }
}
