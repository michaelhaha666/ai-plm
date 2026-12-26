package com.aiplm.plm.core.util;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A small expression language for formulas and conditions that users enter, such as
 * {@code PI*(D/2)^2*L*RHO/1000000} or {@code VOLTAGE == "380" && in(COLOR, "RED", "BLUE")}.
 *
 * <p>It only computes: there is no access to objects, no assignment and no loop, so a stored
 * expression cannot do harm. Values are numbers, texts and booleans; an unset variable is null.
 *
 * <p>Operators by rising precedence: {@code ||  &&  == != < <= > >=  + -  * / %  unary - !  ^}.
 * Functions: {@code in min max round ceil floor sqrt abs if}. Constants: {@code PI true false}.
 */
public final class Expr {

    /** Problem in an expression or its values, with a message for the person who wrote it. */
    public static final class ExprException extends RuntimeException {
        ExprException(String message) {
            super(message);
        }
    }

    private interface Node {
        Object eval(Map<String, ?> vars);
    }

    private final String source;
    private final Set<String> variables = new LinkedHashSet<>();
    private final Node root;
    private int pos;

    private Expr(String source) {
        this.source = source;
        this.root = or();
        skip();
        if (pos < source.length()) {
            throw error("多余的内容");
        }
    }

    public static Expr parse(String source) {
        if (source == null || source.isBlank()) {
            throw new ExprException("表达式为空");
        }
        if (source.length() > 1000) {
            throw new ExprException("表达式超过 1000 字");
        }
        return new Expr(source);
    }

    /** Names of the variables used, in order of appearance. */
    public Set<String> variables() {
        return Set.copyOf(variables);
    }

    public Object eval(Map<String, ?> vars) {
        return root.eval(vars);
    }

