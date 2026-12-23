package com.aiplm.plm.core.service;

import com.aiplm.plm.core.imports.RuleExpr;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextRulesTest {

    @Test
    void duplicateKeysIgnoreNotation() {
        assertEquals(DupRuleService.norm("45"), DupRuleService.norm(45.0));
        assertEquals(DupRuleService.norm("bolt M8 x 20"), DupRuleService.norm("BOLT M8X20"));
        assertEquals(DupRuleService.norm("ＡＢＣ"), DupRuleService.norm("abc"));
        assertNotEquals(DupRuleService.norm("M8"), DupRuleService.norm("M10"));
        assertNull(DupRuleService.norm(null));
    }

    @Test
    void snippetsShowTheSurroundingText() {
        String text = "x ".repeat(200) + "the\nTorque is 45" + " y".repeat(200);
        List<String> s = DocSearchService.snippets(text, List.of("torque"));
        assertEquals(1, s.size());
        assertTrue(s.get(0).contains("the Torque is 45"), s.get(0));
        assertTrue(s.get(0).startsWith("…") && s.get(0).endsWith("…"));
        assertTrue(DocSearchService.snippets(text, List.of("absent")).isEmpty());
        assertTrue(DocSearchService.snippets(null, List.of("a")).isEmpty());
    }

    @Test
    void importRules() {
        Map<String, Object> row = Map.of("code", "K1234567", "kind", "BUY");
        assertTrue(RuleExpr.eval("kind == BUY", row));
        assertTrue(RuleExpr.eval("kind != MAKE && code != null", row));
        assertFalse(RuleExpr.eval("kind == MAKE", row));
        assertTrue(RuleExpr.eval("", row));
    }
}
