package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.MdClassification;
import com.aiplm.plm.core.domain.MdDupRule;
import com.aiplm.plm.core.mapper.MdClassificationMapper;
import com.aiplm.plm.core.mapper.MdDupRuleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Duplicate-check rules. A rule lists the fields that together identify a part; two parts whose values
 * agree in all of them are duplicates. The rule of the nearest class applies, otherwise the default one.
 *
 * <p>A part with an empty value in one of the fields is never reported: "unknown" equals nothing.
 */
@Service
@RequiredArgsConstructor
public class DupRuleService {

    public static final String WARN = "WARN";
    public static final String BLOCK = "BLOCK";

    private static final Set<String> FIELDS = Set.of("NAME", "TYPE", "CLASS", "UNIT", "SOURCE");
    private static final String IBA = "IBA:";
    private static final int MAX_GROUPS = 200;
    private static final int MAX_MATCHES = 20;

    private final MdDupRuleMapper mapper;
    private final MdClassificationMapper classMapper;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AclService aclService;
    private final AuditService auditService;

    public record RuleVO(Long id, String name, Long classificationId, String className, List<String> keyFields,
                         String action, boolean enabled, String remark) {
    }

    public record SaveCmd(String name, Long classificationId, List<String> keyFields, String action,
                          boolean enabled, String remark) {
    }

    /** The values of a part that is about to be created. */
    public record Candidate(String name, Long typeId, Long classificationId, String unit, String sourceType,
                            Map<String, ?> attributes) {
    }

    public record Match(Long id, String partNumber, String name, String typeName, String stateCode, int usedBy) {
    }

    /** @param action WARN or BLOCK; only meaningful when {@code matches} is not empty */
    public record Result(String ruleName, List<String> keyFields, String action, List<Match> matches) {
        static final Result NONE = new Result(null, List.of(), WARN, List.of());

        public boolean blocked() {
            return BLOCK.equals(action) && !matches.isEmpty();
        }
    }

    /** Existing parts that are duplicates of each other. {@code keepId} is only a suggestion. */
    public record Group(String ruleName, String key, Long keepId, String keepReason, List<Match> parts) {
    }

    public record ScanResult(int scanned, int groupCount, List<Group> groups) {
    }

    // ------------------------------------------------------------------ rules

