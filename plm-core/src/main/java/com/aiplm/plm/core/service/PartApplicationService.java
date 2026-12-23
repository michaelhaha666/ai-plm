package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.MdClassification;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.MdTypePolicy;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartApplication;
import com.aiplm.plm.core.domain.PartApplicationItem;
import com.aiplm.plm.core.dto.CreatePartCmd;
import com.aiplm.plm.core.mapper.MdClassificationMapper;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.MdTypePolicyMapper;
import com.aiplm.plm.core.mapper.PartApplicationItemMapper;
import com.aiplm.plm.core.mapper.PartApplicationMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Requests for new parts. Someone who may not create parts describes what is needed; a person with the
 * right to create and release parts decides. Approval creates the parts in the same transaction.
 *
 * <pre>DRAFT → SUBMITTED → APPROVED | REJECTED (→ edit → SUBMITTED)     DRAFT, SUBMITTED, REJECTED → CANCELLED</pre>
 */
@Service
@RequiredArgsConstructor
public class PartApplicationService implements TodoSource {

    private static final String DRAFT = "DRAFT";
    private static final String SUBMITTED = "SUBMITTED";
    private static final String APPROVED = "APPROVED";
    private static final String REJECTED = "REJECTED";
    private static final String CANCELLED = "CANCELLED";
    private static final String ADVANCE = "ADVANCE";
    private static final Set<String> EDITABLE = Set.of(DRAFT, REJECTED);
    private static final Set<String> SOURCES = Set.of("MAKE", "BUY", "PHANTOM");
    private static final long APPROVE = PermBits.CREATE | PermBits.CHANGE_STATE;
    private static final int MAX_ITEMS = 100;

    private final PartApplicationMapper mapper;
    private final PartApplicationItemMapper itemMapper;
    private final PartMapper partMapper;
    private final MdTypeDefinitionMapper typeMapper;
    private final MdTypePolicyMapper policyMapper;
    private final MdClassificationMapper classMapper;
    private final PartService partService;
    private final DupRuleService dupRules;
    private final NumberGeneratorService numbers;
    private final DirectoryService directory;
    private final CapabilityService capabilities;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper json;

    public record ItemCmd(String name, Long typeId, Long classificationId, String unit, String sourceType,
                          String description, Map<String, Object> attributes) {
    }

    public record SaveCmd(String appType, String title, String reason, LocalDate needDate, Long projectId,
                          List<ItemCmd> items) {
    }

    public record AppVO(Long id, String appNo, String appType, String title, String reason, LocalDate needDate,
                        Long projectId, String stateCode, Long applicantId, String applicantName,
                        LocalDateTime createdAt, LocalDateTime submittedAt, String decidedByName,
                        LocalDateTime decidedAt, String decisionComment, int itemCount) {
    }

    public record ItemVO(Long id, int lineNo, String name, Long typeId, String typeName, Long classificationId,
                         String className, String unit, String sourceType, String description,
                         Map<String, Object> attributes, Long partId, String partNumber, DupRuleService.Result duplicates) {
    }

    /** @param actions what the current user may do now: EDIT, SUBMIT, CANCEL, APPROVE, REJECT */
    public record DetailVO(AppVO header, List<ItemVO> items, List<String> actions) {
    }

