package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.cluster.ClusterLockService;
import com.aiplm.plm.core.domain.DocTextIndex;
import com.aiplm.plm.core.dto.SecurityLevelVO;
import com.aiplm.plm.core.mapper.DocTextIndexMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-text search over documents: number, name, description, and the text inside the file.
 *
 * <p>A background job extracts the text of the current file of each document into {@code doc_text_index}.
 * It looks for documents whose current file is not the indexed one, so check-ins need no extra step and
 * a missed run is made up for by the next.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocSearchService {

    private static final String CAP = "DOC_FULLTEXT";
    private static final int BATCH = 50;
    /** The column holds 16 MB; UTF-8 needs up to 4 bytes per character. */
    private static final int MAX_CONTENT = 4_000_000;
    private static final int SNIPPET = 70;
    private static final int MAX_SNIPPETS = 3;

    private final NamedParameterJdbcTemplate jdbc;
    private final DocTextIndexMapper indexMapper;
    private final FileTextService fileText;
    private final ClusterLockService clusterLock;
    private final CapabilityService capabilities;
    private final DocSecurityService security;
    private final AclService aclService;

    /** @param snippets text around the hits; {@code matchedIn} says where: NUMBER, NAME, DESCRIPTION, CONTENT */
    public record Hit(Long id, String docNumber, String name, String category, String securityLevel, String revision,
                      String stateCode, LocalDateTime updatedAt, List<String> matchedIn, List<String> snippets) {
    }

    /** @param terms the words to highlight */
    public record SearchResult(int total, List<Hit> hits, List<String> terms) {
    }

    public record IndexStatus(int documents, int indexed, int noText, int unsupported, int failed, int pending) {
    }

    /**
     * Documents that contain all words of the query, each in any of the fields. Documents the user may
     * not read, by permission or by classification, are left out of the hits and of the count.
     */
    public SearchResult search(String query, String category, String state, boolean contentOnly, int current, int size) {
        capabilities.requireEffective(CAP);
        long user = UserContext.get();
        List<String> terms = StringUtils.hasText(query)
                ? Arrays.stream(query.trim().split("\\s+")).distinct().limit(8).toList() : List.of();
        if (terms.isEmpty() || query.trim().length() < 2) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "请输入至少 2 个字的关键词");
        }
        MapSqlParameterSource p = new MapSqlParameterSource("t", TenantContext.get());
        StringBuilder where = new StringBuilder(" WHERE d.tenant_id = :t AND d.deleted_at = 0");
        if (!PermBits.has(aclService.containerPermBits(user), PermBits.READ)) {
            List<Long> granted = aclService.grantedTargetIds(user, AclTargets.DOC, PermBits.READ);
            if (granted.isEmpty()) {
                return new SearchResult(0, List.of(), terms);
            }
            where.append(" AND d.id IN (:granted)");
            p.addValue("granted", granted);
        }
        SecurityLevelVO mine = security.myClearance();
        List<String> hidden = security.levels().stream()
                .filter(l -> l.needClearance() && l.rank() > mine.rank()).map(SecurityLevelVO::levelCode).toList();
        if (!hidden.isEmpty()) {
            where.append(" AND COALESCE(r.security_level_code, d.security_level_code, '') NOT IN (:hidden)");
            p.addValue("hidden", hidden);
        }
        if (StringUtils.hasText(category)) {
            where.append(" AND d.doc_category = :category");
            p.addValue("category", category);
        }
        if (StringUtils.hasText(state)) {
            where.append(" AND r.state_code = :state");
            p.addValue("state", state);
        }
        for (int i = 0; i < terms.size(); i++) {
            String term = terms.get(i);
            p.addValue("l" + i, "%" + escape(term) + "%");
            // The index knows pairs of characters only, so a single character has to be searched directly.
            String content = term.length() < 2 ? "x.content LIKE :l" + i : "MATCH(x.content) AGAINST(:m" + i + " IN BOOLEAN MODE)";
            p.addValue("m" + i, "\"" + term.replace("\"", " ") + "\"");
            where.append(" AND (").append(content);
            if (!contentOnly) {
                where.append(" OR d.doc_number LIKE :l").append(i).append(" OR d.name LIKE :l").append(i)
                        .append(" OR d.description LIKE :l").append(i);
            }
            where.append(")");
        }
        String from = " FROM doc d LEFT JOIN doc_revision r ON r.doc_id = d.id AND r.latest = 1 AND r.deleted_at = 0"
                + " LEFT JOIN doc_text_index x ON x.doc_id = d.id AND x.tenant_id = d.tenant_id";
        Integer total = jdbc.queryForObject("SELECT COUNT(*)" + from + where, p, Integer.class);
        if (total == null || total == 0) {
            return new SearchResult(0, List.of(), terms);
        }
        int limit = Math.min(Math.max(size, 1), 100);
        p.addValue("limit", limit).addValue("offset", (long) (Math.max(current, 1) - 1) * limit);
        List<Hit> hits = jdbc.query("SELECT d.id, d.doc_number, d.name, d.description, d.doc_category,"
                + " COALESCE(r.security_level_code, d.security_level_code) AS security_level_code, r.revision, r.state_code, d.updated_at, x.content" + from + where
                + " ORDER BY (d.doc_number LIKE :l0) DESC, (d.name LIKE :l0) DESC, d.updated_at DESC, d.id DESC"
                + " LIMIT :limit OFFSET :offset", p, (rs, n) -> {
            String content = rs.getString("content");
            List<String> in = new ArrayList<>();
            addIf(in, "NUMBER", rs.getString("doc_number"), terms);
            addIf(in, "NAME", rs.getString("name"), terms);
            addIf(in, "DESCRIPTION", rs.getString("description"), terms);
            addIf(in, "CONTENT", content, terms);
            return new Hit(rs.getLong("id"), rs.getString("doc_number"), rs.getString("name"), rs.getString("doc_category"),
                    rs.getString("security_level_code"), rs.getString("revision"), rs.getString("state_code"),
                    rs.getObject("updated_at", LocalDateTime.class), in, snippets(content, terms));
        });
        // A document without a stored level can still be classified by a policy, which only code can evaluate.
        return new SearchResult(total, hits.stream()
                .filter(h -> h.securityLevel() != null || security.get(h.id()).permitted()).toList(), terms);
    }

    public IndexStatus status() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.READ);
        MapSqlParameterSource p = new MapSqlParameterSource("t", TenantContext.get());
        Map<String, Integer> byState = new HashMap<>();
        jdbc.query("SELECT x.state, COUNT(*) FROM doc_text_index x JOIN doc d ON d.id = x.doc_id AND d.deleted_at = 0"
                + " WHERE x.tenant_id = :t GROUP BY x.state", p, rs -> {
            byState.put(rs.getString(1), rs.getInt(2));
        });
        Integer docs = jdbc.queryForObject("SELECT COUNT(*) FROM doc WHERE tenant_id = :t AND deleted_at = 0", p, Integer.class);
        Integer pending = jdbc.queryForObject("SELECT COUNT(*)" + PENDING + " AND d.tenant_id = :t", p, Integer.class);
        return new IndexStatus(docs == null ? 0 : docs, byState.getOrDefault("INDEXED", 0), byState.getOrDefault("NO_TEXT", 0),
                byState.getOrDefault("UNSUPPORTED", 0), byState.getOrDefault("FAILED", 0), pending == null ? 0 : pending);
    }

    /** Has everything read again, for example after files were restored from a backup. The job does the work. */
    public void rebuild() {
        capabilities.requireEffective(CAP);
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.MANAGE_PERM);
        indexMapper.delete(Wrappers.<DocTextIndex>lambdaQuery().eq(DocTextIndex::getTenantId, TenantContext.get()));
    }

    // ------------------------------------------------------------------ indexing

    /** Documents whose current file has not been indexed. */
    private static final String PENDING = " FROM doc d JOIN doc_revision r ON r.doc_id = d.id AND r.latest = 1 AND r.deleted_at = 0"
            + " JOIN doc_iteration i ON i.doc_revision_id = r.id AND i.latest = 1 AND i.deleted_at = 0"
            + " LEFT JOIN doc_text_index x ON x.doc_id = d.id AND x.tenant_id = d.tenant_id"
            + " WHERE d.deleted_at = 0 AND i.primary_file_id IS NOT NULL AND (x.id IS NULL OR x.file_id <> i.primary_file_id)";

    @Scheduled(initialDelayString = "${plm.job.doc-text.initial-delay-ms:60000}",
            fixedDelayString = "${plm.job.doc-text.interval-ms:60000}")
    public void indexPending() {
        if (!capabilities.isEffective(CAP)) {
            return;
        }
        clusterLock.runIfAcquired("job:doc-text", Duration.ofMinutes(20), "document text index", this::indexBatch);
    }

    private void indexBatch() {
        List<long[]> rows = jdbc.query("SELECT d.tenant_id, d.id, i.primary_file_id" + PENDING + " ORDER BY d.id DESC LIMIT " + BATCH,
                (rs, n) -> new long[]{rs.getLong(1), rs.getLong(2), rs.getLong(3)});
        for (long[] r : rows) {
            index(r[0], r[1], r[2]);
        }
        if (!rows.isEmpty()) {
            log.info("Document text index: {} documents read", rows.size());
        }
    }

    /** A file that cannot be read is recorded as such, so that it does not hold up the queue forever. */
    private void index(long tenant, long docId, long fileId) {
        DocTextIndex x = new DocTextIndex();
        x.setTenantId(tenant);
        x.setDocId(docId);
        x.setFileId(fileId);
        x.setIndexedAt(LocalDateTime.now());
        try {
            FileTextService.Extracted e = fileText.extractAll(fileId);
            String text = e.hasText() ? e.text().replace("\u0000", "") : null;
            if (text != null && text.length() > MAX_CONTENT) {
                text = text.substring(0, MAX_CONTENT);
            }
            x.setState(!e.supported() ? "UNSUPPORTED" : text != null ? "INDEXED" : e.note().contains("无法解析") ? "FAILED" : "NO_TEXT");
            x.setContent(text);
            x.setCharCount(text == null ? 0 : text.length());
            x.setNote(cut(e.note()));
        } catch (RuntimeException e) {
            log.warn("Document {}: text of file {} could not be read: {}", docId, fileId, e.toString());
            x.setState("FAILED");
            x.setCharCount(0);
            x.setNote(cut(e.getMessage()));
        }
        indexMapper.delete(Wrappers.<DocTextIndex>lambdaQuery().eq(DocTextIndex::getTenantId, tenant).eq(DocTextIndex::getDocId, docId));
        try {
            indexMapper.insert(x);
        } catch (DuplicateKeyException e) {
            log.debug("Document {} was indexed by another instance", docId);
        }
    }

    // ------------------------------------------------------------------ text helpers

    /** Pieces of the text around the first hits, with line breaks removed. */
    static List<String> snippets(String text, List<String> terms) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        int covered = -1;
        for (String term : terms) {
            String t = term.toLowerCase(Locale.ROOT);
            for (int i = lower.indexOf(t); i >= 0 && out.size() < MAX_SNIPPETS; i = lower.indexOf(t, i + t.length())) {
                if (i < covered) {
                    continue;
                }
                int from = Math.max(0, i - SNIPPET);
                int to = Math.min(text.length(), i + t.length() + SNIPPET);
                covered = to;
                out.add((from > 0 ? "…" : "") + text.substring(from, to).replaceAll("\\s+", " ").trim() + (to < text.length() ? "…" : ""));
                break;
            }
        }
        return out;
    }

    private static void addIf(List<String> in, String field, String value, List<String> terms) {
        if (value != null && terms.stream().anyMatch(t -> value.toLowerCase(Locale.ROOT).contains(t.toLowerCase(Locale.ROOT)))) {
            in.add(field);
        }
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String cut(String s) {
        return s == null || s.length() <= 500 ? s : s.substring(0, 500);
    }
}
