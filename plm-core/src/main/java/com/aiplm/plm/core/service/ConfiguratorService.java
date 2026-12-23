package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.ConfigInstance;
import com.aiplm.plm.core.domain.ConfigItem;
import com.aiplm.plm.core.domain.ConfigRule;
import com.aiplm.plm.core.domain.ConfigVariable;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.mapper.ConfigInstanceMapper;
import com.aiplm.plm.core.mapper.ConfigItemMapper;
import com.aiplm.plm.core.mapper.ConfigRuleMapper;
import com.aiplm.plm.core.mapper.ConfigVariableMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.util.Expr;
import com.aiplm.plm.core.util.Xlsx;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Variant configuration on a super BOM, that is a design BOM that contains the lines of all variants.
 *
 * <p>A configurable product has variables (voltage, colour). Conditions say when a BOM line is used and
 * how many pieces are needed; constraints say which selections are allowed. Choosing a value for each
 * variable gives the BOM of one variant, which can be kept as an instance. An instance is a frozen copy:
 * later changes to the BOM or the rules do not touch it.
 *
 * <p>A line without condition is always used. With several conditions, all of them have to hold.
 */
@Service
@RequiredArgsConstructor
public class ConfiguratorService {

    private static final Set<String> VALUE_TYPES = Set.of("ENUM", "NUMBER", "BOOL");
    private static final Set<String> RULE_TYPES = Set.of("LINE", "QUANTITY", "CONSTRAINT");
    private static final int MAX_DEPTH = 40;
    /** Combinations tried by {@link #check}; a product with more is checked only for broken rules */
    private static final int MAX_COMBINATIONS = 5000;

    private final ConfigItemMapper itemMapper;
    private final ConfigVariableMapper variableMapper;
    private final ConfigRuleMapper ruleMapper;
    private final ConfigInstanceMapper instanceMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final BomStructureService structures;
    private final BomTreeService trees;
    private final NumberGeneratorService numbers;
    private final DirectoryService directory;
    private final CapabilityService capabilities;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper json;

    public record ItemVO(Long id, String itemCode, String name, Long rootPartId, String rootPartNumber, String rootPartName,
                         String description, int variableCount, int ruleCount, int instanceCount) {
    }

    public record Option(String value, String label) {
    }

    /** @param min lower limit of a NUMBER, or null; {@code options} is only filled for ENUM */
    public record VariableVO(Long id, String varCode, String name, String valueType, List<Option> options, BigDecimal min,
                             BigDecimal max, String defaultValue, boolean required, int sortOrder) {
    }

    /** @param orphan the BOM has no such line any more, so the rule has no effect */
    public record RuleVO(Long id, String ruleType, Long parentPartId, String parentPartNumber, Long childPartId,
                         String childPartNumber, String childPartName, String lineNumber, String expression, String message,
                         int sortOrder, boolean orphan) {
    }

    public record DetailVO(ItemVO item, List<VariableVO> variables, List<RuleVO> rules, Long structureId, String bomNote,
                           boolean canEdit) {
    }

    public record Selection(Map<String, String> values, LocalDate asOf, String serial) {
    }

    /** Total need of one part over all places where it is used. */
    public record Need(String partNumber, String partName, String revision, String unit, BigDecimal quantity) {
    }

    /**
     * @param problems why the selection is not allowed; with problems there is no tree
     * @param removed  BOM lines left out by conditions, without counting what lies below them
     * @param parts    the lowest level added up, the list for purchasing and stock
     */
    public record Result(List<String> problems, BomTreeNodeVO tree, int nodeCount, int removed, List<Need> parts) {
    }

    /**
     * @param combinations possible selections, null when there are too many to try or a number has no list of values
     * @param allowed      how many of them violate no constraint
     * @param neverUsed    lines that no allowed selection uses
     */
    public record CheckResult(List<String> errors, Integer combinations, Integer allowed, List<String> neverUsed) {
    }

    public record InstanceVO(Long id, String instanceNo, String name, Long configItemId, String itemName, Map<String, String> selection,
                             int nodeCount, LocalDate effectiveDate, String serialNo, String remark, String createdByName,
                             LocalDateTime createdAt) {
    }

    public record InstanceDetail(InstanceVO header, BomTreeNodeVO tree, List<Need> parts) {
    }

    // ------------------------------------------------------------------ configurable products

