package com.aiplm.plm.core.service;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.core.domain.ConfigRule;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConfiguratorRulesTest {

    private static BomTreeNodeVO node(long part, String line, int quantity, BomTreeNodeVO... children) {
        BomTreeNodeVO n = new BomTreeNodeVO();
        n.setPartId(part);
        n.setPartNumber("P" + part);
        n.setLineNumber(line);
        n.setUnit("PCS");
        n.setResolvedRevision("A");
        n.setQuantity(BigDecimal.valueOf(quantity));
        n.setChildren(new ArrayList<>(List.of(children)));
        return n;
    }

    private static ConfigRule rule(String type, long parent, long child, String line, String expression) {
        ConfigRule r = new ConfigRule();
        r.setRuleType(type);
        r.setParentPartId(parent);
        r.setChildPartId(child);
        r.setLineNumber(line);
        r.setExpression(expression);
        return r;
    }

    /** 1 has 2 (twice) and 3; 2 has 3 (three times). */
    private static BomTreeNodeVO tree() {
        return node(1, null, 1, node(2, "10", 2, node(3, "10", 3)), node(3, "20", 1));
    }

    @Test
    void quantitiesAreMultipliedAndAddedUp() {
        List<ConfiguratorService.Need> needs = ConfiguratorService.needs(tree());
        assertEquals(1, needs.size());
        assertEquals(0, new BigDecimal(7).compareTo(needs.get(0).quantity()));
    }

    /** The same part is used in two places; a rule concerns only its own line. */
    @Test
    void conditionRemovesOnlyItsLine() {
        BomTreeNodeVO root = tree();
        int[] removed = new int[1];
        ConfiguratorService.prune(root, List.of(rule("LINE", 1, 3, "20", "V == \"380\"")), Map.of("V", "220"), removed);
        assertEquals(1, removed[0]);
        assertEquals(0, new BigDecimal(6).compareTo(ConfiguratorService.needs(root).get(0).quantity()));
    }

    @Test
    void quantityFormula() {
        BomTreeNodeVO root = tree();
        ConfiguratorService.prune(root, List.of(rule("QUANTITY", 1, 3, "20", "ceil(L / 400)")), Map.of("L", 1000), new int[1]);
        assertEquals("3", root.getChildren().get(1).getQuantity().toPlainString());
        assertThrows(BizException.class, () -> ConfiguratorService.prune(tree(),
                List.of(rule("QUANTITY", 1, 3, "20", "L - 1000")), Map.of("L", 1000), new int[1]));
    }
}