    public List<RuleVO> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.READ);
        return rules(false).stream().map(this::toVO).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public RuleVO save(Long id, SaveCmd c) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.MANAGE_PERM);
        String name = c.name() == null ? "" : c.name().trim();
        if (name.isEmpty() || name.length() > 100) {
            throw bad("规则名称必填，最多 100 字");
        }
        List<String> keys = c.keyFields() == null ? List.of() : c.keyFields().stream().distinct().toList();
        if (keys.isEmpty()) {
            throw bad("至少选择一个查重字段");
        }
        for (String k : keys) {
            if (!FIELDS.contains(k) && !(k.startsWith(IBA) && ibaExists(k.substring(IBA.length())))) {
                throw bad("查重字段不存在：" + k);
            }
        }
        // Such a rule would call half of the library duplicates of each other.
        if (keys.stream().noneMatch(k -> k.equals("NAME") || k.startsWith(IBA))) {
            throw bad("查重字段里至少要有「名称」或一个属性，只按类型 / 分类 / 单位 / 来源会把大量不同的物料判成重复");
        }
        if (!WARN.equals(c.action()) && !BLOCK.equals(c.action())) {
            throw bad("处理方式只能是 提醒 / 拦截");
        }
        if (c.classificationId() != null && classMapper.selectById(c.classificationId()) == null) {
            throw bad("分类不存在：" + c.classificationId());
        }
        MdDupRule existing = id == null ? null : require(id);
        for (MdDupRule r : rules(false)) {
            if (Objects.equals(r.getId(), id)) {
                continue;
            }
            if (r.getName().equals(name)) {
                throw BizException.of(ErrorCode.CONFLICT, "已有同名规则：" + name);
            }
            if (Objects.equals(r.getClassificationId(), c.classificationId())) {
                throw BizException.of(ErrorCode.CONFLICT, (c.classificationId() == null ? "默认范围" : "这个分类")
                        + "已有规则「" + r.getName() + "」，请直接修改它");
            }
        }
        MdDupRule r = existing == null ? new MdDupRule() : existing;
        r.setName(name);
        r.setClassificationId(c.classificationId());
        r.setKeyFields(write(keys));
        r.setAction(c.action());
        r.setEnabled(c.enabled());
        r.setRemark(c.remark());
        r.setUpdatedBy(UserContext.get());
        try (var scope = auditService.scope()) {
            if (existing == null) {
                r.setTenantId(TenantContext.get());
                r.setDeletedAt(0L);
                r.setCreatedBy(UserContext.get());
                mapper.insert(r);
            } else {
                mapper.updateById(r);
                // updateById leaves out nulls, but a rule can become the default one
                mapper.update(null, Wrappers.<MdDupRule>lambdaUpdate()
                        .set(MdDupRule::getClassificationId, c.classificationId())
                        .set(MdDupRule::getRemark, c.remark()).eq(MdDupRule::getId, r.getId()));
            }
            auditService.human("DUP_RULE_SAVE", AclTargets.MD, r.getId(), name, kv("keys", keys, "action", c.action()));
        }
        return toVO(r);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.MANAGE_PERM);
        MdDupRule r = require(id);
        try (var scope = auditService.scope()) {
            mapper.update(null, Wrappers.<MdDupRule>lambdaUpdate()
                    .set(MdDupRule::getDeletedAt, System.currentTimeMillis())
                    .set(MdDupRule::getUpdatedBy, UserContext.get()).eq(MdDupRule::getId, id));
            auditService.human("DUP_RULE_DELETE", AclTargets.MD, id, r.getName(), null);
        }
    }

    // ------------------------------------------------------------------ checking

    /** For the page: like {@link #find}, but hides the names of parts that the user may not read. */
    public Result check(Candidate c) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.READ);
        return find(c);
    }

    /** Refuses the creation when a blocking rule finds a duplicate. */
    public void enforce(Candidate c) {
        MdDupRule rule = new Resolver().of(c.classificationId());
        if (rule == null || !BLOCK.equals(rule.getAction())) {
            return;
        }
        Result r = find(c);
        if (r.blocked()) {
            Match m = r.matches().get(0);
            throw BizException.of(ErrorCode.CONFLICT, "与已有物料 " + m.partNumber() + "（" + m.name() + "）重复，规则「"
                    + r.ruleName() + "」不允许新建。请直接使用已有物料，或联系主数据管理员调整规则");
        }
    }

    /** Duplicates of a single part among the existing ones. */
    public Result find(Candidate c) {
        MdDupRule rule = new Resolver().of(c.classificationId());
        if (rule == null) {
            return Result.NONE;
        }
        List<String> keys = keys(rule);
        String key = keyOf(rule, keys, c);
        if (key == null) {
            return Result.NONE;
        }
        List<Match> hits = new ArrayList<>();
        for (Row row : recall(keys, c)) {
            if (key.equals(keyOf(rule, keys, row.toCandidate())) && hits.size() < MAX_MATCHES) {
                hits.add(row.toMatch());
            }
        }
        return new Result(rule.getName(), keys, rule.getAction(), hits);
    }

    /**
     * Checks many parts at once, for imports. All existing parts are read a single time, which for a
     * file of some hundred rows is far cheaper than one search per row. A candidate is also compared
     * with the ones before it; such a match has no id.
     *
     * @return results in the order of {@code list}
     */
    public List<Result> findAll(List<Candidate> list) {
        Resolver resolver = new Resolver();
        if (list.isEmpty() || resolver.rules.isEmpty()) {
            return list.stream().map(c -> Result.NONE).toList();
        }
        Map<String, List<Match>> index = new HashMap<>();
        Map<Long, List<String>> keysOfRule = new HashMap<>();
        for (Row row : allRows(resolver.rules.values())) {
            MdDupRule rule = resolver.of(row.classificationId);
            if (rule == null) {
                continue;
            }
            String key = keyOf(rule, keysOfRule.computeIfAbsent(rule.getId(), x -> keys(rule)), row.toCandidate());
            if (key != null) {
                index.computeIfAbsent(key, k -> new ArrayList<>()).add(row.toMatch());
            }
        }
        List<Result> out = new ArrayList<>();
        for (Candidate c : list) {
            MdDupRule rule = resolver.of(c.classificationId());
            if (rule == null) {
                out.add(Result.NONE);
                continue;
            }
            List<String> keys = keysOfRule.computeIfAbsent(rule.getId(), x -> keys(rule));
            String key = keyOf(rule, keys, c);
            List<Match> hits = key == null ? List.of() : index.getOrDefault(key, List.of());
            out.add(new Result(rule.getName(), keys, rule.getAction(),
                    List.copyOf(hits.size() > MAX_MATCHES ? hits.subList(0, MAX_MATCHES) : hits)));
            if (key != null) {
                index.computeIfAbsent(key, k -> new ArrayList<>()).add(new Match(null, null, c.name(), null, null, 0));
            }
        }
        return out;
    }

    /**
     * Finds duplicates among the existing parts. The suggestion which one to keep prefers a released
     * part, then the one used in most assemblies, then the oldest. Nothing is merged: replacing a part
     * changes BOMs and has to go through a change order.
     */
    public ScanResult scan() {
        long user = UserContext.get();
        aclService.requireDomainPerm(user, AclTargets.PART, PermBits.READ);
        Resolver resolver = new Resolver();
        if (resolver.rules.isEmpty()) {
            return new ScanResult(0, 0, List.of());
        }
        Map<String, List<Row>> byKey = new LinkedHashMap<>();
        Map<String, MdDupRule> ruleOfKey = new HashMap<>();
        List<Row> rows = allRows(resolver.rules.values());
        for (Row row : rows) {
            MdDupRule rule = resolver.of(row.classificationId);
            // An obsolete part has been dealt with already.
            if (rule == null || "OBSOLETE".equals(row.stateCode)) {
                continue;
            }
            String key = keyOf(rule, keys(rule), row.toCandidate());
            if (key != null) {
                byKey.computeIfAbsent(key, k -> new ArrayList<>()).add(row);
                ruleOfKey.put(key, rule);
            }
        }
        List<Group> groups = new ArrayList<>();
        int count = 0;
        for (Map.Entry<String, List<Row>> e : byKey.entrySet()) {
            List<Row> g = e.getValue();
            if (g.size() < 2 || ++count > MAX_GROUPS) {
                continue;
            }
            g.sort(Comparator.comparing((Row r) -> !"RELEASED".equals(r.stateCode))
                    .thenComparing(r -> -r.usedBy).thenComparing(r -> r.id));
            Row keep = g.get(0);
            String reason = ("RELEASED".equals(keep.stateCode) ? "已发布" : "未发布")
                    + "，被 " + keep.usedBy + " 个 BOM 引用，建得" + (g.stream().allMatch(r -> r.id >= keep.id) ? "最早" : "较晚");
            groups.add(new Group(ruleOfKey.get(e.getKey()).getName(), keep.name, keep.id, reason,
                    g.stream().limit(50).map(Row::toMatch).toList()));
        }
        groups.sort(Comparator.comparing(g -> -g.parts().size()));
        return new ScanResult(rows.size(), count, groups);
    }

    // ------------------------------------------------------------------ keys

    /** All key values joined, or null when one of them is empty. Starts with the rule, as rules differ in meaning. */
    private static String keyOf(MdDupRule rule, List<String> keys, Candidate c) {
        StringBuilder sb = new StringBuilder().append(rule.getId());
        for (String k : keys) {
            String v = switch (k) {
                case "NAME" -> PartSimilarityService.normalize(c.name());
                case "TYPE" -> str(c.typeId());
                case "CLASS" -> str(c.classificationId());
                case "UNIT" -> norm(c.unit());
                // Parts without a source are created as "made in house"
                case "SOURCE" -> StringUtils.hasText(c.sourceType()) ? norm(c.sourceType()) : "make";
                default -> norm(c.attributes() == null ? null : c.attributes().get(k.substring(IBA.length())));
            };
            if (v == null || v.isEmpty()) {
                return null;
            }
            sb.append('\u0001').append(v);
        }
        return sb.toString();
    }

    private static String str(Long v) {
        return v == null ? null : v.toString();
    }

    /** Makes 45, "45" and 45.0 the same value, and ignores case and punctuation in texts. */
    static String norm(Object v) {
        if (v == null) {
            return null;
        }
        String s = v.toString().trim();
        try {
            return new BigDecimal(s).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return PartSimilarityService.normalize(s).toLowerCase(Locale.ROOT);
        }
    }

    /** Finds the rule for a class by walking up the class tree. */
    private final class Resolver {
        private final Map<Long, MdDupRule> rules = new HashMap<>();
        private final Map<Long, Long> parents = new HashMap<>();

        Resolver() {
            rules(true).forEach(r -> rules.put(r.getClassificationId(), r));
            if (rules.keySet().stream().anyMatch(Objects::nonNull)) {
                classMapper.selectList(Wrappers.<MdClassification>lambdaQuery()
                                .select(MdClassification::getId, MdClassification::getParentId)
                                .eq(MdClassification::getTenantId, TenantContext.get()))
                        .forEach(c -> parents.put(c.getId(), c.getParentId()));
            }
        }

        MdDupRule of(Long classId) {
            Set<Long> seen = new HashSet<>();
            for (Long c = classId; c != null && seen.add(c); c = parents.get(c)) {
                if (rules.containsKey(c)) {
                    return rules.get(c);
                }
            }
            return rules.get(null);
        }
    }

    // ------------------------------------------------------------------ reading parts

    private static final class Row {
        long id;
        String number;
        String name;
        Long typeId;
        String typeName;
        Long classificationId;
        String unit;
        String sourceType;
        String stateCode;
        int usedBy;
        final Map<String, String> attributes = new HashMap<>();

        Candidate toCandidate() {
            return new Candidate(name, typeId, classificationId, unit, sourceType, attributes);
        }

        Match toMatch() {
            return new Match(id, number, name, typeName, stateCode, usedBy);
        }
    }

    private static final String SELECT = """
            SELECT p.id, p.part_number, p.name, p.type_id, t.name AS type_name, p.classification_id, p.unit,
                   p.source_type, r.state_code,
                   (SELECT COUNT(DISTINCT l.structure_id) FROM bom_line l
                     WHERE l.child_part_id = p.id AND l.deleted_at = 0) AS used_by
              FROM part p
              LEFT JOIN md_type_definition t ON t.id = p.type_id
              LEFT JOIN part_revision r ON r.part_id = p.id AND r.latest = 1 AND r.deleted_at = 0
                   AND r.view_code = 'DESIGN'
             WHERE p.tenant_id = :t AND p.deleted_at = 0 """;

    /**
     * Existing parts that could match, narrowed down by the database. The name is only pre-selected
     * here, by full-text search, because its spelling may differ; the caller compares exactly.
     */
    private List<Row> recall(List<String> keys, Candidate c) {
        MapSqlParameterSource p = new MapSqlParameterSource("t", TenantContext.get());
        StringBuilder sql = new StringBuilder(SELECT);
        if (keys.contains("TYPE")) {
            sql.append(" AND p.type_id = :type");
            p.addValue("type", c.typeId());
        }
        if (keys.contains("CLASS")) {
            sql.append(" AND p.classification_id = :cls");
            p.addValue("cls", c.classificationId());
        }
        List<String> codes = ibaCodes(keys);
        if (keys.contains("NAME")) {
            String q = c.name().toLowerCase(Locale.ROOT).replace('×', 'x').replace('*', 'x').trim();
            sql.append(" AND (p.name = :name OR MATCH(p.name) AGAINST(:q IN NATURAL LANGUAGE MODE))")
                    .append(" ORDER BY (p.name = :name) DESC, MATCH(p.name) AGAINST(:q IN NATURAL LANGUAGE MODE) DESC LIMIT 500");
            p.addValue("name", c.name().trim()).addValue("q", q);
        } else {
            // Without the name an attribute is part of every rule. Texts may be spelled differently, so
            // all parts that have the attribute are compared.
            sql.append(" AND p.id IN (SELECT v.owner_id FROM md_iba_value v WHERE v.owner_type = 'PART' AND v.iba_code = :code)");
            p.addValue("code", codes.get(0));
        }
        return withAttributes(jdbc.query(sql.toString(), p, DupRuleService::row), codes);
    }

    private List<Row> allRows(Collection<MdDupRule> rules) {
        List<Row> rows = jdbc.query(SELECT, new MapSqlParameterSource("t", TenantContext.get()), DupRuleService::row);
        Set<String> codes = new HashSet<>();
        rules.forEach(r -> codes.addAll(ibaCodes(keys(r))));
        return withAttributes(rows, List.copyOf(codes));
    }

    private static Row row(ResultSet rs, int n) throws SQLException {
        Row r = new Row();
        r.id = rs.getLong("id");
        r.number = rs.getString("part_number");
        r.name = rs.getString("name");
        r.typeId = (Long) rs.getObject("type_id", Long.class);
        r.typeName = rs.getString("type_name");
        r.classificationId = rs.getObject("classification_id", Long.class);
        r.unit = rs.getString("unit");
        r.sourceType = rs.getString("source_type");
        r.stateCode = rs.getString("state_code");
        r.usedBy = rs.getInt("used_by");
        return r;
    }

    /** Fills in the attributes of the latest iteration, a thousand parts at a time. */
    private List<Row> withAttributes(List<Row> rows, List<String> codes) {
        if (codes.isEmpty() || rows.isEmpty()) {
            return rows;
        }
        Map<Long, Row> byId = new LinkedHashMap<>();
        rows.forEach(r -> byId.put(r.id, r));
        List<Long> ids = List.copyOf(byId.keySet());
        for (int i = 0; i < ids.size(); i += 1000) {
            jdbc.query("""
                    SELECT v.owner_id, v.iba_code, COALESCE(v.value_text, CAST(v.value_num AS CHAR))
                      FROM md_iba_value v
                      JOIN part_iteration i ON i.id = v.entity_id AND i.latest = 1 AND i.deleted_at = 0
                      JOIN part_revision r ON r.id = i.part_revision_id AND r.latest = 1 AND r.deleted_at = 0
                     WHERE v.owner_type = 'PART' AND v.iba_code IN (:codes) AND v.owner_id IN (:ids)""",
                    new MapSqlParameterSource("codes", codes).addValue("ids", ids.subList(i, Math.min(ids.size(), i + 1000))),
                    rs -> {
                        byId.get(rs.getLong(1)).attributes.put(rs.getString(2), rs.getString(3));
                    });
        }
        return rows;
    }

    // ------------------------------------------------------------------ helpers

    private List<MdDupRule> rules(boolean enabledOnly) {
        return mapper.selectList(Wrappers.<MdDupRule>lambdaQuery().eq(MdDupRule::getTenantId, TenantContext.get())
                .eq(MdDupRule::getDeletedAt, 0L).eq(enabledOnly, MdDupRule::getEnabled, true)
                .orderByAsc(MdDupRule::getClassificationId).orderByAsc(MdDupRule::getId));
    }

    private MdDupRule require(Long id) {
        return rules(false).stream().filter(r -> r.getId().equals(id)).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND, "查重规则不存在：" + id));
    }

    private boolean ibaExists(String code) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM md_iba WHERE iba_code = :c AND deleted_at = 0",
                Map.of("c", code), Integer.class);
        return n != null && n > 0;
    }

    private static List<String> ibaCodes(List<String> keys) {
        return keys.stream().filter(k -> k.startsWith(IBA)).map(k -> k.substring(IBA.length())).toList();
    }

    private List<String> keys(MdDupRule r) {
        try {
            return List.of(json.readValue(r.getKeyFields(), String[].class));
        } catch (JsonProcessingException e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "查重规则「" + r.getName() + "」的字段配置已损坏");
        }
    }

    private String write(List<String> keys) {
        try {
            return json.writeValueAsString(keys);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private RuleVO toVO(MdDupRule r) {
        MdClassification c = r.getClassificationId() == null ? null : classMapper.selectById(r.getClassificationId());
        return new RuleVO(r.getId(), r.getName(), r.getClassificationId(), c == null ? null : c.getName(), keys(r),
                r.getAction(), Boolean.TRUE.equals(r.getEnabled()), r.getRemark());
    }

    private static BizException bad(String msg) {
        return BizException.of(ErrorCode.PARAM_INVALID, msg);
    }
}