    public PageResult<ItemVO> page(String keyword, int current, int size) {
        read();
        LambdaQueryWrapper<ConfigItem> w = Wrappers.<ConfigItem>lambdaQuery().eq(ConfigItem::getTenantId, TenantContext.get())
                .eq(ConfigItem::getDeletedAt, 0L);
        if (StringUtils.hasText(keyword)) {
            w.and(x -> x.like(ConfigItem::getItemCode, keyword.trim()).or().like(ConfigItem::getName, keyword.trim()));
        }
        Page<ConfigItem> p = itemMapper.selectPage(Page.of(current, size), w.orderByDesc(ConfigItem::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), p.getRecords().stream().map(this::toVO).toList());
    }

    public DetailVO detail(Long id) {
        read();
        ConfigItem item = item(id);
        List<ConfigRule> rules = rules(id);
        Long structureId = null;
        String note = null;
        List<BomTreeNodeVO[]> lines = null;
        try {
            structureId = structure(item).getId();
            lines = lines(tree(item, structureId, new Selection(Map.of(), null, null)));
        } catch (BizException e) {
            note = e.getMessage();
        }
        Map<Long, Part> parts = new HashMap<>();
        List<Long> ids = rules.stream().flatMap(r -> java.util.stream.Stream.of(r.getParentPartId(), r.getChildPartId()))
                .filter(Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            partMapper.selectBatchIds(ids).forEach(p -> parts.put(p.getId(), p));
        }
        List<RuleVO> vos = new ArrayList<>();
        for (ConfigRule r : rules) {
            Part parent = parts.get(r.getParentPartId());
            Part child = parts.get(r.getChildPartId());
            boolean orphan = false;
            if (!"CONSTRAINT".equals(r.getRuleType()) && lines != null) {
                orphan = lines.stream().noneMatch(l -> matches(r, l[0], l[1]));
            }
            vos.add(new RuleVO(r.getId(), r.getRuleType(), r.getParentPartId(), parent == null ? null : parent.getPartNumber(),
                    r.getChildPartId(), child == null ? null : child.getPartNumber(), child == null ? null : child.getName(),
                    r.getLineNumber(), r.getExpression(), r.getMessage(), r.getSortOrder(), orphan));
        }
        return new DetailVO(toVO(item), variables(id).stream().map(this::toVO).toList(), vos, structureId, note,
                aclService.can(UserContext.get(), AclTargets.BOM, 0L, PermBits.UPDATE));
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO save(Long id, String code, String name, Long rootPartId, String description) {
        write();
        ConfigItem i = id == null ? new ConfigItem() : item(id);
        i.setItemCode(Records.text(code, "配置编码", 50, true));
        i.setName(Records.text(name, "配置名称", 200, true));
        i.setDescription(Records.text(description, "说明", 1000, false));
        if (rootPartId == null) {
            throw Records.bad("请选择顶层物料");
        }
        aclService.require(UserContext.get(), AclTargets.PART, rootPartId, PermBits.READ);
        if (id != null && !rootPartId.equals(i.getRootPartId())
                && rules(id).stream().anyMatch(r -> !"CONSTRAINT".equals(r.getRuleType()))) {
            throw BizException.of(ErrorCode.CONFLICT, "已有 BOM 行规则，不能换顶层物料；请先删除规则，或新建一个配置");
        }
        i.setRootPartId(rootPartId);
        structure(i);
        try (var scope = auditService.scope()) {
            String dup = "配置编码 " + i.getItemCode() + " 已存在";
            if (id == null) {
                Records.insert(itemMapper, i, dup);
            } else {
                Records.update(itemMapper, i, dup);
            }
            auditService.human(id == null ? "CONFIG_CREATE" : "CONFIG_UPDATE", AclTargets.BOM, i.getId(), i.getItemCode(), kv("name", i.getName()));
        }
        return detail(i.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.DELETE);
        ConfigItem i = item(id);
        long used = instanceMapper.selectCount(instances().eq(ConfigInstance::getConfigItemId, id));
        if (used > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "已有 " + used + " 个选配实例，不能删除");
        }
        try (var scope = auditService.scope()) {
            variables(id).forEach(v -> Records.delete(variableMapper, v.getId()));
            rules(id).forEach(r -> Records.delete(ruleMapper, r.getId()));
            Records.delete(itemMapper, id);
            auditService.human("CONFIG_DELETE", AclTargets.BOM, id, i.getItemCode(), null);
        }
    }

    // ------------------------------------------------------------------ variables

