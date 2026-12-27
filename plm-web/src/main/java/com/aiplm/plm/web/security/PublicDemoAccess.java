package com.aiplm.plm.web.security;

import java.util.List;
import java.util.regex.Pattern;

/** HTTP surface of the isolated public demo. In that deployment, all other paths are denied. */
public final class PublicDemoAccess {

    private static final Pattern PATH = Pattern.compile("(?:/[a-zA-Z0-9_.-]+)+");

    private static final List<String> READ_PREFIXES = List.of(
            "/api/parts", "/api/bom", "/api/process/routes", "/api/mbom/variants",
            "/api/docs", "/api/changes", "/api/change-logs", "/api/reports",
            "/api/classifications", "/api/alternates", "/api/md/dicts", "/api/md/types",
            "/api/md/lifecycles", "/api/md/std-operations", "/api/md/prod-sites",
            "/api/md/version-rules", "/api/md/number-rules", "/api/md/ibas", "/api/md/refs",
            "/api/usage-stats",
            "/api/part-applications", "/api/dup-rules", "/api/configurator",
            "/api/process/cards", "/api/process/resources", "/api/doc-search",
            "/api/print-templates", "/api/change-notices"
    );

    private static final Pattern ACTIONS = Pattern.compile(String.join("|",
            "/api/files/upload",
            "/api/parts(?:/[0-9]+/(?:checkout(?:/cancel)?|checkin|revisions|state))?",
            "/api/bom/structures(?:/[0-9]+/(?:lines|reorder|publish))?",
            "/api/process/routes(?:/[a-zA-Z0-9_-]+/(?:transition|operations(?:/from-std|/[0-9]+/steps)?|lines))?",
            "/api/docs(?:/folders|/[0-9]+/(?:checkout|checkin|undo-checkout|state|links|refs))?",
            "/api/changes/(?:issues|ecr|[0-9]+/(?:affected|transition|notices))",
            // Create and calculate only. Approvals, templates and duplicate rules, which would affect
            // every visitor, stay closed. The form of an application saves and submits in one go.
            "/api/part-applications(?:/[0-9]+/submit)?",
            "/api/dup-rules/check",
            "/api/configurator/items(?:/[0-9]+/(?:variables|rules|evaluate|instances))?",
            "/api/process/cards",
            "/api/process/resources(?:/of-operation/[0-9]+|/formulas(?:/[0-9]+/calculate)?)?"
    ));

    private static final Pattern UPDATES = Pattern.compile(String.join("|",
            "/api/parts/[0-9]+/(?:attributes|availability)",
            "/api/bom/lines/[0-9]+",
            "/api/process/routes/[a-zA-Z0-9_-]+(?:/(?:operations|steps|lines)/[0-9]+)?",
            "/api/docs/(?:folders/)?[0-9]+"
    ));

    private PublicDemoAccess() {
    }

    public static boolean allows(String method, String path) {
        if (!PATH.matcher(path).matches() || path.contains("..")) {
            return false;
        }
        return switch (method) {
            case "GET", "HEAD" -> path.equals("/api/auth/me") || path.equals("/api/meta/ping")
                    || path.equals("/api/meta/capabilities") || path.matches("/api/files/[0-9]+")
                    || path.equals("/api/ai/status") || path.equals("/api/notify-groups") || path.equals("/actuator/health")
                    || READ_PREFIXES.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/"));
            case "POST" -> path.equals("/api/auth/login") || ACTIONS.matcher(path).matches();
            case "PUT" -> UPDATES.matcher(path).matches();
            default -> false;
        };
    }
}
