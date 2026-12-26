package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.service.ChangeImpactService.Analysis;
import com.aiplm.plm.core.service.ChangeImpactService.Row;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns an impact analysis into a graph: how a change travels from the changed parts through the
 * assemblies that use them, and to the documents that describe them. It shows exactly the objects of
 * the analysis and adds only the connections between them.
 */
@Service
@RequiredArgsConstructor
public class ImpactGraphService {

    private final ChangeImpactService impactService;
    private final NamedParameterJdbcTemplate jdbc;

    /** @param level column in the drawing: 0 for a changed part, 1 for what uses it, and so on; documents have -1 */
    public record Node(String id, String type, Long targetId, String code, String name, String revision, int level,
                       boolean seed, String group, String impactType, Boolean released, List<String> risks) {
    }

    /** @param direct false when parts in between are not in the analysis; {@code label} holds line number and quantity */
    public record Edge(String from, String to, String kind, boolean direct, String label) {
    }

    public record Graph(List<Node> nodes, List<Edge> edges) {
    }

    /** Part revision with its part, as needed to draw it. */
    private record Rev(long id, long partId, String code, String name, String revision, boolean released) {
    }

    public Graph graph(Long changeId, List<Long> seedPartIds) {
        Analysis a = impactService.analyze(changeId, seedPartIds);
        Map<Long, Row> partRows = new LinkedHashMap<>();
        Map<Long, Row> docRows = new LinkedHashMap<>();
        for (Row r : a.rows()) {
            ("DOC_REVISION".equals(r.targetType()) ? docRows : partRows).putIfAbsent(r.targetId(), r);
        }
        Map<Long, Rev> revs = revisions(partRows.keySet(), a.seedCodes());
        Set<Long> parts = new HashSet<>();
        revs.values().forEach(r -> parts.add(r.partId()));

        Map<Long, String> nodeOfPart = new LinkedHashMap<>();
        revs.values().forEach(r -> nodeOfPart.putIfAbsent(r.partId(), "P" + r.partId()));
        List<Edge> edges = new ArrayList<>();
        Set<String> connected = new HashSet<>();
        if (!parts.isEmpty()) {
            bomEdges(parts, revs.keySet(), edges, connected);
        }
        Set<Long> seeds = new HashSet<>();
        revs.values().stream().filter(r -> a.seedCodes().contains(r.code())).forEach(r -> seeds.add(r.partId()));
        addIndirect(parts, seeds, edges, connected);
        docEdges(docRows.keySet(), revs, edges);

        Map<String, Integer> level = levels(seeds, edges);
        List<Node> nodes = new ArrayList<>();
        Set<Long> drawn = new HashSet<>();
        for (Rev r : revs.values()) {
            if (!drawn.add(r.partId())) {
                continue;
            }
            Row row = partRows.get(r.id());
            String id = "P" + r.partId();
            nodes.add(new Node(id, "PART", r.partId(), r.code(), r.name(), r.revision(), level.getOrDefault(id, 0),
                    seeds.contains(r.partId()), row == null ? "SEED" : row.group(), row == null ? null : row.impactType(),
                    r.released(), row == null ? List.of() : row.risks().stream().map(ChangeImpactService.Risk::kind).toList()));
        }
        docRows.forEach((id, row) -> nodes.add(new Node("D" + id, "DOC", id, row.targetCode(), row.targetName(),
                row.targetRevision(), -1, false, row.group(), row.impactType(), row.released(),
                row.risks().stream().map(ChangeImpactService.Risk::kind).toList())));
        return new Graph(nodes, edges);
    }

    /** Revisions of the analysis, plus the current revision of each seed that is not a row itself. */
    private Map<Long, Rev> revisions(Set<Long> ids, List<String> seedCodes) {
        Map<Long, Rev> out = new LinkedHashMap<>();
        String select = """
                SELECT r.id, r.part_id, p.part_number, p.name, r.revision, r.state_code
                  FROM part_revision r JOIN part p ON p.id = r.part_id
                 WHERE r.tenant_id = :t AND r.deleted_at = 0 AND """;
        if (!ids.isEmpty()) {
            read(select + " r.id IN (:ids) ORDER BY r.id DESC", params().addValue("ids", ids), out);
        }
        if (!seedCodes.isEmpty()) {
            Set<Long> known = new HashSet<>();
            out.values().forEach(r -> known.add(r.partId()));
            Map<Long, Rev> seeds = new LinkedHashMap<>();
            read(select + " p.part_number IN (:codes) AND p.deleted_at = 0 AND r.latest = 1",
                    params().addValue("codes", seedCodes), seeds);
            seeds.values().stream().filter(r -> !known.contains(r.partId())).forEach(r -> out.put(r.id(), r));
        }
        return out;
    }

