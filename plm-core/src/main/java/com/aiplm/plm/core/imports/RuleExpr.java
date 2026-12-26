package com.aiplm.plm.core.imports;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 导入校验的断言表达式求值器。
 *
 * <p><b>为什么需要一个小小的表达式求值器，而不是一堆 if</b>：
 * 校验规则存在 {@code sys_import_template.rules_json} 里（客户可改），
 * 形如 {@code "clsPrefix":"RAW-"} 触发、断言 {@code "partCategory==RAW_MATERIAL && unit==KG"}。
 * 如果断言由 Java 硬编码，那"改规则"就变成了"改代码"，整个
 * {@code rules_json} 机制就白设计了 —— 它存在的唯一理由就是客户能自己改。
 *
 * <p>支持的形式（就是种子模板里实际用到的那几种，**不做通用语言**）：
 * <pre>
 *   field == value          field != value
 *   field == null           field != null
 *   len == 8                len &lt;= 50              字段长度
 *   prefixIn:[K1,K2,K3]                            前缀枚举
 *   inSet:PART_CATEGORY                            字典包含判断
 *   unique:[childPartNumber,childRevision]         组合唯一
 *   equalsParentLevel+1                            层级连续
 *   a &amp;&amp; b &amp;&amp; c             not(a &amp;&amp; b) / !(a &amp;&amp; b)
 * </pre>
 *
 * <p><b>刻意不支持 {@code ||}</b>：一旦支持或，规则的"命中范围"就不再能用一句话说清，
 * 而导入校验的价值恰恰在于报错信息能一句话说清问题。需要或的时候，
 * 正确做法是拆成两条规则（各有独立 ruleCode），而不是写一条复合断言 ——
 * 拆开之后客户还能单独关掉其中一条。
 *
 * <p>★ <b>求值遇到"字段不存在"时一律返回 false</b>（即"没命中"），不抛异常：
 * 规则是为了给用户报错的，规则自己炸掉会让整批导入失败且没有报告 ——
 * 那比不校验还糟。
 */
public final class RuleExpr {

    private RuleExpr() {
    }

