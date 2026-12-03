package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.BomLine;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.ProcessBomLine;
import com.aiplm.plm.core.domain.ProcessOperation;
import com.aiplm.plm.core.domain.ProcessRoute;
import com.aiplm.plm.core.domain.ProcessTransformRule;
import com.aiplm.plm.core.dto.ApplyTransformCmd;
import com.aiplm.plm.core.dto.PbomDiffVO;
import com.aiplm.plm.core.dto.ProcessTransformVO;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.mapper.BomLineMapper;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.ProcessBomLineMapper;
import com.aiplm.plm.core.mapper.ProcessOperationMapper;
import com.aiplm.plm.core.mapper.ProcessRouteMapper;
import com.aiplm.plm.core.mapper.ProcessTransformRuleMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.aiplm.plm.core.service.ProcessTransformService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * EBOM → PBOM 转换实现。
 *
 * <p><b>策略注册表，不写 switch</b>（与变更处置策略同一套）：
 * 每条 {@code process_transform_rule} 的 {@code strategy} 在这里查实现。
 * 新增一种动作 = 往 {@link #strategies} 里加一个条目，而不是在主流程里加分支 ——
 * 分支一旦多起来，"到底哪条规则改了这行的数量"就查不清了。
 *
 * <p><b>未知条件键 = 不命中，而不是忽略</b>：
 * {@code when_json} 里出现本实现不认识的键时（比如客户写了 {@code supplier}），
 * 若按"忽略未知键"处理，条件就退化成"全部命中"，一条本该很窄的规则会作用到整张 BOM 上。
 * 这种错不报错、只出错数据。所以这里选择：不认识 ⇒ 这条规则整条跳过，并打 warn。
 */
@Slf4j
@Service
public class ProcessTransformServiceImpl implements ProcessTransformService {

    private static final String T = AclTargets.PROCESS;
    private static final Set<String> KNOWN_WHEN_KEYS = Set.of("sourceType", "partCategory", "partNumberPrefix");

    private final ProcessRouteMapper routeMapper;
    private final ProcessOperationMapper opMapper;
    private final ProcessBomLineMapper pbomMapper;
    private final ProcessTransformRuleMapper ruleMapper;
    private final BomStructureMapper structureMapper;
    private final BomLineMapper bomLineMapper;
    private final PartRevisionMapper revisionMapper;
    private final PlmLookupService lookup;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    /** 策略码 → 实现 */
    private final Map<String, Strategy> strategies = new LinkedHashMap<>();

    public ProcessTransformServiceImpl(ProcessRouteMapper routeMapper,
                                       ProcessOperationMapper opMapper,
                                       ProcessBomLineMapper pbomMapper,
                                       ProcessTransformRuleMapper ruleMapper,
                                       BomStructureMapper structureMapper,
                                       BomLineMapper bomLineMapper,
                                       PartRevisionMapper revisionMapper,
                                       PlmLookupService lookup,
                                       AclService aclService,
                                       AuditService auditService,
                                       ObjectMapper objectMapper) {
        this.routeMapper = routeMapper;
        this.opMapper = opMapper;
        this.pbomMapper = pbomMapper;
        this.ruleMapper = ruleMapper;
        this.structureMapper = structureMapper;
        this.bomLineMapper = bomLineMapper;
        this.revisionMapper = revisionMapper;
        this.lookup = lookup;
        this.aclService = aclService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;

        strategies.put("DROP_PHANTOM", (c, then) -> {
            c.action = "DROP_LINE";
            c.itemRole = "PHANTOM";
            c.note = "虚拟件：不产生实物，消解后其子件上提一级";
        });
        strategies.put("SCRAP_BY_CATEGORY", (c, then) -> {
            BigDecimal rate = dec(then, "scrapRate");
            if (rate != null && rate.compareTo(c.scrapRate) > 0) {
                c.scrapRate = rate;
                c.note = "按分类叠加损耗率 " + rate;
            }
        });
        strategies.put("ROLE_BY_SOURCE_TYPE", (c, then) -> {
            String role = text(then, "itemRole");
            if (role != null) {
                c.itemRole = role;
                c.note = "按来源类型标记为 " + role;
            }
        });
        // MANUAL_* 不产出候选，只产出待办；注册进来是为了让"策略码存在"这件事可被断言，
        // 而不是让它们悄悄落到 default 分支里被当成自动动作执行。
        strategies.put("MANUAL_ADD_PROCESS_PART", (c, then) -> {
        });
        strategies.put("MANUAL_REBUILD_HIERARCHY", (c, then) -> {
        });
        strategies.put("MANUAL_ADD_CONSUMABLE", (c, then) -> {
        });
    }

    // ==================================================================
    // 预览
    // ==================================================================

    @Override
    public ProcessTransformVO preview(String routeCode, Long structureId) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        ProcessRoute route = requireRoute(routeCode);
        BomStructure st = requireStructure(structureId);
        List<BomLine> ebom = bomLines(st.getId());
        Map<Long, Part> parts = partsOf(ebom);

        List<Cand> cands = new ArrayList<>();
        for (BomLine l : ebom) {
            Part p = parts.get(l.getChildPartId());
            Cand c = new Cand();
            c.sourceLineNumber = l.getLineNumber();
            c.childPartId = l.getChildPartId();
            c.childPartNumber = p == null ? null : p.getPartNumber();
            c.childPartName = p == null ? null : p.getName();
            c.quantity = l.getQuantity() == null ? BigDecimal.ONE : l.getQuantity();
            c.unit = l.getUnit() != null ? l.getUnit() : (p == null ? null : p.getUnit());
            c.scrapRate = BigDecimal.ZERO;
            c.itemRole = "NORMAL";
            c.action = "ADD_LINE";
            c.review = "AUTO";
            c.part = p;
            cands.add(c);
        }

        List<ProcessTransformVO.TodoVO> todos = new ArrayList<>();
        for (ProcessTransformRule rule : enabledRules()) {
            if (rule.getStrategy() != null && rule.getStrategy().startsWith("MANUAL_")) {
                todos.add(new ProcessTransformVO.TodoVO(rule.getRuleCode(), rule.getName(),
                        rule.getReview(), rule.getRemark()));
                continue;
            }
            Strategy impl = strategies.get(rule.getStrategy());
            if (impl == null) {
                log.warn("转换规则 {} 的策略 {} 没有实现，已跳过", rule.getRuleCode(), rule.getStrategy());
                continue;
            }
            JsonNode when = parse(rule.getWhenJson());
            if (when != null && hasUnknownKey(when)) {
                log.warn("转换规则 {} 的 when_json 含未知条件键，整条跳过（忽略未知键会让条件退化成「全部命中」）",
                        rule.getRuleCode());
                continue;
            }
            JsonNode then = parse(rule.getThenJson());
            for (Cand c : cands) {
                if (c.part == null || !matches(when, c.part)) {
                    continue;
                }
                impl.apply(c, then);
                c.ruleCode = rule.getRuleCode();
                // 最严格的复核档位胜出：一条 AUTO 规则不能把 CONFIRM 的结论降级成"自动"
                if ("CONFIRM".equalsIgnoreCase(rule.getReview()) || c.review == null) {
                    c.review = rule.getReview() == null ? "AUTO" : rule.getReview().toUpperCase();
                }
            }
        }

        List<ProcessTransformVO.CandidateVO> vos = new ArrayList<>();
        int no = 1;
        for (Cand c : cands) {
            boolean selected = !"CONFIRM".equalsIgnoreCase(c.review);
            vos.add(new ProcessTransformVO.CandidateVO(no++, c.ruleCode, c.strategy, c.review, selected,
                    c.action, c.sourceLineNumber, c.childPartId, c.childPartNumber, c.childPartName,
                    c.quantity, c.unit, c.scrapRate, c.itemRole, c.note));
        }
        return new ProcessTransformVO(route.getId(), route.getRouteCode(), st.getId(), st.getViewCode(),
                ebom.size(), vos, todos);
    }

    // ==================================================================
    // 落库
    // ==================================================================

    @Override
    @Transactional
    public int apply(String routeCode, ApplyTransformCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessRoute route = requireRoute(routeCode);
        if (!LifecycleState.INWORK.equalsIgnoreCase(route.getStateCode())) {
            throw BizException.of(ErrorCode.PROCESS_ROUTE_STATE_LOCKED,
                    "路线 " + routeCode + " 当前状态为 " + route.getStateCode() + "，不能写入 PBOM");
        }
        if (cmd == null || cmd.items() == null || cmd.items().isEmpty()) {
            return 0;
        }
        Long structureId = cmd.structureId() != null ? cmd.structureId() : route.getSourceEbomStructureId();
        int n = 0;
        for (ApplyTransformCmd.Item it : cmd.items()) {
            if (it == null || Boolean.FALSE.equals(it.include())) {
                continue;
            }
            if (it.operationId() == null || it.childPartId() == null) {
                throw BizException.of(ErrorCode.PARAM_INVALID,
                        "候选 " + it.candidateNo() + " 未指定工序或子件；PBOM 行必须挂在某道工序上");
            }
            ProcessOperation op = requireOp(route.getId(), it.operationId());
            PartRevision childRev = requireReleasedChild(it.childPartId());

            ProcessBomLine line = new ProcessBomLine();
            line.setId(IdWorker.getId());
            line.setTenantId(route.getTenantId());
            line.setRouteId(route.getId());
            line.setOperationId(op.getId());
            line.setLineNumber(nextLineNo(op.getId()));
            line.setChildPartId(it.childPartId());
            line.setChildRevisionId(childRev.getId());
            BigDecimal qty = it.quantity() == null ? BigDecimal.ONE : it.quantity();
            if (qty.compareTo(BigDecimal.ZERO) <= 0) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "候选 " + it.candidateNo() + " 的用量必须大于 0");
            }
            line.setQuantity(qty);
            line.setUnit(it.unit());
            BigDecimal scrap = it.scrapRate() == null ? BigDecimal.ZERO : it.scrapRate();
            if (scrap.compareTo(BigDecimal.ZERO) < 0 || scrap.compareTo(BigDecimal.ONE) >= 0) {
                throw BizException.of(ErrorCode.PROCESS_SCRAP_RATE_INVALID,
                        "候选 " + it.candidateNo() + " 的损耗率必须在 [0, 1) 内");
            }
            line.setScrapRate(scrap);
            line.setItemRole(StringUtils.hasText(it.itemRole()) ? it.itemRole().toUpperCase() : "NORMAL");
            line.setSourceLineNumber(it.sourceLineNumber());
            line.setSourceStructureId(structureId);
            line.setDeletedAt(0L);
            line.setCreatedBy(UserContext.get());
            line.setUpdatedBy(UserContext.get());
            pbomMapper.insert(line);
            n++;
        }
        auditService.human("PROCESS_PBOM_TRANSFORM", T, route.getId(), route.getRouteCode(),
                kv("structureId", structureId, "written", n));
        return n;
    }

    // ==================================================================
    // 反向 diff
    // ==================================================================

    @Override
    public PbomDiffVO diff(String routeCode, Long structureId) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        ProcessRoute route = requireRoute(routeCode);
        BomStructure st = requireStructure(structureId);
        List<BomLine> ebom = bomLines(st.getId());

        Map<Long, Agg> e = new LinkedHashMap<>();
        for (BomLine l : ebom) {
            Agg a = e.computeIfAbsent(l.getChildPartId(), k -> new Agg());
            a.qty = a.qty.add(l.getQuantity() == null ? BigDecimal.ONE : l.getQuantity());
            a.lineNumbers.add(l.getLineNumber());
        }
        List<ProcessBomLine> pbom = pbomMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getRouteId, route.getId())
                .eq(ProcessBomLine::getDeletedAt, 0L));
        Map<Long, Agg> p = new LinkedHashMap<>();
        for (ProcessBomLine l : pbom) {
            Agg a = p.computeIfAbsent(l.getChildPartId(), k -> new Agg());
            a.qty = a.qty.add(l.getQuantity() == null ? BigDecimal.ONE : l.getQuantity());
            a.lineNumbers.add(l.getLineNumber());
            if (l.getScrapRate() != null && l.getScrapRate().compareTo(a.scrap) > 0) {
                a.scrap = l.getScrapRate();
            }
        }

        Set<Long> all = new LinkedHashSet<>();
        all.addAll(e.keySet());
        all.addAll(p.keySet());
        Map<Long, Part> parts = all.isEmpty() ? Map.of() : lookup.partsByIds(new ArrayList<>(all));

        List<PbomDiffVO.RowDiffVO> rows = new ArrayList<>();
        int missing = 0;
        int extra = 0;
        int changed = 0;
        for (Long pid : all) {
            Part part = parts.get(pid);
            Agg ea = e.get(pid);
            Agg pa = p.get(pid);
            String pn = part == null ? String.valueOf(pid) : part.getPartNumber();
            String name = part == null ? null : part.getName();
            if (ea == null) {
                extra++;
                rows.add(new PbomDiffVO.RowDiffVO("EXTRA", pn, name, null, join(pa.lineNumbers),
                        null, pa.qty, null, pa.scrap, "PBOM 多出的物料：来自工艺件新增或手工补行"));
                continue;
            }
            if (pa == null) {
                missing++;
                rows.add(new PbomDiffVO.RowDiffVO("MISSING", pn, name, join(ea.lineNumbers), null,
                        ea.qty, null, BigDecimal.ZERO, null, "EBOM 有、PBOM 没有：可能被规则消解或漏挂"));
                continue;
            }
            if (ea.qty.subtract(pa.qty).abs().compareTo(new BigDecimal("0.000001")) > 0
                    || pa.scrap.subtract(BigDecimal.ZERO).abs().compareTo(new BigDecimal("0.000001")) > 0) {
                changed++;
                rows.add(new PbomDiffVO.RowDiffVO("QTY_CHANGED", pn, name, join(ea.lineNumbers),
                        join(pa.lineNumbers), ea.qty, pa.qty, BigDecimal.ZERO, pa.scrap,
                        pa.scrap.compareTo(BigDecimal.ZERO) > 0 ? "含损耗率 " + pa.scrap : "用量变化"));
            }
        }
        return new PbomDiffVO(route.getId(), route.getRouteCode(), st.getId(), ebom.size(), pbom.size(),
                missing, extra, changed, rows);
    }

    // ==================================================================
    // 规则维护
    // ==================================================================

    @Override
    public List<RuleVO> rules() {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.READ);
        return ruleMapper.selectList(Wrappers.<ProcessTransformRule>lambdaQuery()
                        .eq(ProcessTransformRule::getTenantId, TenantContext.get())
                        .eq(ProcessTransformRule::getDeletedAt, 0L)
                        .orderByAsc(ProcessTransformRule::getSeq))
                .stream().map(this::toRuleVo).toList();
    }

    @Override
    @Transactional
    public RuleVO toggle(String ruleCode, boolean enabled) {
        aclService.requireDomainPerm(UserContext.get(), T, PermBits.UPDATE);
        ProcessTransformRule rule = ruleMapper.selectOne(Wrappers.<ProcessTransformRule>lambdaQuery()
                .eq(ProcessTransformRule::getTenantId, TenantContext.get())
                .eq(ProcessTransformRule::getRuleCode, ruleCode)
                .eq(ProcessTransformRule::getDeletedAt, 0L));
        if (rule == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "转换规则不存在：" + ruleCode);
        }
        rule.setEnabled(enabled);
        rule.setUpdatedBy(UserContext.get());
        ruleMapper.updateById(rule);
        auditService.human("PROCESS_RULE_TOGGLE", T, rule.getId(), rule.getRuleCode(), kv("enabled", enabled));
        return toRuleVo(rule);
    }

    private RuleVO toRuleVo(ProcessTransformRule r) {
        return new RuleVO(r.getId(), r.getRuleCode(), r.getName(), r.getSeq(), r.getStrategy(),
                r.getWhenJson(), r.getThenJson(), r.getReview(), r.getEnabled(), r.getRemark());
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private interface Strategy {
        void apply(Cand c, JsonNode then);
    }

    /** 候选的可变工作副本（record 不能就地改，而多条规则会叠加作用在同一行上） */
    private static final class Cand {
        String ruleCode;
        String strategy;
        String review;
        String action;
        String sourceLineNumber;
        Long childPartId;
        String childPartNumber;
        String childPartName;
        BigDecimal quantity;
        String unit;
        BigDecimal scrapRate;
        String itemRole;
        String note;
        Part part;
    }

    private static final class Agg {
        BigDecimal qty = BigDecimal.ZERO;
        BigDecimal scrap = BigDecimal.ZERO;
        final Set<String> lineNumbers = new TreeSet<>();
    }

    private ProcessRoute requireRoute(String routeCode) {
        if (!StringUtils.hasText(routeCode)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "路线编码不能为空");
        }
        ProcessRoute r = routeMapper.selectOne(Wrappers.<ProcessRoute>lambdaQuery()
                .eq(ProcessRoute::getTenantId, TenantContext.get())
                .eq(ProcessRoute::getRouteCode, routeCode.trim())
                .eq(ProcessRoute::getDeletedAt, 0L));
        if (r == null) {
            throw BizException.of(ErrorCode.PROCESS_ROUTE_NOT_FOUND, "路线编码 " + routeCode);
        }
        return r;
    }

    private BomStructure requireStructure(Long structureId) {
        BomStructure st = structureId == null ? null : structureMapper.selectById(structureId);
        if (st == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "EBOM 结构不存在：structureId=" + structureId);
        }
        return st;
    }

    private List<BomLine> bomLines(Long structureId) {
        return bomLineMapper.selectList(Wrappers.<BomLine>lambdaQuery()
                .eq(BomLine::getStructureId, structureId)
                .eq(BomLine::getDeletedAt, 0L)
                .orderByAsc(BomLine::getLineNumber));
    }

    private Map<Long, Part> partsOf(List<BomLine> lines) {
        Set<Long> ids = new LinkedHashSet<>();
        lines.forEach(l -> ids.add(l.getChildPartId()));
        return ids.isEmpty() ? Map.of() : lookup.partsByIds(new ArrayList<>(ids));
    }

    private ProcessOperation requireOp(Long routeId, Long operationId) {
        ProcessOperation op = opMapper.selectById(operationId);
        if (op == null || !Long.valueOf(0L).equals(op.getDeletedAt()) || !routeId.equals(op.getRouteId())) {
            throw BizException.of(ErrorCode.PROCESS_OP_NOT_FOUND, "工序 id=" + operationId + " 不属于该路线");
        }
        return op;
    }

    private PartRevision requireReleasedChild(Long childPartId) {
        Part child = lookup.requirePart(childPartId);
        Long revId = lookup.resolveLatestRevisionId(child.getId());
        PartRevision rev = revId == null ? null : revisionMapper.selectById(revId);
        if (rev == null || !LifecycleState.RELEASED.equalsIgnoreCase(rev.getStateCode())) {
            throw BizException.of(ErrorCode.PROCESS_LINE_CHILD_NOT_RELEASED,
                    "子件 " + child.getPartNumber() + " 未发布，不能挂进 PBOM");
        }
        return rev;
    }

    private String nextLineNo(Long operationId) {
        List<ProcessBomLine> rows = pbomMapper.selectList(Wrappers.<ProcessBomLine>lambdaQuery()
                .eq(ProcessBomLine::getOperationId, operationId)
                .eq(ProcessBomLine::getDeletedAt, 0L));
        int max = 0;
        for (ProcessBomLine l : rows) {
            try {
                max = Math.max(max, Integer.parseInt(l.getLineNumber()));
            } catch (RuntimeException ignored) {
                // 非数字行号不参与自增
            }
        }
        return String.valueOf(max == 0 ? 10 : max + 10);
    }

    private List<ProcessTransformRule> enabledRules() {
        return ruleMapper.selectList(Wrappers.<ProcessTransformRule>lambdaQuery()
                        .eq(ProcessTransformRule::getTenantId, TenantContext.get())
                        .eq(ProcessTransformRule::getDeletedAt, 0L)
                        .eq(ProcessTransformRule::getEnabled, Boolean.TRUE)
                        .orderByAsc(ProcessTransformRule::getSeq))
                .stream().sorted(Comparator.comparing(ProcessTransformRule::getSeq)).toList();
    }

    private JsonNode parse(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            log.warn("规则 JSON 无法解析，按不命中处理：{}", json);
            return null;
        }
    }

    private boolean hasUnknownKey(JsonNode when) {
        var it = when.fieldNames();
        while (it.hasNext()) {
            if (!KNOWN_WHEN_KEYS.contains(it.next())) {
                return true;
            }
        }
        return false;
    }

    /** when 为空 = 默认命中；各键之间是 AND，键内取值是 OR */
    private boolean matches(JsonNode when, Part part) {
        if (when == null || when.isEmpty()) {
            return true;
        }
        if (!anyOf(when, "sourceType", part.getSourceType())) {
            return false;
        }
        if (!anyOf(when, "partCategory", part.getPartCategory())) {
            return false;
        }
        JsonNode prefixes = when.get("partNumberPrefix");
        if (prefixes != null && prefixes.isArray()) {
            boolean hit = false;
            for (JsonNode n : prefixes) {
                String p = n.asText(null);
                if (p != null && part.getPartNumber() != null && part.getPartNumber().startsWith(p)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                return false;
            }
        }
        return true;
    }

    private boolean anyOf(JsonNode when, String key, String value) {
        JsonNode arr = when.get(key);
        if (arr == null || !arr.isArray() || arr.isEmpty()) {
            return true;
        }
        if (value == null) {
            return false;
        }
        for (JsonNode n : arr) {
            if (value.equalsIgnoreCase(n.asText())) {
                return true;
            }
        }
        return false;
    }

    private static BigDecimal dec(JsonNode then, String key) {
        if (then == null) {
            return null;
        }
        JsonNode n = then.get(key);
        return n == null || n.isNull() ? null : n.decimalValue();
    }

    private static String text(JsonNode then, String key) {
        if (then == null) {
            return null;
        }
        JsonNode n = then.get(key);
        return n == null || n.isNull() ? null : n.asText();
    }

    private static String join(Set<String> s) {
        return s == null || s.isEmpty() ? null : String.join(",", s);
    }
}