    private void read(String sql, MapSqlParameterSource p, Map<Long, Rev> out) {
        jdbc.query(sql, p, rs -> {
            out.put(rs.getLong(1), new Rev(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                    rs.getString(5), "RELEASED".equals(rs.getString(6))));
        });
    }

    /** BOM lines between the objects, read from the BOM of the revision that the analysis names. */
    private void bomEdges(Set<Long> parts, Set<Long> revisions, List<Edge> edges, Set<String> connected) {
        Map<String, List<String>> labels = new LinkedHashMap<>();
        jdbc.query("""
                SELECT DISTINCT l.child_part_id, r.part_id, l.line_number, l.quantity, l.unit
                  FROM bom_line l
                  JOIN bom_structure s ON s.id = l.structure_id AND s.deleted_at = 0
                  JOIN part_revision r ON r.id = s.parent_part_revision_id
                 WHERE l.tenant_id = :t AND l.deleted_at = 0
                   AND l.child_part_id IN (:parts) AND s.parent_part_revision_id IN (:revs)
                 ORDER BY l.line_number""", params().addValue("parts", parts).addValue("revs", revisions), rs -> {
            String key = rs.getLong(1) + ">" + rs.getLong(2);
            labels.computeIfAbsent(key, k -> new ArrayList<>()).add("行 " + rs.getString(3) + " × "
                    + rs.getBigDecimal(4).stripTrailingZeros().toPlainString()
                    + (rs.getString(5) == null ? "" : " " + rs.getString(5)));
        });
        labels.forEach((key, v) -> {
            String[] k = key.split(">");
            edges.add(new Edge("P" + k[0], "P" + k[1], "BOM", true, String.join("；", v.subList(0, Math.min(3, v.size())))));
            connected.add("P" + k[1]);
        });
    }

    /** Connects assemblies whose link runs through a part that the analysis does not list. */
    private void addIndirect(Set<Long> parts, Set<Long> seeds, List<Edge> edges, Set<String> connected) {
        List<Long> loose = parts.stream().filter(p -> !seeds.contains(p) && !connected.contains("P" + p)).toList();
        if (loose.isEmpty() || seeds.isEmpty()) {
            return;
        }
        jdbc.query("""
                SELECT descendant_part_id, ancestor_part_id, MIN(depth) FROM bom_closure
                 WHERE tenant_id = :t AND ancestor_part_id IN (:a) AND descendant_part_id IN (:d)
                 GROUP BY descendant_part_id, ancestor_part_id""",
                params().addValue("a", loose).addValue("d", seeds), rs -> {
                    edges.add(new Edge("P" + rs.getLong(1), "P" + rs.getLong(2), "BOM", false, "隔 " + rs.getInt(3) + " 层"));
                });
    }

    private void docEdges(Set<Long> docRevisions, Map<Long, Rev> revs, List<Edge> edges) {
        if (docRevisions.isEmpty() || revs.isEmpty()) {
            return;
        }
        jdbc.query("""
                SELECT DISTINCT dr.id, l.part_revision_id, l.link_type
                  FROM doc_part_link l JOIN doc_revision dr ON dr.doc_id = l.doc_id
                 WHERE l.tenant_id = :t AND l.deleted_at = 0 AND dr.id IN (:docs) AND l.part_revision_id IN (:revs)""",
                params().addValue("docs", docRevisions).addValue("revs", revs.keySet()), rs -> {
                    edges.add(new Edge("P" + revs.get(rs.getLong(2)).partId(), "D" + rs.getLong(1), "DOC", true,
                            "DESCRIBES".equals(rs.getString(3)) ? "描述" : "参考"));
                });
    }

    /** Longest distance from a seed, so that every arrow points in the same direction. */
    private static Map<String, Integer> levels(Set<Long> seeds, List<Edge> edges) {
        Map<String, Integer> level = new LinkedHashMap<>();
        seeds.forEach(s -> level.put("P" + s, 0));
        List<Edge> bom = edges.stream().filter(e -> "BOM".equals(e.kind())).toList();
        // Each round settles at least one level. The cap keeps damaged data with a cycle from looping.
        boolean changed = true;
        for (int round = 0; changed && round < 64; round++) {
            changed = false;
            for (Edge e : bom) {
                int next = level.getOrDefault(e.from(), 0) + 1;
                if (next < 64 && level.getOrDefault(e.to(), 0) < next) {
                    level.put(e.to(), next);
                    changed = true;
                }
            }
        }
        return level;
    }

    private static MapSqlParameterSource params() {
        return new MapSqlParameterSource("t", TenantContext.get());
    }
}