    /** 求值入口。{@code env} 里既放行字段值，也放派生量（{@code len} / {@code rowNo} 等） */
    public static boolean eval(String expr, Map<String, Object> env) {
        if (expr == null || expr.isBlank()) {
            return true;
        }
        List<String> terms = splitTopLevel(expr.trim(), "&&");
        for (String t : terms) {
            if (!evalTerm(t.trim(), env)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Evaluates one term without a top-level and/or: negation, set membership, length, ancestor
     * check or comparison.
     */
    private static boolean evalTerm(String term, Map<String, Object> env) {
        if (term.isEmpty()) {
            return true;
        }
        // not(...) / !(...)
        if (term.startsWith("not(") && term.endsWith(")")) {
            return !eval(term.substring(4, term.length() - 1), env);
        }
        if (term.startsWith("!(") && term.endsWith(")")) {
            return !eval(term.substring(2, term.length() - 1), env);
        }
        // 去掉一层包裹括号
        if (term.startsWith("(") && term.endsWith(")")) {
            return eval(term.substring(1, term.length() - 1), env);
        }
        if (term.startsWith("len")) {
            return evalLen(term, env);
        }
        if (term.startsWith("prefixIn:")) {
            String val = str(env.get("__self"));
            for (String p : bracketList(term.substring("prefixIn:".length()))) {
                if (val != null && val.startsWith(p)) {
                    return true;
                }
            }
            return false;
        }
        if (term.startsWith("inSet:")) {
            return evalInSet(term.substring("inSet:".length()), env);
        }
        if (term.startsWith("unique:")) {
            return evalUnique(term.substring("unique:".length()), env);
        }
        // 隔代判定（R-31）：任意**祖先**的种类命中即真 —— 不是只看直接父件。
        // docs/11 的原文是「向上回溯找父层」，只判直接父件会让
        // 「零件 → 组合 → 零件」漏网（那本质仍是零件下面挂零件）。
        if (term.startsWith("anyAncestorCategory:")) {
            return evalAnyAncestor(term.substring("anyAncestorCategory:".length()), env);
        }
        if (term.startsWith("equalsParentLevel")) {
            return evalEqualsParentLevel(term, env);
        }
        int eq = indexOfOperator(term);
        if (eq < 0) {
            return false;
        }
        String field = term.substring(0, eq).trim();
        boolean notEq = term.substring(eq).startsWith("!=");
        // == 与 != 都是两个字符，所以右值一律从 eq+2 开始
        String rhs = term.substring(eq + 2).trim();
        boolean result = compare(env.get(field), rhs, env);
        return notEq != result;
    }

    private static int indexOfOperator(String term) {
        int a = term.indexOf("==");
        int b = term.indexOf("!=");
        if (a < 0) {
            return b;
        }
        if (b < 0) {
            return a;
        }
        return Math.min(a, b);
    }

    /**
     * Compares a field with {@code null}, {@code root}, another field of the row, or a literal, in
     * that order.
     */
    private static boolean compare(Object lhs, String rhs, Map<String, Object> env) {
        if ("null".equals(rhs)) {
            return isEmpty(lhs);
        }
        if ("root".equals(rhs)) {
            // root 是模板里的特殊值：根件的父项编码/版本写 "root"
            return lhs != null && "root".equalsIgnoreCase(String.valueOf(lhs).trim());
        }
        // 右侧可能是另一个字段名（如 childPartNumber）或字面量。
        // 先看 env 里有没有同名键 —— 有就是字段比较，没有就当字面量。
        if (env.containsKey(rhs)) {
            String a = str(lhs);
            String b = str(env.get(rhs));
            return a != null && a.equals(b);
        }
        if (lhs == null) {
            return false;
        }
        // 数值优先：RAW- 这类编码如果写成数字会被误判为相等，所以先比字符串，
        // 只有两侧都像数字时才走数值比较。
        String a = String.valueOf(lhs).trim();
        String b = rhs;
        if (isNumeric(a) && isNumeric(b)) {
            return new BigDecimal(a).compareTo(new BigDecimal(b)) == 0;
        }
        return a.equalsIgnoreCase(b);
    }

    /** Evaluates {@code len <op> n} on the length of the current value. */
    private static boolean evalLen(String term, Map<String, Object> env) {
        Object v = env.get("len");
        int len = v == null ? 0 : Integer.parseInt(String.valueOf(v));
        String rest = term.substring(3).trim();
        if (rest.startsWith("<=")) {
            return len <= Integer.parseInt(rest.substring(2).trim());
        }
        if (rest.startsWith(">=")) {
            return len >= Integer.parseInt(rest.substring(2).trim());
        }
        if (rest.startsWith("==")) {
            return len == Integer.parseInt(rest.substring(2).trim());
        }
        if (rest.startsWith("<")) {
            return len < Integer.parseInt(rest.substring(1).trim());
        }
        if (rest.startsWith(">")) {
            return len > Integer.parseInt(rest.substring(1).trim());
        }
        return false;
    }

    /**
     * True if any ancestor category is in the given list; false when the caller supplied no ancestor
     * chain.
     */
    private static boolean evalAnyAncestor(String rhs, Map<String, Object> env) {
        Object ancestors = env.get("ancestorCategories");
        if (!(ancestors instanceof Collection<?> chain)) {
            // 调用方没给祖先链 = 判定不了，放过（与 inSet 同一条纪律）
            return false;
        }
        String raw = rhs.trim();
        Collection<String> wanted = raw.startsWith("[")
                ? bracketList(raw)
                : java.util.List.of(raw);
        for (Object o : chain) {
            String v = str(o);
            if (v == null) {
                continue;
            }
            for (String w : wanted) {
                if (v.equalsIgnoreCase(w.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 字典包含判断。{@code env} 里由调用方放好形如
     * {@code dict$PART_CATEGORY -> Set<String>} 的键。
     * 字典取值放在环境里而不是让求值器查库，是为了让求值器保持纯函数 ——
     * 纯函数才能被穷举测试，而规则引擎是最需要测试的一段。
     */
    private static boolean evalInSet(String dictName, Map<String, Object> env) {
        Object dict = env.get("dict$" + dictName.trim());
        if (!(dict instanceof Collection<?> c)) {
            // 字典没提供 = 判定不了。返回 true（放过）而不是 false（拦下）：
            // 因为"字典没加载"是我们自己的问题，不该让整批导入全红。
            // 真正要拦的"值不在字典里"是字典加载正常时的判断。
            return true;
        }
        String val = str(env.get("__self"));
        if (val == null) {
            return true;   // 空值由 required / NOT_BLANK 那类规则负责，它不归字典管
        }
        for (Object o : c) {
            if (val.equalsIgnoreCase(String.valueOf(o))) {
                return true;
            }
        }
        return false;
    }

    private static boolean evalUnique(String bracketList, Map<String, Object> env) {
        Object seen = env.get("uniqueKeys$" + bracketList.trim());
        // 判重是**有状态**的（要与之前所有行比较），所以由调用方在外层维护集合并把
        // 结果放进环境；这里只读结论。放进求值器会让它必须持有跨行状态，也就没法单测。
        return seen == null || !Boolean.TRUE.equals(seen);
    }

    private static boolean evalEqualsParentLevel(String term, Map<String, Object> env) {
        Object parent = env.get("parentLevel");
        Object self = env.get("levelNo");
        if (parent == null || self == null) {
            return true;   // 没层级信息就不判，交给 LEVEL_CONTINUOUS 那类专门规则
        }
        String rest = term.substring("equalsParentLevel".length()).trim();
        int delta = rest.startsWith("+") ? Integer.parseInt(rest.substring(1).trim()) : 1;
        try {
            return Integer.parseInt(String.valueOf(self).trim())
                    == Integer.parseInt(String.valueOf(parent).trim()) + delta;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------

    /** Splits by {@code sep}, ignoring separators inside brackets. */
    private static List<String> splitTopLevel(String s, String sep) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[') {
                depth++;
            } else if (c == ')' || c == ']') {
                depth--;
            } else if (depth == 0 && s.startsWith(sep, i)) {
                out.add(s.substring(start, i));
                start = i + sep.length();
                i += sep.length() - 1;
            }
        }
        out.add(s.substring(start));
        return out;
    }

    /** Parses {@code [A, B]} into its items. */
    static List<String> bracketList(String s) {
        List<String> out = new ArrayList<>();
        String t = s.trim();
        if (t.startsWith("[")) {
            t = t.substring(1);
        }
        if (t.endsWith("]")) {
            t = t.substring(0, t.length() - 1);
        }
        for (String p : t.split(",")) {
            String x = p.trim();
            if (!x.isEmpty()) {
                out.add(x);
            }
        }
        return out;
    }

    private static boolean isEmpty(Object v) {
        return v == null || String.valueOf(v).isBlank();
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isBlank()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isDigit(c) && c != '.' && c != '-' && c != '+') {
                return false;
            }
        }
        return true;
    }
}
