package com.aiplm.plm.web.security;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicDemoAccessTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "GET /api/part-applications", "GET /api/dup-rules/scan", "GET /api/configurator/items/1/check",
            "GET /api/configurator/instances/1/export", "GET /api/process/cards/templates",
            "GET /api/process/resources/formulas", "GET /api/doc-search/status", "GET /api/print-templates",
            "GET /api/change-notices/mine", "GET /api/notify-groups",
            "POST /api/part-applications", "POST /api/part-applications/1/submit", "POST /api/dup-rules/check",
            "POST /api/configurator/items", "POST /api/configurator/items/1/variables",
            "POST /api/configurator/items/1/rules", "POST /api/configurator/items/1/evaluate",
            "POST /api/configurator/items/1/instances", "POST /api/process/cards", "POST /api/process/resources",
            "POST /api/process/resources/of-operation/1", "POST /api/process/resources/formulas",
            "POST /api/process/resources/formulas/1/calculate", "POST /api/changes/1/notices"
    })
    void visitorsCanViewAndCreate(String request) {
        assertTrue(allows(request), request);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "POST /api/part-applications/1/approve", "POST /api/part-applications/1/reject",
            "POST /api/process/cards/1/approve", "POST /api/process/cards/1/reject",
            "POST /api/process/cards/1/issues", "POST /api/process/cards/1/obsolete",
            "POST /api/process/cards/templates", "PUT /api/process/cards/templates/1",
            "POST /api/dup-rules", "PUT /api/dup-rules/1", "POST /api/print-templates", "PUT /api/print-templates/1",
            "POST /api/doc-search/rebuild", "POST /api/change-notices/1/issue", "GET /api/notify-groups/admin",
            "DELETE /api/part-applications/1", "DELETE /api/configurator/items/1", "DELETE /api/process/resources/1",
            "DELETE /api/process/cards/1", "GET /api/admin/users", "POST /api/admin/users", "GET /api/ai/keys",
            "GET /api/configurator/../admin/users", "GET /api/configuratorx"
    })
    void everythingElseStaysClosed(String request) {
        assertFalse(allows(request), request);
    }

    private static boolean allows(String request) {
        String[] r = request.split(" ");
        return PublicDemoAccess.allows(r[0], r[1]);
    }
}