    @Transactional(rollbackFor = Exception.class)
    public DetailVO saveVariable(Long itemId, Long id, VariableVO c) {
        write();
        ConfigItem item = item(itemId);
        ConfigVariable v = id == null ? new ConfigVariable() : variable(itemId, id);
        String code = Records.text(c.varCode(), "变量代号", 50, true);
        if (!code.matches("[A-Za-z_][A-Za-z0-9_]*") || Set.of("PI", "true", "false").contains(code)) {
            throw Records.bad("变量代号只能是字母、数字和下划线，以字母开头，且不能是 PI、true、false");
        }
        if (id != null && !code.equals(v.getVarCode())) {
            requireUnused(itemId, v.getVarCode(), "改代号");
        }
        v.setConfigItemId(itemId);
        v.setVarCode(code);
        v.setName(Records.text(c.name(), "变量名称", 100, true));
        v.setValueType(Records.oneOf(c.valueType(), VALUE_TYPES, "取值类型"));
        v.setRequired(c.required());
        v.setSortOrder(c.sortOrder());
        v.setOptionsJson(options(c));
        v.setDefaultValue(Records.text(c.defaultValue(), "默认值", 100, false));
        if (v.getDefaultValue() != null) {
            String problem = problem(v, v.getDefaultValue());
            if (problem != null) {
                throw Records.bad("默认值不对：" + problem);
            }
        }
        try (var scope = auditService.scope()) {
            String dup = "变量 " + code + " 已存在";
            if (id == null) {
                Records.insert(variableMapper, v, dup);
            } else {
                Records.update(variableMapper, v, dup);
            }
            auditService.human("CONFIG_VARIABLE_SAVE", AclTargets.BOM, itemId, item.getItemCode(), kv("variable", code));
        }
        return detail(itemId);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO deleteVariable(Long itemId, Long id) {
        write();
        ConfigItem item = item(itemId);
        ConfigVariable v = variable(itemId, id);
        requireUnused(itemId, v.getVarCode(), "删除");
        try (var scope = auditService.scope()) {
            Records.delete(variableMapper, id);
            auditService.human("CONFIG_VARIABLE_DELETE", AclTargets.BOM, itemId, item.getItemCode(), kv("variable", v.getVarCode()));
        }
        return detail(itemId);
    }

    // ------------------------------------------------------------------ rules

    @Transactional(rollbackFor = Exception.class)
    public DetailVO saveRule(Long itemId, Long id, RuleVO c) {
        write();
        ConfigItem item = item(itemId);
        ConfigRule r = id == null ? new ConfigRule() : rule(itemId, id);
        r.setConfigItemId(itemId);
        r.setRuleType(Records.oneOf(c.ruleType(), RULE_TYPES, "规则类型"));
        r.setExpression(Records.text(c.expression(), "表达式", 1000, true));
        parse(r.getExpression(), variables(itemId));
        boolean constraint = "CONSTRAINT".equals(r.getRuleType());
        r.setMessage(Records.text(c.message(), "提示文字", 300, constraint));
        r.setSortOrder(c.sortOrder());
        r.setParentPartId(constraint ? null : c.parentPartId());
        r.setChildPartId(constraint ? null : c.childPartId());
        r.setLineNumber(constraint ? null : c.lineNumber());
        if (!constraint) {
            if (lines(tree(item, structure(item).getId(), new Selection(Map.of(), null, null))).stream().noneMatch(l -> matches(r, l[0], l[1]))) {
                throw Records.bad("顶层物料的 BOM 里没有这一行，请从 BOM 里重新选择");
            }
            if ("QUANTITY".equals(r.getRuleType()) && rules(itemId).stream().anyMatch(o -> !o.getId().equals(id) && "QUANTITY".equals(o.getRuleType())
                    && Objects.equals(o.getParentPartId(), r.getParentPartId()) && Objects.equals(o.getChildPartId(), r.getChildPartId())
                    && Objects.equals(o.getLineNumber(), r.getLineNumber()))) {
                throw BizException.of(ErrorCode.CONFLICT, "这一行已经有数量规则，请直接修改原来的规则");
            }
        }
        try (var scope = auditService.scope()) {
            if (id == null) {
                Records.insert(ruleMapper, r, "规则重复");
            } else {
                Records.update(ruleMapper, r, "规则重复");
            }
            auditService.human("CONFIG_RULE_SAVE", AclTargets.BOM, itemId, item.getItemCode(), kv("type", r.getRuleType(), "expression", r.getExpression()));
        }
        return detail(itemId);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO deleteRule(Long itemId, Long id) {
        write();
        ConfigItem item = item(itemId);
        ConfigRule r = rule(itemId, id);
        try (var scope = auditService.scope()) {
            Records.delete(ruleMapper, id);
            auditService.human("CONFIG_RULE_DELETE", AclTargets.BOM, itemId, item.getItemCode(), kv("expression", r.getExpression()));
        }
        return detail(itemId);
    }

    // ------------------------------------------------------------------ configuring

    /** The BOM for a selection, or the reasons why the selection is not possible. */
    public Result evaluate(Long itemId, Selection s) {
        read();
        ConfigItem item = item(itemId);
        List<ConfigVariable> variables = variables(itemId);
        List<ConfigRule> rules = rules(itemId);
        Map<String, Object> vars = new HashMap<>();
        List<String> problems = values(variables, s.values() == null ? Map.of() : s.values(), vars);
        if (problems.isEmpty()) {
            problems.addAll(violations(rules, vars));
        }
        if (!problems.isEmpty()) {
            return new Result(problems, null, 0, 0, List.of());
        }
        BomTreeNodeVO root = tree(item, structure(item).getId(), s);
        int[] removed = {0};
        prune(root, rules, vars, removed);
        return new Result(List.of(), root, count(root), removed[0], needs(root));
    }

    /** Looks for mistakes: broken rules, contradictory constraints and lines that can never be used. */
    public CheckResult check(Long itemId) {
        read();
        ConfigItem item = item(itemId);
        List<ConfigVariable> variables = variables(itemId);
        List<ConfigRule> rules = rules(itemId);
        List<String> errors = new ArrayList<>();
        List<BomTreeNodeVO[]> lines = lines(tree(item, structure(item).getId(), new Selection(Map.of(), null, null)));
        List<ConfigRule> sound = new ArrayList<>();
        for (ConfigRule r : rules) {
            try {
                parse(r.getExpression(), variables);
                if (!"CONSTRAINT".equals(r.getRuleType()) && lines.stream().noneMatch(l -> matches(r, l[0], l[1]))) {
                    errors.add("规则「" + r.getExpression() + "」对应的 BOM 行已经不存在");
                } else {
                    sound.add(r);
                }
            } catch (BizException e) {
                errors.add("规则「" + r.getExpression() + "」：" + e.getMessage());
            }
        }
        List<List<String>> choices = new ArrayList<>();
        long total = 1;
        for (ConfigVariable v : variables) {
            List<String> c = switch (v.getValueType()) {
                case "ENUM" -> new ArrayList<>(toVO(v).options().stream().map(Option::value).toList());
                case "BOOL" -> new ArrayList<>(List.of("true", "false"));
                default -> null;
            };
            if (c == null) {
                return new CheckResult(errors, null, null, List.of());
            }
            if (!Boolean.TRUE.equals(v.getRequired())) {
                c.add(null);
            }
            choices.add(c);
            total *= c.size();
            if (total > MAX_COMBINATIONS) {
                return new CheckResult(errors, null, null, List.of());
            }
        }
        Set<BomTreeNodeVO> used = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<BomTreeNodeVO[]> conditional = lines.stream().filter(l -> sound.stream()
                .anyMatch(r -> "LINE".equals(r.getRuleType()) && matches(r, l[0], l[1]))).toList();
        int allowed = 0;
        for (int n = 0; n < total; n++) {
            Map<String, Object> vars = new HashMap<>();
            int rest = n;
            for (int i = 0; i < variables.size(); i++) {
                String value = choices.get(i).get(rest % choices.get(i).size());
                rest /= choices.get(i).size();
                vars.put(variables.get(i).getVarCode(), typed(variables.get(i), value));
            }
            if (!violations(sound, vars).isEmpty()) {
                continue;
            }
            allowed++;
            for (BomTreeNodeVO[] l : conditional) {
                try {
                    if (used(l[0], l[1], sound, vars)) {
                        used.add(l[1]);
                    }
                } catch (BizException e) {
                    if (errors.size() < 20 && !errors.contains(e.getMessage())) {
                        errors.add(e.getMessage());
                    }
                }
            }
        }
        if (allowed == 0) {
            errors.add("约束互相矛盾：没有任何一种选择能通过");
        }
        return new CheckResult(errors, (int) total, allowed, allowed == 0 ? List.of() : conditional.stream().filter(l -> !used.contains(l[1]))
                .map(l -> l[0].getPartNumber() + " → " + l[1].getPartNumber() + " " + l[1].getPartName() + "（行 " + l[1].getLineNumber() + "）").distinct().toList());
    }

    // ------------------------------------------------------------------ instances

    public PageResult<InstanceVO> pageInstances(Long itemId, String keyword, int current, int size) {
        read();
        LambdaQueryWrapper<ConfigInstance> w = instances().eq(itemId != null, ConfigInstance::getConfigItemId, itemId);
        if (StringUtils.hasText(keyword)) {
            w.and(x -> x.like(ConfigInstance::getInstanceNo, keyword.trim()).or().like(ConfigInstance::getName, keyword.trim()));
        }
        // The frozen tree can be large and is not shown in a list
        w.select(ConfigInstance.class, f -> !"tree_json".equals(f.getColumn()));
        Page<ConfigInstance> p = instanceMapper.selectPage(Page.of(current, size), w.orderByDesc(ConfigInstance::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), p.getRecords().stream().map(this::toVO).toList());
    }

    @Transactional(rollbackFor = Exception.class)
    public InstanceDetail createInstance(Long itemId, String name, Selection s, String remark) {
        capabilities.requireEffective("BOM_CONFIGURATOR");
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        Result r = evaluate(itemId, s);
        if (!r.problems().isEmpty()) {
            throw Records.bad(String.join("；", r.problems()));
        }
        ConfigItem item = item(itemId);
        ConfigInstance i = new ConfigInstance();
        i.setConfigItemId(itemId);
        i.setName(Records.text(name, "实例名称", 200, true));
        i.setRemark(Records.text(remark, "备注", 500, false));
        i.setStructureId(structure(item).getId());
        i.setEffectiveDate(s.asOf());
        i.setSerialNo(Records.text(s.serial(), "序列号", 50, false));
        i.setNodeCount(r.nodeCount());
        // Defaults are written out, so that the instance stays readable when a default changes later
        Map<String, String> chosen = new LinkedHashMap<>();
        for (ConfigVariable v : variables(itemId)) {
            String value = s.values() == null ? null : s.values().get(v.getVarCode());
            chosen.put(v.getVarCode(), StringUtils.hasText(value) ? value.trim() : v.getDefaultValue());
        }
        i.setInstanceNo(numbers.generate("CONFIG_INSTANCE_NO"));
        try {
            i.setSelectionJson(json.writeValueAsString(chosen));
            i.setTreeJson(json.writeValueAsString(r.tree()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        try (var scope = auditService.scope()) {
            Records.insert(instanceMapper, i, "实例编号重复，请重试");
            auditService.human("CONFIG_INSTANCE_CREATE", AclTargets.BOM, i.getId(), i.getInstanceNo(), kv("item", item.getItemCode(), "selection", chosen));
        }
        return instance(i.getId());
    }

    public InstanceDetail instance(Long id) {
        read();
        ConfigInstance i = Records.require(instanceMapper, id, "选配实例");
        ConfigItem item = itemMapper.selectById(i.getConfigItemId());
        aclService.require(UserContext.get(), AclTargets.PART, item.getRootPartId(), PermBits.READ);
        try {
            BomTreeNodeVO root = json.readValue(i.getTreeJson(), BomTreeNodeVO.class);
            return new InstanceDetail(toVO(i), root, needs(root));
        } catch (JsonProcessingException e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "选配实例 " + i.getInstanceNo() + " 的 BOM 已损坏");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteInstance(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.DELETE);
        ConfigInstance i = Records.require(instanceMapper, id, "选配实例");
        try (var scope = auditService.scope()) {
            Records.delete(instanceMapper, id);
            auditService.human("CONFIG_INSTANCE_DELETE", AclTargets.BOM, id, i.getInstanceNo(), kv("name", i.getName()));
        }
    }

    public byte[] exportInstance(Long id) {
        InstanceDetail d = instance(id);
        List<List<?>> tree = new ArrayList<>();
        flatten(d.tree(), 0, tree);
        String note = d.header().instanceNo() + " " + d.header().name() + "；" + d.header().selection();
        return new Xlsx().sheet("BOM", note, List.of("层级", "行号", "编码", "名称", "版本", "数量", "单位"), tree)
                .sheet("用量汇总", "最底层物料的合计用量", List.of("编码", "名称", "版本", "数量", "单位"),
                        d.parts().stream().map(n -> java.util.Arrays.asList(n.partNumber(), n.partName(), n.revision(), n.quantity(), n.unit())).toList())
                .toBytes();
    }

    // ------------------------------------------------------------------ tree work

    private static void flatten(BomTreeNodeVO n, int depth, List<List<?>> out) {
        out.add(java.util.Arrays.asList(depth, n.getLineNumber(), n.getPartNumber(), n.getPartName(), revision(n), n.getQuantity(), n.getUnit()));
        n.getChildren().forEach(c -> flatten(c, depth + 1, out));
    }

    private static String revision(BomTreeNodeVO n) {
        return n.getResolvedRevision() == null ? n.getChildRevision() : n.getResolvedRevision();
    }

    private static int count(BomTreeNodeVO n) {
        return 1 + n.getChildren().stream().mapToInt(ConfiguratorService::count).sum();
    }

    /** All lines as pairs of parent and child. */
    private static List<BomTreeNodeVO[]> lines(BomTreeNodeVO root) {
        List<BomTreeNodeVO[]> out = new ArrayList<>();
        for (BomTreeNodeVO c : root.getChildren()) {
            out.add(new BomTreeNodeVO[]{root, c});
            out.addAll(lines(c));
        }
        return out;
    }

    static boolean matches(ConfigRule r, BomTreeNodeVO parent, BomTreeNodeVO child) {
        return Objects.equals(r.getParentPartId(), parent.getPartId()) && Objects.equals(r.getChildPartId(), child.getPartId())
                && Objects.equals(r.getLineNumber(), child.getLineNumber());
    }

    static boolean used(BomTreeNodeVO parent, BomTreeNodeVO child, List<ConfigRule> rules, Map<String, Object> vars) {
        for (ConfigRule r : rules) {
            if ("LINE".equals(r.getRuleType()) && matches(r, parent, child)
                    && !run(r, () -> Expr.parse(r.getExpression()).bool(vars))) {
                return false;
            }
        }
        return true;
    }

    static void prune(BomTreeNodeVO node, List<ConfigRule> rules, Map<String, Object> vars, int[] removed) {
        List<BomTreeNodeVO> kept = new ArrayList<>();
        for (BomTreeNodeVO c : node.getChildren()) {
            if (!used(node, c, rules, vars)) {
                removed[0]++;
                continue;
            }
            for (ConfigRule r : rules) {
                if ("QUANTITY".equals(r.getRuleType()) && matches(r, node, c)) {
                    BigDecimal q = BigDecimal.valueOf(run(r, () -> Expr.parse(r.getExpression()).number(vars)))
                            .setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
                    if (q.signum() <= 0) {
                        throw Records.bad("数量规则「" + r.getExpression() + "」算出 " + q.toPlainString() + "，数量必须大于 0");
                    }
                    c.setQuantity(q.scale() < 0 ? q.setScale(0) : q);
                }
            }
            prune(c, rules, vars, removed);
            kept.add(c);
        }
        node.setChildren(kept);
    }

    /** Quantities of the lowest level multiplied along the way and added up. */
    static List<Need> needs(BomTreeNodeVO root) {
        Map<String, Need> out = new TreeMap<>();
        root.getChildren().forEach(c -> collect(c, BigDecimal.ONE, out));
        return new ArrayList<>(out.values());
    }

    private static void collect(BomTreeNodeVO n, BigDecimal factor, Map<String, Need> out) {
        BigDecimal q = factor.multiply(n.getQuantity() == null ? BigDecimal.ONE : n.getQuantity());
        if (!n.getChildren().isEmpty()) {
            n.getChildren().forEach(c -> collect(c, q, out));
            return;
        }
        out.merge(n.getPartNumber() + "|" + revision(n) + "|" + n.getUnit(),
                new Need(n.getPartNumber(), n.getPartName(), revision(n), n.getUnit(), q.stripTrailingZeros().scale() < 0 ? q.setScale(0, RoundingMode.HALF_UP) : q.stripTrailingZeros()),
                (a, b) -> new Need(a.partNumber(), a.partName(), a.revision(), a.unit(), a.quantity().add(b.quantity())));
    }

    // ------------------------------------------------------------------ values and expressions

    private interface Calc<T> {
        T get();
    }

    private static <T> T run(ConfigRule r, Calc<T> c) {
        try {
            return c.get();
        } catch (Expr.ExprException e) {
            throw Records.bad("规则「" + r.getExpression() + "」算不出结果：" + e.getMessage());
        }
    }

    private static List<String> violations(List<ConfigRule> rules, Map<String, Object> vars) {
        List<String> out = new ArrayList<>();
        for (ConfigRule r : rules) {
            if ("CONSTRAINT".equals(r.getRuleType())) {
                try {
                    if (!Expr.parse(r.getExpression()).bool(vars)) {
                        out.add(r.getMessage());
                    }
                } catch (Expr.ExprException e) {
                    out.add("约束「" + r.getExpression() + "」算不出结果：" + e.getMessage());
                }
            }
        }
        return out;
    }

    private List<String> values(List<ConfigVariable> variables, Map<String, String> given, Map<String, Object> vars) {
        List<String> problems = new ArrayList<>();
        for (String code : given.keySet()) {
            if (variables.stream().noneMatch(v -> v.getVarCode().equals(code))) {
                problems.add("没有变量 " + code);
            }
        }
        for (ConfigVariable v : variables) {
            String value = StringUtils.hasText(given.get(v.getVarCode())) ? given.get(v.getVarCode()).trim() : v.getDefaultValue();
            if (value == null) {
                if (Boolean.TRUE.equals(v.getRequired())) {
                    problems.add("请选择「" + v.getName() + "」");
                }
                vars.put(v.getVarCode(), null);
                continue;
            }
            String problem = problem(v, value);
            if (problem != null) {
                problems.add("「" + v.getName() + "」" + problem);
            } else {
                vars.put(v.getVarCode(), typed(v, value));
            }
        }
        return problems;
    }

    private static Object typed(ConfigVariable v, String value) {
        return value == null ? null : switch (v.getValueType()) {
            case "NUMBER" -> Double.valueOf(value);
            case "BOOL" -> Boolean.valueOf(value);
            default -> value;
        };
    }

    private String problem(ConfigVariable v, String value) {
        VariableVO vo = toVO(v);
        switch (v.getValueType()) {
            case "BOOL":
                return Set.of("true", "false").contains(value) ? null : "只能是 是 或 否";
            case "NUMBER":
                try {
                    BigDecimal n = new BigDecimal(value);
                    return vo.min() != null && n.compareTo(vo.min()) < 0 || vo.max() != null && n.compareTo(vo.max()) > 0
                            ? "超出范围 " + (vo.min() == null ? "" : vo.min().toPlainString()) + " ~ " + (vo.max() == null ? "" : vo.max().toPlainString()) : null;
                } catch (NumberFormatException e) {
                    return "应为数字";
                }
            default:
                return vo.options().stream().anyMatch(o -> o.value().equals(value)) ? null : "没有选项 " + value;
        }
    }

    private String options(VariableVO c) {
        Map<String, Object> limits = new LinkedHashMap<>();
        try {
            switch (c.valueType()) {
                case "ENUM":
                    if (c.options() == null || c.options().isEmpty() || c.options().size() > 200) {
                        throw Records.bad("枚举变量需要 1 到 200 个选项");
                    }
                    Set<String> seen = new java.util.HashSet<>();
                    for (Option o : c.options()) {
                        String v = Records.text(o.value(), "选项值", 100, true);
                        if (v.contains("\"") || v.contains("'") || !v.equals(o.value()) || !seen.add(v)) {
                            throw Records.bad("选项值不能重复，不能含引号，首尾不能有空格：" + v);
                        }
                        Records.text(o.label(), "选项名称", 100, false);
                    }
                    return json.writeValueAsString(c.options());
                case "NUMBER":
                    if (c.min() != null && c.max() != null && c.min().compareTo(c.max()) > 0) {
                        throw Records.bad("最小值不能大于最大值");
                    }
                    limits.put("min", c.min());
                    limits.put("max", c.max());
                    return json.writeValueAsString(limits);
                default:
                    return null;
            }
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void parse(String expression, List<ConfigVariable> variables) {
        try {
            for (String name : Expr.parse(expression).variables()) {
                if (variables.stream().noneMatch(v -> v.getVarCode().equals(name))) {
                    throw Records.bad("表达式用到了没有定义的变量 " + name + "（文字取值要加引号，例如 \"" + name + "\"）");
                }
            }
        } catch (Expr.ExprException e) {
            throw Records.bad("表达式写法有误：" + e.getMessage());
        }
    }

    private void requireUnused(Long itemId, String code, String what) {
        for (ConfigRule r : rules(itemId)) {
            if (Expr.parse(r.getExpression()).variables().contains(code)) {
                throw BizException.of(ErrorCode.CONFLICT, "规则「" + r.getExpression() + "」还在用变量 " + code + "，不能" + what);
            }
        }
    }

    // ------------------------------------------------------------------ loading

    private BomTreeNodeVO tree(ConfigItem item, Long structureId, Selection s) {
        boolean context = s.asOf() != null || StringUtils.hasText(s.serial());
        return trees.tree(structureId, MAX_DEPTH, context ? new EffectivityQuery(s.asOf() == null ? null : s.asOf().atStartOfDay(),
                StringUtils.hasText(s.serial()) ? s.serial().trim() : null, null, item.getId()) : null);
    }

    /** Design BOM of the latest revision of the root part. */
    private BomStructure structure(ConfigItem item) {
        PartRevision r = revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery().eq(PartRevision::getPartId, item.getRootPartId())
                .eq(PartRevision::getTenantId, TenantContext.get()).eq(PartRevision::getViewCode, "DESIGN").eq(PartRevision::getLatest, true)
                .eq(PartRevision::getDeletedAt, 0L).last("LIMIT 1"));
        BomStructure s = r == null ? null : structures.find(r.getId(), "DESIGN");
        if (s == null) {
            throw BizException.of(ErrorCode.CONFLICT, "顶层物料的最新版本还没有设计 BOM，请先搭建包含全部可选件的 BOM");
        }
        return s;
    }

    private ConfigItem item(Long id) {
        ConfigItem i = Records.require(itemMapper, id, "配置");
        if (i.getRootPartId() != null) {
            aclService.require(UserContext.get(), AclTargets.PART, i.getRootPartId(), PermBits.READ);
        }
        return i;
    }

    private List<ConfigVariable> variables(Long itemId) {
        return variableMapper.selectList(Wrappers.<ConfigVariable>lambdaQuery().eq(ConfigVariable::getConfigItemId, itemId)
                .eq(ConfigVariable::getDeletedAt, 0L).orderByAsc(ConfigVariable::getSortOrder).orderByAsc(ConfigVariable::getId));
    }

    private List<ConfigRule> rules(Long itemId) {
        return ruleMapper.selectList(Wrappers.<ConfigRule>lambdaQuery().eq(ConfigRule::getConfigItemId, itemId)
                .eq(ConfigRule::getDeletedAt, 0L).orderByAsc(ConfigRule::getSortOrder).orderByAsc(ConfigRule::getId));
    }

    private ConfigVariable variable(Long itemId, Long id) {
        ConfigVariable v = Records.require(variableMapper, id, "变量");
        if (!v.getConfigItemId().equals(itemId)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "变量不属于这个配置：" + id);
        }
        return v;
    }

    private ConfigRule rule(Long itemId, Long id) {
        ConfigRule r = Records.require(ruleMapper, id, "规则");
        if (!r.getConfigItemId().equals(itemId)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "规则不属于这个配置：" + id);
        }
        return r;
    }

    private static LambdaQueryWrapper<ConfigInstance> instances() {
        return Wrappers.<ConfigInstance>lambdaQuery().eq(ConfigInstance::getTenantId, TenantContext.get()).eq(ConfigInstance::getDeletedAt, 0L);
    }

    private void read() {
        capabilities.requireEffective("BOM_CONFIGURATOR");
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
    }

    private void write() {
        capabilities.requireEffective("BOM_CONFIGURATOR");
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.UPDATE);
    }

    private ItemVO toVO(ConfigItem i) {
        Part p = i.getRootPartId() == null ? null : partMapper.selectById(i.getRootPartId());
        return new ItemVO(i.getId(), i.getItemCode(), i.getName(), i.getRootPartId(), p == null ? null : p.getPartNumber(),
                p == null ? null : p.getName(), i.getDescription(), variables(i.getId()).size(), rules(i.getId()).size(),
                instanceMapper.selectCount(instances().eq(ConfigInstance::getConfigItemId, i.getId())).intValue());
    }

    private VariableVO toVO(ConfigVariable v) {
        List<Option> options = new ArrayList<>();
        BigDecimal min = null;
        BigDecimal max = null;
        JsonNode n = tree(v.getOptionsJson());
        if (n != null && n.isArray()) {
            n.forEach(o -> options.add(new Option(o.path("value").asText(), o.path("label").asText(o.path("value").asText()))));
        } else if (n != null) {
            min = n.hasNonNull("min") ? n.get("min").decimalValue() : null;
            max = n.hasNonNull("max") ? n.get("max").decimalValue() : null;
        }
        return new VariableVO(v.getId(), v.getVarCode(), v.getName(), v.getValueType(), options, min, max, v.getDefaultValue(),
                Boolean.TRUE.equals(v.getRequired()), v.getSortOrder());
    }

    private InstanceVO toVO(ConfigInstance i) {
        Map<String, String> selection = new LinkedHashMap<>();
        JsonNode n = tree(i.getSelectionJson());
        if (n != null) {
            n.fields().forEachRemaining(e -> selection.put(e.getKey(), e.getValue().asText(null)));
        }
        ConfigItem item = itemMapper.selectById(i.getConfigItemId());
        return new InstanceVO(i.getId(), i.getInstanceNo(), i.getName(), i.getConfigItemId(), item == null ? null : item.getName(), selection,
                i.getNodeCount(), i.getEffectiveDate(), i.getSerialNo(), i.getRemark(), directory.name(i.getCreatedBy()), i.getCreatedAt());
    }

    private JsonNode tree(String s) {
        try {
            return s == null ? null : json.readTree(s);
        } catch (JsonProcessingException e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "配置数据已损坏");
        }
    }
}
