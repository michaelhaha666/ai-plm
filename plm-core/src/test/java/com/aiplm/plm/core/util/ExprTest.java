package com.aiplm.plm.core.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExprTest {

    private static final Map<String, Object> VARS = Map.of("A", 3, "B", 4.5, "COLOR", "RED", "VOLT", "380");

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "1+2*3 | 7", "(1+2)*3 | 9", "10-4-3 | 3", "2^3 | 8", "7%4 | 3", "-A+5 | 2", "A*B | 13.5",
            "max(1, A, 2) | 3", "min(5, 2) | 2", "ceil(1.2) | 2", "floor(1.8) | 1", "sqrt(16) | 4", "abs(-3) | 3",
            "if(A > 2, 10, 20) | 10", "round(2.345, 2) | 2.35"})
    void numbers(String expression, double expected) {
        assertEquals(expected, Expr.parse(expression).number(VARS), 1e-9);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COLOR == \"RED\"", "VOLT == 380", "A <= 3", "A >= 3 && B < 5", "A > 5 || COLOR != \"BLUE\"",
            "in(COLOR, \"BLUE\", \"RED\")", "!(A > 3)", "true"})
    void conditionsThatHold(String expression) {
        assertTrue(Expr.parse(expression).bool(VARS));
    }

    @Test
    void conditionThatFails() {
        assertFalse(Expr.parse("in(COLOR, \"BLUE\") || A > 3").bool(VARS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1+", "(1", "1 2", "foo(1)", "A = 3", "\"open", "1 $ 2"})
    void syntaxErrors(String expression) {
        assertThrows(Expr.ExprException.class, () -> Expr.parse(expression));
    }

    @Test
    void impossibleValuesAreReported() {
        assertThrows(Expr.ExprException.class, () -> Expr.parse("1/0").number(VARS));
        assertThrows(Expr.ExprException.class, () -> Expr.parse("sqrt(-1)").number(VARS));
        assertThrows(Expr.ExprException.class, () -> Expr.parse("MISSING + 1").number(new HashMap<>()));
        assertThrows(Expr.ExprException.class, () -> Expr.parse("COLOR + 1").number(VARS));
    }

    @Test
    void variablesAreListedOnce() {
        assertEquals(List.of("A", "B"), Expr.parse("A + B * A * PI").variables().stream().sorted().toList());
    }
}