    /** @param scope MINE = my own, TODO = waiting for a decision that I may take, ALL */
    public PageResult<AppVO> page(String scope, String state, String keyword, int current, int size) {
        long me = UserContext.get();
        boolean approver = canApprove(me);
        LambdaQueryWrapper<PartApplication> w = alive();
        if ("TODO".equals(scope)) {
            if (!approver) {
                return PageResult.empty(current, size);
            }
            w.eq(PartApplication::getStateCode, SUBMITTED).ne(PartApplication::getCreatedBy, me);
        } else if (!"ALL".equals(scope) || !approver) {
            w.eq(PartApplication::getCreatedBy, me);
        }
        w.eq(StringUtils.hasText(state), PartApplication::getStateCode, state);
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(PartApplication::getAppNo, k).or().like(PartApplication::getTitle, k));
        }
        Page<PartApplication> p = mapper.selectPage(Page.of(current, size), w.orderByDesc(PartApplication::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), toVOs(p.getRecords()));
    }

    public DetailVO detail(Long id) {
        long me = UserContext.get();
        PartApplication a = load(id);
        if (!Objects.equals(a.getCreatedBy(), me) && !canApprove(me)) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有申请人和有权审批的人能查看这张申请单");
        }
        return detailOf(a);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO save(Long id, SaveCmd c) {
        capabilities.requireEffective("MD_PART_APPLICATION");
        long me = UserContext.get();
        aclService.requireDomainPerm(me, AclTargets.PART, PermBits.READ);
        PartApplication a = id == null ? new PartApplication() : requireMine(id, EDITABLE, "修改");
        validate(c);
        a.setAppType(c.appType());
        a.setTitle(c.title().trim());
        a.setReason(c.reason());
        a.setNeedDate(c.needDate());
        a.setProjectId(c.projectId());
        a.setUpdatedBy(me);
        try (var scope = auditService.scope()) {
            if (id == null) {
                a.setTenantId(TenantContext.get());
                a.setAppNo(numbers.generate("PART_APPLICATION_NO"));
                a.setStateCode(DRAFT);
                a.setDeletedAt(0L);
                a.setCreatedBy(me);
                mapper.insert(a);
            } else {
                int n = mapper.update(null, Wrappers.<PartApplication>lambdaUpdate()
                        .set(PartApplication::getAppType, a.getAppType()).set(PartApplication::getTitle, a.getTitle())
                        .set(PartApplication::getReason, a.getReason()).set(PartApplication::getNeedDate, a.getNeedDate())
                        .set(PartApplication::getProjectId, a.getProjectId()).set(PartApplication::getUpdatedBy, me)
                        .eq(PartApplication::getId, id).in(PartApplication::getStateCode, EDITABLE));
                guard(n);
                itemMapper.delete(Wrappers.<PartApplicationItem>lambdaQuery().eq(PartApplicationItem::getApplicationId, id));
            }
            int line = 0;
            for (ItemCmd i : c.items()) {
                PartApplicationItem it = new PartApplicationItem();
                it.setTenantId(TenantContext.get());
                it.setApplicationId(a.getId());
                it.setLineNo(++line * 10);
                it.setName(i.name().trim());
                it.setTypeId(i.typeId());
                it.setClassificationId(i.classificationId());
                it.setUnit(i.unit());
                it.setSourceType(StringUtils.hasText(i.sourceType()) ? i.sourceType() : "BUY");
                it.setDescription(i.description());
                it.setAttributesJson(write(i.attributes()));
                itemMapper.insert(it);
            }
            auditService.human(id == null ? "PART_APP_CREATE" : "PART_APP_UPDATE", AclTargets.PART, a.getId(), a.getAppNo(),
                    kv("title", a.getTitle(), "items", c.items().size()));
        }
        return detailOf(load(a.getId()));
    }

    /** Hands the request in. Duplicates under a blocking rule are refused here, not only at approval. */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO submit(Long id) {
        PartApplication a = requireMine(id, EDITABLE, "提交");
        for (PartApplicationItem i : items(id)) {
            dupRules.enforce(candidate(i));
        }
        move(a, EDITABLE, SUBMITTED, w -> w.set(PartApplication::getSubmittedAt, LocalDateTime.now())
                .set(PartApplication::getDecidedBy, null).set(PartApplication::getDecidedAt, null)
                .set(PartApplication::getDecisionComment, null), "PART_APP_SUBMIT", null);
        return detailOf(load(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO cancel(Long id) {
        Set<String> from = Set.of(DRAFT, SUBMITTED, REJECTED);
        PartApplication a = requireMine(id, from, "取消");
        move(a, from, CANCELLED, w -> { }, "PART_APP_CANCEL", null);
        return detailOf(load(id));
    }

    /** Approves and creates all requested parts, or none of them if one cannot be created. */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO approve(Long id, String comment) {
        PartApplication a = requireDecidable(id);
        long me = UserContext.get();
        // The state changes first: it locks the row, so a second approval cannot create the parts again.
        move(a, Set.of(SUBMITTED), APPROVED, w -> w.set(PartApplication::getDecidedBy, me)
                .set(PartApplication::getDecidedAt, LocalDateTime.now())
                .set(PartApplication::getDecisionComment, comment), "PART_APP_APPROVE", comment);
        for (PartApplicationItem i : items(id)) {
            try {
                Long partId = partService.create(new CreatePartCmd(i.getName(), i.getTypeId(), i.getClassificationId(),
                        i.getUnit(), i.getSourceType(), null, null, null, i.getDescription(), read(i.getAttributesJson())))
                        .header().id();
                itemMapper.update(null, Wrappers.<PartApplicationItem>lambdaUpdate()
                        .set(PartApplicationItem::getPartId, partId).eq(PartApplicationItem::getId, i.getId()));
            } catch (BizException e) {
                throw new BizException(e.getCode(), "第 " + i.getLineNo() + " 行「" + i.getName() + "」建不出物料："
                        + e.getMessage());
            }
        }
        return detailOf(load(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO reject(Long id, String comment) {
        PartApplication a = requireDecidable(id);
        if (!StringUtils.hasText(comment)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "驳回必须写明原因，申请人要据此修改");
        }
        long me = UserContext.get();
        move(a, Set.of(SUBMITTED), REJECTED, w -> w.set(PartApplication::getDecidedBy, me)
                .set(PartApplication::getDecidedAt, LocalDateTime.now())
                .set(PartApplication::getDecisionComment, comment.trim()), "PART_APP_REJECT", comment.trim());
        return detailOf(load(id));
    }

    // ------------------------------------------------------------------ helpers

    private void validate(SaveCmd c) {
        if (!"BASIC".equals(c.appType()) && !ADVANCE.equals(c.appType())) {
            throw bad("申请类型只能是 基础物料 / 提前物料");
        }
        if (!StringUtils.hasText(c.title()) || c.title().trim().length() > 200) {
            throw bad("标题必填，最多 200 字");
        }
        if (ADVANCE.equals(c.appType()) && c.needDate() == null) {
            throw bad("提前物料申请必须填写需求日期");
        }
        if (c.items() == null || c.items().isEmpty() || c.items().size() > MAX_ITEMS) {
            throw bad("一张申请单至少 1 行、最多 " + MAX_ITEMS + " 行");
        }
        int n = 0;
        for (ItemCmd i : c.items()) {
            n++;
            if (!StringUtils.hasText(i.name()) || i.name().trim().length() > 200) {
                throw bad("第 " + n + " 行的物料名称必填，最多 200 字");
            }
            MdTypeDefinition t = i.typeId() == null ? null : typeMapper.selectById(i.typeId());
            if (t == null || !Objects.equals(t.getTenantId(), TenantContext.get()) || !Objects.equals(t.getDeletedAt(), 0L)) {
                throw bad("第 " + n + " 行没有选择物料类型");
            }
            // Otherwise the approver would be the first to learn that no part can be created from this line
            if (policyMapper.selectCount(Wrappers.<MdTypePolicy>lambdaQuery().eq(MdTypePolicy::getTenantId, t.getTenantId())
                    .eq(MdTypePolicy::getTypeId, t.getId())) == 0) {
                throw bad("第 " + n + " 行的类型「" + t.getName() + "」只是一个大类，不能直接建物料，请选具体类型");
            }
            if (StringUtils.hasText(i.sourceType()) && !SOURCES.contains(i.sourceType())) {
                throw bad("第 " + n + " 行的来源不合法：" + i.sourceType());
            }
        }
    }

    private boolean canApprove(long user) {
        return aclService.can(user, AclTargets.PART, 0L, APPROVE);
    }

    private PartApplication requireDecidable(Long id) {
        capabilities.requireEffective("MD_PART_APPLICATION");
        long me = UserContext.get();
        aclService.requireDomainPerm(me, AclTargets.PART, APPROVE);
        PartApplication a = load(id);
        if (!SUBMITTED.equals(a.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "申请单当前不在待审批状态");
        }
        if (Objects.equals(a.getCreatedBy(), me)) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "不能审批自己提交的申请单");
        }
        return a;
    }

    private PartApplication requireMine(Long id, Set<String> states, String action) {
        PartApplication a = load(id);
        if (!Objects.equals(a.getCreatedBy(), UserContext.get())) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有申请人能" + action + "这张申请单");
        }
        if (!states.contains(a.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "申请单当前状态不能" + action);
        }
        return a;
    }

    private void move(PartApplication a, Set<String> from, String to,
                      java.util.function.Consumer<com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<PartApplication>> more,
                      String action, String comment) {
        var w = Wrappers.<PartApplication>lambdaUpdate().set(PartApplication::getStateCode, to)
                .set(PartApplication::getUpdatedBy, UserContext.get());
        more.accept(w);
        try (var scope = auditService.scope()) {
            guard(mapper.update(null, w.eq(PartApplication::getId, a.getId()).in(PartApplication::getStateCode, from)));
            auditService.human(action, AclTargets.PART, a.getId(), a.getAppNo(), kv("from", a.getStateCode(), "to", to, "comment", comment));
        }
    }

    private static void guard(int affected) {
        if (affected == 0) {
            throw BizException.of(ErrorCode.CONFLICT, "申请单刚被别人处理过，请刷新后再试");
        }
    }

    private PartApplication load(Long id) {
        PartApplication a = mapper.selectOne(alive().eq(PartApplication::getId, id));
        if (a == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "申请单不存在：" + id);
        }
        return a;
    }

    private static LambdaQueryWrapper<PartApplication> alive() {
        return Wrappers.<PartApplication>lambdaQuery().eq(PartApplication::getTenantId, TenantContext.get())
                .eq(PartApplication::getDeletedAt, 0L);
    }

    private List<PartApplicationItem> items(Long id) {
        return itemMapper.selectList(Wrappers.<PartApplicationItem>lambdaQuery()
                .eq(PartApplicationItem::getApplicationId, id).orderByAsc(PartApplicationItem::getLineNo));
    }

    private DupRuleService.Candidate candidate(PartApplicationItem i) {
        return new DupRuleService.Candidate(i.getName(), i.getTypeId(), i.getClassificationId(), i.getUnit(),
                i.getSourceType(), read(i.getAttributesJson()));
    }

    private DetailVO detailOf(PartApplication a) {
        long me = UserContext.get();
        boolean open = Set.of(DRAFT, SUBMITTED, REJECTED).contains(a.getStateCode());
        List<ItemVO> items = new ArrayList<>();
        for (PartApplicationItem i : items(a.getId())) {
            MdTypeDefinition t = typeMapper.selectById(i.getTypeId());
            MdClassification c = i.getClassificationId() == null ? null : classMapper.selectById(i.getClassificationId());
            Part p = i.getPartId() == null ? null : partMapper.selectById(i.getPartId());
            items.add(new ItemVO(i.getId(), i.getLineNo(), i.getName(), i.getTypeId(), t == null ? null : t.getName(),
                    i.getClassificationId(), c == null ? null : c.getName(), i.getUnit(), i.getSourceType(),
                    i.getDescription(), read(i.getAttributesJson()), i.getPartId(), p == null ? null : p.getPartNumber(),
                    // Once decided, the created part would be reported as a duplicate of itself.
                    open ? dupRules.find(candidate(i)) : null));
        }
        List<String> actions = new ArrayList<>();
        boolean mine = Objects.equals(a.getCreatedBy(), me);
        if (mine && EDITABLE.contains(a.getStateCode())) {
            actions.addAll(List.of("EDIT", "SUBMIT"));
        }
        if (mine && open) {
            actions.add("CANCEL");
        }
        if (!mine && SUBMITTED.equals(a.getStateCode()) && canApprove(me)) {
            actions.addAll(List.of("APPROVE", "REJECT"));
        }
        return new DetailVO(toVOs(List.of(a)).get(0), items, actions);
    }

    private List<AppVO> toVOs(List<PartApplication> list) {
        List<Long> people = new ArrayList<>();
        list.forEach(a -> {
            people.add(a.getCreatedBy());
            people.add(a.getDecidedBy());
        });
        Map<Long, String> names = directory.names(people);
        Map<Long, Integer> counts = new HashMap<>();
        if (!list.isEmpty()) {
            itemMapper.selectList(Wrappers.<PartApplicationItem>lambdaQuery().select(PartApplicationItem::getApplicationId)
                            .in(PartApplicationItem::getApplicationId, list.stream().map(PartApplication::getId).toList()))
                    .forEach(i -> counts.merge(i.getApplicationId(), 1, Integer::sum));
        }
        return list.stream().map(a -> new AppVO(a.getId(), a.getAppNo(), a.getAppType(), a.getTitle(), a.getReason(),
                a.getNeedDate(), a.getProjectId(), a.getStateCode(), a.getCreatedBy(), names.get(a.getCreatedBy()),
                a.getCreatedAt(), a.getSubmittedAt(), names.get(a.getDecidedBy()), a.getDecidedAt(),
                a.getDecisionComment(), counts.getOrDefault(a.getId(), 0))).toList();
    }

    private String write(Map<String, Object> m) {
        try {
            return m == null || m.isEmpty() ? null : json.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw bad("属性不是合法的 JSON");
        }
    }

    private Map<String, Object> read(String s) {
        try {
            return s == null ? Map.of() : json.readValue(s, new TypeReference<>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Damaged attributes_json in part_application_item", e);
        }
    }

    private static BizException bad(String msg) {
        return BizException.of(ErrorCode.PARAM_INVALID, msg);
    }

    // ------------------------------------------------------------------ workbench

    @Override
    public List<Todo> todos(long userId) {
        return page("TODO", null, null, 1, 50).getRecords().stream().filter(a -> !Objects.equals(a.applicantId(), userId))
                .map(PartApplicationService::todo).toList();
    }

    @Override
    public List<Todo> submitted(long userId) {
        return page("MINE", SUBMITTED, null, 1, 50).getRecords().stream().map(PartApplicationService::todo).toList();
    }

    private static Todo todo(AppVO a) {
        return new Todo(GROUP_APPROVAL, "物料申请审批", a.appNo(), a.title(), a.applicantName() + " · " + a.itemCount() + " 个物料", a.needDate(),
                a.submittedAt(), "/product/application?id=" + a.id());
    }
}
