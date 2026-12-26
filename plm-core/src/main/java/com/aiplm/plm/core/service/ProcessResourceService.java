package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.ProcessOpResource;
import com.aiplm.plm.core.domain.ProcessOperation;
import com.aiplm.plm.core.domain.ProcessQuotaFormula;
import com.aiplm.plm.core.domain.ProcessResource;
import com.aiplm.plm.core.domain.ProcessRoute;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.mapper.ProcessOpResourceMapper;
import com.aiplm.plm.core.mapper.ProcessOperationMapper;
import com.aiplm.plm.core.mapper.ProcessQuotaFormulaMapper;
import com.aiplm.plm.core.mapper.ProcessResourceMapper;
import com.aiplm.plm.core.mapper.ProcessRouteMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.util.Expr;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Equipment, fixtures, tools and gauges: the register, which operation needs which of them, whether they
 * are available, and formulas for the material an operation consumes.
 */
@Service
@RequiredArgsConstructor
public class ProcessResourceService {

    static final Set<String> TYPES = Set.of("EQUIPMENT", "FIXTURE", "CUTTER", "GAUGE", "MOLD");
    private static final Set<String> STATES = Set.of("AVAILABLE", "MAINTENANCE", "DISABLED");
    private static final String CODE = "[A-Za-z0-9][A-Za-z0-9_\\-.]{0,63}";

    private final ProcessResourceMapper mapper;
    private final ProcessOpResourceMapper linkMapper;
    private final ProcessQuotaFormulaMapper formulaMapper;
    private final ProcessRouteMapper routeMapper;
    private final ProcessOperationMapper operationMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper json;

    /** @param problem why it cannot be used today, or null; {@code usedBy} counts operations that need it */
    public record ResourceVO(Long id, String resourceCode, String name, String resourceType, String spec,
                             String workCenterCode, int quantity, String stateCode, LocalDate calibrationDue,
                             String remark, String problem, int usedBy) {
    }

    public record ResourceCmd(String resourceCode, String name, String resourceType, String spec, String workCenterCode,
                              Integer quantity, String stateCode, LocalDate calibrationDue, String remark) {
    }

    /** One resource of one operation. {@code problem} also covers "needs more pieces than there are". */
    public record OpResourceVO(Long id, Long operationId, String opNo, String opName, Long resourceId,
                               String resourceCode, String name, String resourceType, String spec, int quantity,
                               int onHand, String remark, String problem) {
    }

    public record UsageVO(String routeCode, String routeName, String routeState, String opNo, String opName, int quantity) {
    }

    public record Param(String code, String label, String unit, BigDecimal defaultValue) {
    }

    public record FormulaVO(Long id, String formulaCode, String name, List<Param> params, String grossExpr,
                            String netExpr, String remark, boolean enabled) {
    }

    /** @param utilisation net weight as a share of the blank, 0 to 1; null without a net weight */
    public record QuotaResult(BigDecimal gross, BigDecimal net, BigDecimal utilisation) {
    }

    // ------------------------------------------------------------------ register