    public double number(Map<String, ?> vars) {
        double d = num(eval(vars));
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw new ExprException("结果不是有效的数字（除以 0，或对负数开方）");
        }
        return d;
    }

    public boolean bool(Map<String, ?> vars) {
        return truth(eval(vars));
    }

    // ------------------------------------------------------------------ parser, one method per precedence

    private Node or() {
        Node left = and();
        while (take("||")) {
            Node a = left;
            Node b = and();
            left = v -> truth(a.eval(v)) || truth(b.eval(v));
        }
        return left;
    }

    private Node and() {
        Node left = comparison();
        while (take("&&")) {
            Node a = left;
            Node b = comparison();
            left = v -> truth(a.eval(v)) && truth(b.eval(v));
        }
        return left;
    }

    private Node comparison() {
        Node a = sum();
        // Longer operators first, otherwise "<=" would be read as "<"
        for (String op : List.of("==", "!=", "<=", ">=", "<", ">")) {
            if (take(op)) {
                Node b = sum();
                return switch (op) {
                    case "==" -> v -> same(a.eval(v), b.eval(v));
                    case "!=" -> v -> !same(a.eval(v), b.eval(v));
                    case "<=" -> v -> num(a.eval(v)) <= num(b.eval(v));
                    case ">=" -> v -> num(a.eval(v)) >= num(b.eval(v));
                    case "<" -> v -> num(a.eval(v)) < num(b.eval(v));
                    default -> v -> num(a.eval(v)) > num(b.eval(v));
                };
            }
        }
        return a;
    }

    private Node sum() {
        Node left = product();
        while (true) {
            Node a = left;
            if (take("+")) {
                Node b = product();
                left = v -> num(a.eval(v)) + num(b.eval(v));
            } else if (take("-")) {
                Node b = product();
                left = v -> num(a.eval(v)) - num(b.eval(v));
            } else {
                return left;
            }
        }
    }

    private Node product() {
        Node left = unary();
        while (true) {
            Node a = left;
            if (take("*")) {
                Node b = unary();
                left = v -> num(a.eval(v)) * num(b.eval(v));
            } else if (take("/")) {
                Node b = unary();
                left = v -> num(a.eval(v)) / num(b.eval(v));
            } else if (take("%")) {
                Node b = unary();
                left = v -> num(a.eval(v)) % num(b.eval(v));
            } else {
                return left;
            }
        }
    }

    private Node unary() {
        if (take("-")) {
            Node a = unary();
            return v -> -num(a.eval(v));
        }
        skip();
        if (peek() == '!' && !source.startsWith("!=", pos)) {
            pos++;
            Node a = unary();
            return v -> !truth(a.eval(v));
        }
        return power();
    }

    /** Right-associative and stronger than the minus sign before it: -2^2 is -4. */
    private Node power() {
        Node a = atom();
        if (take("^")) {
            Node b = unary();
            return v -> Math.pow(num(a.eval(v)), num(b.eval(v)));
        }
        return a;
    }

    private Node atom() {
        skip();
        char c = peek();
        if (take("(")) {
            Node a = or();
            expect(")");
            return a;
        }
        if (c == '"' || c == '\'') {
            int end = source.indexOf(c, pos + 1);
            if (end < 0) {
                throw error("引号没有成对");
            }
            String s = source.substring(pos + 1, end);
            pos = end + 1;
            return v -> s;
        }
        if (Character.isDigit(c) || c == '.') {
            int start = pos;
            while (Character.isDigit(peek()) || peek() == '.') {
                pos++;
            }
            String s = source.substring(start, pos);
            try {
                Double d = Double.valueOf(s);
                return v -> d;
            } catch (NumberFormatException e) {
                throw error("数字写法不对：" + s);
            }
        }
        if (Character.isLetter(c) || c == '_') {
            int start = pos;
            while (Character.isLetterOrDigit(peek()) || peek() == '_') {
                pos++;
            }
            String name = source.substring(start, pos);
            return take("(") ? function(name) : name(name);
        }
        throw error(c == 0 ? "表达式不完整" : "不认识的符号 " + c);
    }

    private Node name(String name) {
        switch (name) {
            case "PI":
                return v -> Math.PI;
            case "true":
                return v -> Boolean.TRUE;
            case "false":
                return v -> Boolean.FALSE;
            default:
                variables.add(name);
                return v -> {
                    if (!v.containsKey(name)) {
                        throw new ExprException("变量 " + name + " 不存在");
                    }
                    return v.get(name);
                };
        }
    }

    private Node function(String name) {
        List<Node> args = new ArrayList<>();
        if (!take(")")) {
            do {
                args.add(or());
            } while (take(","));
            expect(")");
        }
        int n = args.size();
        return switch (name) {
            case "in" -> {
                arity(name, n >= 2);
                yield v -> {
                    Object x = args.get(0).eval(v);
                    return args.stream().skip(1).anyMatch(a -> same(x, a.eval(v)));
                };
            }
            case "min" -> {
                arity(name, n >= 1);
                yield v -> args.stream().mapToDouble(a -> num(a.eval(v))).min().orElseThrow();
            }
            case "max" -> {
                arity(name, n >= 1);
                yield v -> args.stream().mapToDouble(a -> num(a.eval(v))).max().orElseThrow();
            }
            case "round" -> {
                arity(name, n == 1 || n == 2);
                yield v -> {
                    double f = Math.pow(10, n == 2 ? num(args.get(1).eval(v)) : 0);
                    return Math.round(num(args.get(0).eval(v)) * f) / f;
                };
            }
            case "ceil" -> {
                arity(name, n == 1);
                yield v -> Math.ceil(num(args.get(0).eval(v)));
            }
            case "floor" -> {
                arity(name, n == 1);
                yield v -> Math.floor(num(args.get(0).eval(v)));
            }
            case "sqrt" -> {
                arity(name, n == 1);
                yield v -> Math.sqrt(num(args.get(0).eval(v)));
            }
            case "abs" -> {
                arity(name, n == 1);
                yield v -> Math.abs(num(args.get(0).eval(v)));
            }
            case "if" -> {
                arity(name, n == 3);
                yield v -> args.get(truth(args.get(0).eval(v)) ? 1 : 2).eval(v);
            }
            default -> throw error("没有函数 " + name);
        };
    }

    private void arity(String name, boolean ok) {
        if (!ok) {
            throw error("函数 " + name + " 的参数个数不对");
        }
    }

    private void skip() {
        while (pos < source.length() && Character.isWhitespace(source.charAt(pos))) {
            pos++;
        }
    }

    private char peek() {
        return pos < source.length() ? source.charAt(pos) : 0;
    }

    private boolean take(String token) {
        skip();
        if (source.startsWith(token, pos)) {
            pos += token.length();
            return true;
        }
        return false;
    }

    private void expect(String token) {
        if (!take(token)) {
            throw error("缺少 " + token);
        }
    }

    private ExprException error(String message) {
        return new ExprException("第 " + (pos + 1) + " 个字符处：" + message);
    }

    // ------------------------------------------------------------------ values

    private static double num(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if (o instanceof String s) {
            try {
                return Double.parseDouble(s.trim());
            } catch (NumberFormatException e) {
                throw new ExprException("「" + s + "」不是数字");
            }
        }
        throw new ExprException(o == null ? "有变量还没有取值" : "这里需要数字，得到的是 " + o);
    }

    private static boolean truth(Object o) {
        if (o instanceof Boolean b) {
            return b;
        }
        if ("true".equals(o) || "false".equals(o)) {
            return "true".equals(o);
        }
        throw new ExprException(o == null ? "有变量还没有取值" : "这里需要条件（真或假），得到的是 " + o);
    }

    /** Values from a form arrive as text, so 380 equals "380", and true equals "true". */
    private static boolean same(Object a, Object b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a instanceof Number || b instanceof Number) {
            try {
                return Math.abs(num(a) - num(b)) < 1e-9;
            } catch (ExprException e) {
                return false;
            }
        }
        return a.toString().equals(b.toString());
    }
}