    public PageResult<ResourceVO> page(String keyword, String type, String state, boolean problemOnly, int current, int size) {
        read();
        LambdaQueryWrapper<ProcessResource> w = Wrappers.<ProcessResource>lambdaQuery()
                .eq(ProcessResource::getTenantId, TenantContext.get()).eq(ProcessResource::getDeletedAt, 0L)
                .eq(StringUtils.hasText(type), ProcessResource::getResourceType, type)
                .eq(StringUtils.hasText(state), ProcessResource::getStateCode, state);
        if (problemOnly) {
            w.and(x -> x.ne(ProcessResource::getStateCode, "AVAILABLE").or().lt(ProcessResource::getCalibrationDue, LocalDate.now()));
        }
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(ProcessResource::getResourceCode, k).or().like(ProcessResource::getName, k)
                    .or().like(ProcessResource::getSpec, k));
        }
        Page<ProcessResource> p = mapper.selectPage(Page.of(current, size), w.orderByAsc(ProcessResource::getResourceCode));
        Map<Long, Integer> used = new HashMap<>();
        if (!p.getRecords().isEmpty()) {
            linkMapper.selectList(links().select(ProcessOpResource::getResourceId)
                            .in(ProcessOpResource::getResourceId, p.getRecords().stream().map(ProcessResource::getId).toList()))
                    .forEach(l -> used.merge(l.getResourceId(), 1, Integer::sum));
        }
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(),
                p.getRecords().stream().map(r -> toVO(r, used.getOrDefault(r.getId(), 0))).toList());
    }

    @Transactional(rollbackFor = Exception.class)
    public ResourceVO save(Long id, ResourceCmd c) {
        write();
        ProcessResource r = id == null ? new ProcessResource() : Records.require(mapper, id, "工艺资源");
        String code = Records.text(c.resourceCode(), "资源编码", 64, true);
        if (!code.matches(CODE)) {
            throw Records.bad("资源编码只能包含字母、数字、下划线、横线和点");
        }
        r.setResourceCode(code);
        r.setName(Records.text(c.name(), "资源名称", 200, true));
        r.setResourceType(Records.oneOf(c.resourceType(), TYPES, "资源类型"));
        r.setSpec(Records.text(c.spec(), "规格", 200, false));
        r.setWorkCenterCode(Records.text(c.workCenterCode(), "工作中心", 64, false));
        r.setQuantity(c.quantity() == null ? 1 : c.quantity());
        if (r.getQuantity() < 0) {
            throw Records.bad("数量不能是负数");
        }
        r.setStateCode(c.stateCode() == null ? "AVAILABLE" : Records.oneOf(c.stateCode(), STATES, "资源状态"));
        r.setCalibrationDue(c.calibrationDue());
        r.setRemark(Records.text(c.remark(), "备注", 500, false));
        String dup = "资源编码 " + code + " 已存在";
        try (var scope = auditService.scope()) {
            if (id == null) {
                Records.insert(mapper, r, dup);
            } else {
                Records.update(mapper, r, dup);
            }
            auditService.human(id == null ? "RESOURCE_CREATE" : "RESOURCE_UPDATE", AclTargets.PROCESS, r.getId(), code,
                    kv("name", r.getName(), "state", r.getStateCode()));
        }
        return toVO(r, 0);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PROCESS, PermBits.DELETE);
        ProcessResource r = Records.require(mapper, id, "工艺资源");
        long used = linkMapper.selectCount(links().eq(ProcessOpResource::getResourceId, id));
        if (used > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "还有 " + used + " 道工序在用这个资源，不能删除；不再使用请改为「停用」");
        }
        try (var scope = auditService.scope()) {
            Records.delete(mapper, id);
            auditService.human("RESOURCE_DELETE", AclTargets.PROCESS, id, r.getResourceCode(), null);
        }
    }

    /** Operations that need the resource, for judging what an outage would hit. */
    public List<UsageVO> usage(Long id) {
        read();
        Records.require(mapper, id, "工艺资源");
        List<UsageVO> out = new ArrayList<>();
        for (ProcessOpResource l : linkMapper.selectList(links().eq(ProcessOpResource::getResourceId, id).last("LIMIT 200"))) {
            ProcessRoute route = routeMapper.selectById(l.getRouteId());
            ProcessOperation op = operationMapper.selectById(l.getOperationId());
            if (route != null && op != null) {
                out.add(new UsageVO(route.getRouteCode(), route.getRouteName(), route.getStateCode(), op.getOpNo(),
                        op.getOpName(), l.getQuantity()));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ resources of a route

    /** All resources of a route with what is wrong with them today: the availability check. */
    public List<OpResourceVO> ofRoute(Long routeId) {
        read();
        requireRoute(routeId);
        Map<Long, ProcessOperation> ops = new LinkedHashMap<>();
        operationMapper.selectList(Wrappers.<ProcessOperation>lambdaQuery().eq(ProcessOperation::getRouteId, routeId)
                        .eq(ProcessOperation::getDeletedAt, 0L).orderByAsc(ProcessOperation::getOpNo))
                .forEach(o -> ops.put(o.getId(), o));
        List<ProcessOpResource> list = linkMapper.selectList(links().eq(ProcessOpResource::getRouteId, routeId)
                .orderByAsc(ProcessOpResource::getId));
        Map<Long, ProcessResource> res = new HashMap<>();
        if (!list.isEmpty()) {
            mapper.selectBatchIds(list.stream().map(ProcessOpResource::getResourceId).distinct().toList())
                    .forEach(r -> res.put(r.getId(), r));
        }
        List<OpResourceVO> out = new ArrayList<>();
        for (ProcessOperation o : ops.values()) {
            for (ProcessOpResource l : list) {
                ProcessResource r = res.get(l.getResourceId());
                if (!l.getOperationId().equals(o.getId()) || r == null) {
                    continue;
                }
                String problem = problem(r);
                if (problem == null && l.getQuantity() > r.getQuantity()) {
                    problem = "需要 " + l.getQuantity() + " 件，只有 " + r.getQuantity() + " 件";
                }
                out.add(new OpResourceVO(l.getId(), o.getId(), o.getOpNo(), o.getOpName(), r.getId(), r.getResourceCode(),
                        r.getName(), r.getResourceType(), r.getSpec(), l.getQuantity(), r.getQuantity(), l.getRemark(), problem));
            }
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public List<OpResourceVO> bind(Long operationId, Long resourceId, Integer quantity, String remark) {
        write();
        ProcessOperation op = operationMapper.selectById(operationId);
        if (op == null || !Objects.equals(op.getTenantId(), TenantContext.get()) || !Objects.equals(op.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "工序不存在：" + operationId);
        }
        ProcessRoute route = requireEditable(op.getRouteId());
        ProcessResource r = Records.require(mapper, resourceId, "工艺资源");
        if ("DISABLED".equals(r.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "资源 " + r.getResourceCode() + " 已停用，不能再绑定");
        }
        ProcessOpResource l = new ProcessOpResource();
        l.setRouteId(route.getId());
        l.setOperationId(operationId);
        l.setResourceId(resourceId);
        l.setQuantity(quantity == null ? 1 : quantity);
        l.setRemark(Records.text(remark, "备注", 500, false));
        if (l.getQuantity() < 1) {
            throw Records.bad("数量至少为 1");
        }
        try (var scope = auditService.scope()) {
            Records.insert(linkMapper, l, "这道工序已经绑定了 " + r.getResourceCode());
            auditService.human("RESOURCE_BIND", AclTargets.PROCESS, route.getId(), route.getRouteCode(),
                    kv("opNo", op.getOpNo(), "resource", r.getResourceCode(), "quantity", l.getQuantity()));
        }
        return ofRoute(route.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public List<OpResourceVO> unbind(Long linkId) {
        write();
        ProcessOpResource l = Records.require(linkMapper, linkId, "资源绑定");
        ProcessRoute route = requireEditable(l.getRouteId());
        try (var scope = auditService.scope()) {
            Records.delete(linkMapper, linkId);
            auditService.human("RESOURCE_UNBIND", AclTargets.PROCESS, route.getId(), route.getRouteCode(), kv("resourceId", l.getResourceId()));
        }
        return ofRoute(route.getId());
    }

    // ------------------------------------------------------------------ material quota

    public List<FormulaVO> formulas() {
        read();
        return formulaMapper.selectList(Wrappers.<ProcessQuotaFormula>lambdaQuery()
                        .eq(ProcessQuotaFormula::getTenantId, TenantContext.get()).eq(ProcessQuotaFormula::getDeletedAt, 0L)
                        .orderByAsc(ProcessQuotaFormula::getId))
                .stream().map(this::toVO).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public FormulaVO saveFormula(Long id, FormulaVO c) {
        write();
        ProcessQuotaFormula f = id == null ? new ProcessQuotaFormula() : Records.require(formulaMapper, id, "定额公式");
        f.setFormulaCode(Records.text(c.formulaCode(), "公式编码", 64, true));
        f.setName(Records.text(c.name(), "公式名称", 100, true));
        Map<String, Object> sample = new HashMap<>();
        if (c.params() == null || c.params().isEmpty() || c.params().size() > 20) {
            throw Records.bad("公式需要 1 到 20 个参数");
        }
        for (Param p : c.params()) {
            if (p.code() == null || !p.code().matches("[A-Za-z_][A-Za-z0-9_]{0,29}") || Set.of("PI", "true", "false").contains(p.code())) {
                throw Records.bad("参数代号只能是字母、数字和下划线，且不能是 PI：" + p.code());
            }
            if (sample.put(p.code(), 1.0) != null) {
                throw Records.bad("参数代号重复：" + p.code());
            }
        }
        f.setGrossExpr(checked(c.grossExpr(), "毛重公式", sample.keySet(), true));
        f.setNetExpr(checked(c.netExpr(), "净重公式", sample.keySet(), false));
        f.setRemark(Records.text(c.remark(), "备注", 500, false));
        f.setEnabled(c.enabled());
        try {
            List<Map<String, Object>> params = new ArrayList<>();
            for (Param p : c.params()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("code", p.code());
                m.put("label", p.label());
                m.put("unit", p.unit());
                m.put("default", p.defaultValue());
                params.add(m);
            }
            f.setParamsJson(json.writeValueAsString(params));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        try (var scope = auditService.scope()) {
            String dup = "公式编码 " + f.getFormulaCode() + " 已存在";
            if (id == null) {
                Records.insert(formulaMapper, f, dup);
            } else {
                Records.update(formulaMapper, f, dup);
            }
            auditService.human("QUOTA_FORMULA_SAVE", AclTargets.PROCESS, f.getId(), f.getFormulaCode(), kv("gross", f.getGrossExpr()));
        }
        return toVO(f);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteFormula(Long id) {
        write();
        ProcessQuotaFormula f = Records.require(formulaMapper, id, "定额公式");
        try (var scope = auditService.scope()) {
            Records.delete(formulaMapper, id);
            auditService.human("QUOTA_FORMULA_DELETE", AclTargets.PROCESS, id, f.getFormulaCode(), null);
        }
    }

    /** Evaluates a formula. Parameters that are not given take their default. */
    public QuotaResult calculate(Long formulaId, Map<String, BigDecimal> values) {
        read();
        FormulaVO f = toVO(Records.require(formulaMapper, formulaId, "定额公式"));
        Map<String, Object> vars = new HashMap<>();
        for (Param p : f.params()) {
            BigDecimal v = values.getOrDefault(p.code(), p.defaultValue());
            if (v == null) {
                throw Records.bad("请填写「" + p.label() + "」");
            }
            vars.put(p.code(), v);
        }
        try {
            BigDecimal gross = round(Expr.parse(f.grossExpr()).number(vars));
            BigDecimal net = f.netExpr() == null ? null : round(Expr.parse(f.netExpr()).number(vars));
            if (gross.signum() <= 0) {
                throw Records.bad("算出的毛重不是正数（" + gross.toPlainString() + "），请检查参数");
            }
            if (net != null && net.signum() <= 0) {
                net = null;
            }
            if (net != null && net.compareTo(gross) > 0) {
                throw Records.bad("零件净重 " + net.toPlainString() + " kg 大于毛坯 " + gross.toPlainString() + " kg，请检查参数");
            }
            return new QuotaResult(gross, net, net == null ? null : net.divide(gross, 4, RoundingMode.HALF_UP));
        } catch (Expr.ExprException e) {
            throw Records.bad("公式算不出结果：" + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String checked(String expr, String label, Set<String> params, boolean required) {
        String s = Records.text(expr, label, 500, required);
        if (s == null) {
            return null;
        }
        try {
            Set<String> unknown = new HashSet<>(Expr.parse(s).variables());
            unknown.removeAll(params);
            if (!unknown.isEmpty()) {
                throw Records.bad(label + "用到了没有定义的参数：" + String.join("、", unknown));
            }
            return s;
        } catch (Expr.ExprException e) {
            throw Records.bad(label + "写法有误：" + e.getMessage());
        }
    }

    private static BigDecimal round(double v) {
        return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP);
    }

    /** Why the resource cannot be used today, or null. */
    static String problem(ProcessResource r) {
        if ("MAINTENANCE".equals(r.getStateCode())) {
            return "维修中";
        }
        if ("DISABLED".equals(r.getStateCode())) {
            return "已停用";
        }
        if (r.getCalibrationDue() != null && r.getCalibrationDue().isBefore(LocalDate.now())) {
            return "检定已于 " + r.getCalibrationDue() + " 到期";
        }
        return r.getQuantity() == 0 ? "没有在库" : null;
    }

    private ProcessRoute requireRoute(Long id) {
        ProcessRoute r = id == null ? null : routeMapper.selectById(id);
        if (r == null || !Objects.equals(r.getTenantId(), TenantContext.get()) || !Objects.equals(r.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "工艺路线不存在：" + id);
        }
        return r;
    }

    /** Resources belong to the content of a route, so a released route is as fixed here as in its editor. */
    private ProcessRoute requireEditable(Long routeId) {
        ProcessRoute r = requireRoute(routeId);
        if (!LifecycleState.INWORK.equalsIgnoreCase(r.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "工艺路线 " + r.getRouteCode() + " 不是「工作中」，不能改资源");
        }
        return r;
    }

    /** Links whose operation and route still exist; deleting those does not touch the links. */
    private static LambdaQueryWrapper<ProcessOpResource> links() {
        return Wrappers.<ProcessOpResource>lambdaQuery().eq(ProcessOpResource::getTenantId, TenantContext.get())
                .eq(ProcessOpResource::getDeletedAt, 0L)
                .exists("SELECT 1 FROM process_operation o JOIN process_route r ON r.id = o.route_id"
                        + " WHERE o.id = operation_id AND o.deleted_at = 0 AND r.deleted_at = 0");
    }

    private void read() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PROCESS, PermBits.READ);
    }

    private void write() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PROCESS, PermBits.UPDATE);
    }

    private static ResourceVO toVO(ProcessResource r, int usedBy) {
        return new ResourceVO(r.getId(), r.getResourceCode(), r.getName(), r.getResourceType(), r.getSpec(),
                r.getWorkCenterCode(), r.getQuantity(), r.getStateCode(), r.getCalibrationDue(), r.getRemark(), problem(r), usedBy);
    }

    private FormulaVO toVO(ProcessQuotaFormula f) {
        List<Param> params = new ArrayList<>();
        try {
            json.readTree(f.getParamsJson()).forEach(n -> params.add(new Param(n.path("code").asText(), n.path("label").asText(),
                    n.path("unit").asText(""), n.hasNonNull("default") ? n.get("default").decimalValue() : null)));
        } catch (JsonProcessingException e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "定额公式 " + f.getFormulaCode() + " 的参数已损坏");
        }
        return new FormulaVO(f.getId(), f.getFormulaCode(), f.getName(), params, f.getGrossExpr(), f.getNetExpr(),
                f.getRemark(), Boolean.TRUE.equals(f.getEnabled()));
    }
}
