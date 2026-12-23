package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.ChangeIssue;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.domain.QualityInspection;
import com.aiplm.plm.core.domain.QualityIssue;
import com.aiplm.plm.core.dto.CreateIssueCmd;
import com.aiplm.plm.core.dto.UsedByVO;
import com.aiplm.plm.core.mapper.ChangeIssueMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.QualityInspectionMapper;
import com.aiplm.plm.core.mapper.QualityIssueMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Quality issues of parts and references to inspection results.
 *
 * <pre>OPEN → ANALYZING → ACTION → VERIFYING → CLOSED      VERIFYING → ACTION (not effective)
 * every open state → CANCELLED</pre>
 *
 * Each step needs its result: a cause before actions are taken, an action before it is verified, a
 * verification before the issue is closed. The person who took the action cannot verify it.
 */
@Service
@RequiredArgsConstructor
public class QualityService implements TodoSource {

    private static final Set<String> SOURCES = Set.of("CUSTOMER", "SUPPLIER", "INCOMING", "PROCESS", "INTERNAL");
    private static final Set<String> SEVERITIES = Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL");
    private static final Set<String> INSPECTIONS = Set.of("INCOMING", "PROCESS", "FINAL", "FIRST_ARTICLE");
    private static final Set<String> RESULTS = Set.of("PASS", "FAIL", "CONCESSION");
    private static final Set<String> ENDED = Set.of("CLOSED", "CANCELLED");
    private static final String LINK = "/project/issues?id=";

    private final QualityIssueMapper mapper;
    private final QualityInspectionMapper inspectionMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final ChangeIssueMapper changeIssueMapper;
    private final ChangeService changeService;
    private final BomClosureService closureService;
    private final NumberGeneratorService numbers;
    private final DirectoryService directory;
    private final CapabilityService capabilities;
    private final AclService aclService;
    private final AuditService auditService;

    public record IssueCmd(String title, String sourceType, String severity, String description, Long partId,
                           String batchNo, BigDecimal defectQty, LocalDate foundDate, Long assigneeId, LocalDate dueDate,
                           Long projectId, String externalRef, String externalUrl) {
    }

    public record IssueVO(Long id, String issueNo, String title, String sourceType, String severity, String stateCode,
                          String description, Long partId, String partNumber, String partName, String partRevision,
                          String batchNo, BigDecimal defectQty, LocalDate foundDate, Long assigneeId, String assigneeName,
                          LocalDate dueDate, boolean overdue, String cause, String action, String verification,
                          Long projectId, Long changeIssueId, String changeIssueNo, String externalRef, String externalUrl,
                          String createdByName, LocalDateTime createdAt, LocalDateTime closedAt) {
    }

    public record InspectionCmd(String inspectionNo, String inspectionType, Long partId, Long issueId, String batchNo,
                                String result, BigDecimal inspectedQty, BigDecimal defectQty, LocalDate inspectedOn,
                                String externalUrl, String remark) {
    }

    public record InspectionVO(Long id, String inspectionNo, String inspectionType, Long partId, String partNumber,
                               String partName, String partRevision, Long issueId, String issueNo, String batchNo, String result,
                               BigDecimal inspectedQty, BigDecimal defectQty, LocalDate inspectedOn, String externalUrl, String remark) {
    }

    public record DetailVO(IssueVO issue, List<InspectionVO> inspections, List<String> actions) {
    }

    /**
     * Where the part of an issue is used, and what else is known about it.
     *
     * @param usedBy assemblies that contain the part, over all levels
     */
    public record TraceVO(Long partId, String partNumber, String partName, List<UsedByVO> usedBy, String usedByNote,
                          List<IssueVO> issues, List<InspectionVO> inspections) {
    }

    /** Counts for the header of the page. */
    public record Summary(int open, int overdue, int critical, int closedLast30Days) {
    }

    // ------------------------------------------------------------------ issues

    public PageResult<IssueVO> page(String keyword, String state, String severity, Long partId, boolean mine, int current, int size) {
        read();
        LambdaQueryWrapper<QualityIssue> w = issues().eq(StringUtils.hasText(severity), QualityIssue::getSeverity, severity)
                .eq(partId != null, QualityIssue::getPartId, partId)
                .eq(mine, QualityIssue::getAssigneeId, UserContext.get());
        if ("OPEN_ALL".equals(state)) {
            w.notIn(QualityIssue::getStateCode, ENDED);
        } else {
            w.eq(StringUtils.hasText(state), QualityIssue::getStateCode, state);
        }
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(QualityIssue::getIssueNo, k).or().like(QualityIssue::getTitle, k)
                    .or().like(QualityIssue::getBatchNo, k).or().like(QualityIssue::getExternalRef, k));
        }
        Page<QualityIssue> p = mapper.selectPage(Page.of(current, size), w.orderByDesc(QualityIssue::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), toVOs(p.getRecords()));
    }

    public Summary summary() {
        read();
        LocalDate today = LocalDate.now();
        return new Summary(
                mapper.selectCount(issues().notIn(QualityIssue::getStateCode, ENDED)).intValue(),
                mapper.selectCount(issues().notIn(QualityIssue::getStateCode, ENDED).lt(QualityIssue::getDueDate, today)).intValue(),
                mapper.selectCount(issues().notIn(QualityIssue::getStateCode, ENDED).in(QualityIssue::getSeverity, "HIGH", "CRITICAL")).intValue(),
                mapper.selectCount(issues().eq(QualityIssue::getStateCode, "CLOSED").ge(QualityIssue::getClosedAt, today.minusDays(30).atStartOfDay())).intValue());
    }

    public DetailVO detail(Long id) {
        QualityIssue q = Records.require(mapper, id, "质量问题");
        if (!Objects.equals(q.getAssigneeId(), UserContext.get())) {
            read();
        }
        return new DetailVO(toVOs(List.of(q)).get(0), inspectionVOs(inspectionMapper.selectList(inspections()
                .eq(QualityInspection::getIssueId, id).orderByDesc(QualityInspection::getInspectedOn))), actions(q, UserContext.get()));
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO save(Long id, IssueCmd c) {
        capabilities.requireEffective("QMS_REF");
        aclService.requireDomainPerm(UserContext.get(), AclTargets.QUALITY, id == null ? PermBits.CREATE : PermBits.UPDATE);
        QualityIssue q = id == null ? new QualityIssue() : Records.require(mapper, id, "质量问题");
        if (id != null && ENDED.contains(q.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "问题单已结束，不能再改");
        }
        q.setTitle(Records.text(c.title(), "标题", 200, true));
        q.setSourceType(Records.oneOf(c.sourceType(), SOURCES, "问题来源"));
        q.setSeverity(Records.oneOf(c.severity(), SEVERITIES, "严重程度"));
        q.setDescription(Records.text(c.description(), "问题描述", 5000, true));
        if (!Objects.equals(q.getPartId(), c.partId())) {
            q.setPartRevisionId(currentRevision(c.partId()));
        }
        q.setPartId(c.partId());
        q.setBatchNo(Records.text(c.batchNo(), "批次 / 序列号", 100, false));
        if (c.defectQty() != null && c.defectQty().signum() < 0) {
            throw Records.bad("不良数量不能是负数");
        }
        q.setDefectQty(c.defectQty());
        q.setFoundDate(c.foundDate() == null ? LocalDate.now() : c.foundDate());
        if (q.getFoundDate().isAfter(LocalDate.now())) {
            throw Records.bad("发现日期不能晚于今天");
        }
        if (c.assigneeId() != null) {
            directory.requireActive(c.assigneeId());
        }
        q.setAssigneeId(c.assigneeId());
        q.setDueDate(c.dueDate());
        q.setProjectId(c.projectId());
        q.setExternalRef(Records.text(c.externalRef(), "外部单号", 200, false));
        q.setExternalUrl(Records.url(c.externalUrl(), "外部链接"));
        try (var scope = auditService.scope()) {
            if (id == null) {
                q.setIssueNo(numbers.generate("QUALITY_ISSUE_NO"));
                q.setStateCode("OPEN");
                Records.insert(mapper, q, "问题单号重复，请重试");
            } else {
                Records.update(mapper, q, "问题单号重复");
            }
            auditService.human(id == null ? "QUALITY_CREATE" : "QUALITY_UPDATE", AclTargets.QUALITY, q.getId(), q.getIssueNo(),
                    kv("title", q.getTitle(), "severity", q.getSeverity(), "partId", q.getPartId()));
        }
        return detail(q.getId());
    }

    /**
     * Moves the issue on.
     *
     * @param action START, CAUSE, ACTION, PASS, FAIL or CANCEL
     * @param text   the result of the step: cause, action taken, verification, or reason
     */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO transition(Long id, String action, String text) {
        long me = UserContext.get();
        QualityIssue q = Records.require(mapper, id, "质量问题");
        if (!actions(q, me).contains(action)) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "VERIFYING".equals(q.getStateCode())
                    && Set.of("PASS", "FAIL").contains(action) && Objects.equals(q.getAssigneeId(), me)
                    ? "验证不能由负责整改的人自己做" : "问题单当前状态下你不能做这一步");
        }
        LambdaUpdateWrapper<QualityIssue> w = Wrappers.lambdaUpdate();
        String to = switch (action) {
            case "START" -> {
                if (q.getAssigneeId() == null) {
                    w.set(QualityIssue::getAssigneeId, me);
                }
                yield "ANALYZING";
            }
            case "CAUSE" -> {
                w.set(QualityIssue::getCause, Records.text(text, "根本原因", 5000, true));
                yield "ACTION";
            }
            case "ACTION" -> {
                w.set(QualityIssue::getAction, Records.text(text, "整改措施", 5000, true));
                yield "VERIFYING";
            }
            case "PASS" -> {
                w.set(QualityIssue::getVerification, Records.text(text, "验证结论", 5000, true))
                        .set(QualityIssue::getClosedAt, LocalDateTime.now());
                yield "CLOSED";
            }
            case "FAIL" -> {
                w.set(QualityIssue::getVerification, "未通过：" + Records.text(text, "未通过的原因", 5000, true));
                yield "ACTION";
            }
            default -> {
                w.set(QualityIssue::getVerification, "取消：" + Records.text(text, "取消原因", 5000, true))
                        .set(QualityIssue::getClosedAt, LocalDateTime.now());
                yield "CANCELLED";
            }
        };
        try (var scope = auditService.scope()) {
            Records.changed(mapper.update(null, w.set(QualityIssue::getStateCode, to).set(QualityIssue::getUpdatedBy, me)
                    .eq(QualityIssue::getId, id).eq(QualityIssue::getStateCode, q.getStateCode())));
            auditService.human("QUALITY_" + action, AclTargets.QUALITY, id, q.getIssueNo(),
                    kv("from", q.getStateCode(), "to", to, "text", text));
        }
        return detail(id);
    }

    /** Asks for a design change: creates a change issue that refers to this one. */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO requestChange(Long id) {
        QualityIssue q = Records.require(mapper, id, "质量问题");
        if (!actions(q, UserContext.get()).contains("REQUEST_CHANGE")) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, q.getChangeIssueId() != null ? "已经转过变更问题" : "当前不能转变更问题");
        }
        Part p = q.getPartId() == null ? null : partMapper.selectById(q.getPartId());
        String source = switch (q.getSourceType()) {
            case "CUSTOMER" -> "CUSTOMER";
            case "SUPPLIER", "INCOMING" -> "SUPPLIER";
            case "PROCESS" -> "PRODUCTION";
            default -> "QUALITY";
        };
        try (var scope = auditService.scope()) {
            Long issueId = changeService.createIssue(new CreateIssueCmd(q.getTitle(),
                    (p == null ? "" : "物料：" + p.getPartNumber() + " " + p.getName() + "\n") + q.getDescription()
                            + (q.getCause() == null ? "" : "\n根本原因：" + q.getCause())
                            + (q.getAction() == null ? "" : "\n整改措施：" + q.getAction()),
                    source, q.getIssueNo(), null, q.getSeverity(), null, null)).id();
            Records.changed(mapper.update(null, Wrappers.<QualityIssue>lambdaUpdate().set(QualityIssue::getChangeIssueId, issueId)
                    .set(QualityIssue::getUpdatedBy, UserContext.get()).eq(QualityIssue::getId, id).isNull(QualityIssue::getChangeIssueId)));
            auditService.human("QUALITY_TO_CHANGE", AclTargets.QUALITY, id, q.getIssueNo(), kv("changeIssueId", issueId));
        }
        return detail(id);
    }

    // ------------------------------------------------------------------ inspections

    public PageResult<InspectionVO> pageInspections(String keyword, String result, Long partId, int current, int size) {
        read();
        LambdaQueryWrapper<QualityInspection> w = inspections().eq(StringUtils.hasText(result), QualityInspection::getResult, result)
                .eq(partId != null, QualityInspection::getPartId, partId);
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(QualityInspection::getInspectionNo, k).or().like(QualityInspection::getBatchNo, k));
        }
        Page<QualityInspection> p = inspectionMapper.selectPage(Page.of(current, size),
                w.orderByDesc(QualityInspection::getInspectedOn).orderByDesc(QualityInspection::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), inspectionVOs(p.getRecords()));
    }

    @Transactional(rollbackFor = Exception.class)
    public InspectionVO saveInspection(Long id, InspectionCmd c) {
        capabilities.requireEffective("QMS_REF");
        aclService.requireDomainPerm(UserContext.get(), AclTargets.QUALITY, id == null ? PermBits.CREATE : PermBits.UPDATE);
        QualityInspection q = id == null ? new QualityInspection() : Records.require(inspectionMapper, id, "检验结果");
        q.setInspectionNo(Records.text(c.inspectionNo(), "检验单号", 100, true));
        q.setInspectionType(Records.oneOf(c.inspectionType(), INSPECTIONS, "检验类型"));
        if (c.partId() == null) {
            throw Records.bad("请选择物料");
        }
        if (!Objects.equals(q.getPartId(), c.partId())) {
            q.setPartRevisionId(currentRevision(c.partId()));
        }
        q.setPartId(c.partId());
        if (c.issueId() != null) {
            Records.require(mapper, c.issueId(), "质量问题");
        }
        q.setIssueId(c.issueId());
        q.setBatchNo(Records.text(c.batchNo(), "批次", 100, false));
        q.setResult(Records.oneOf(c.result(), RESULTS, "检验结论"));
        if (c.inspectedQty() != null && c.inspectedQty().signum() < 0 || c.defectQty() != null && c.defectQty().signum() < 0
                || c.inspectedQty() != null && c.defectQty() != null && c.defectQty().compareTo(c.inspectedQty()) > 0) {
            throw Records.bad("数量不能是负数，不良数不能大于检验数");
        }
        q.setInspectedQty(c.inspectedQty());
        q.setDefectQty(c.defectQty());
        q.setInspectedOn(c.inspectedOn() == null ? LocalDate.now() : c.inspectedOn());
        q.setExternalUrl(Records.url(c.externalUrl(), "报告链接"));
        q.setRemark(Records.text(c.remark(), "备注", 1000, false));
        String dup = "检验单号 " + q.getInspectionNo() + " 已登记";
        try (var scope = auditService.scope()) {
            if (id == null) {
                Records.insert(inspectionMapper, q, dup);
            } else {
                Records.update(inspectionMapper, q, dup);
            }
            auditService.human("INSPECTION_SAVE", AclTargets.QUALITY, q.getId(), q.getInspectionNo(), kv("result", q.getResult(), "partId", q.getPartId()));
        }
        return inspectionVOs(List.of(q)).get(0);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteInspection(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.QUALITY, PermBits.DELETE);
        QualityInspection q = Records.require(inspectionMapper, id, "检验结果");
        try (var scope = auditService.scope()) {
            Records.delete(inspectionMapper, id);
            auditService.human("INSPECTION_DELETE", AclTargets.QUALITY, id, q.getInspectionNo(), null);
        }
    }

    /** Everything about the quality of a part, and the assemblies a defect would reach. */
    public TraceVO trace(Long partId) {
        read();
        aclService.require(UserContext.get(), AclTargets.PART, partId, PermBits.READ);
        Part p = partMapper.selectById(partId);
        if (p == null || !Objects.equals(p.getTenantId(), TenantContext.get()) || !Objects.equals(p.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在：" + partId);
        }
        List<UsedByVO> used = List.of();
        String note = null;
        try {
            // One row for each assembly: the closure repeats it for every product that contains it
            Map<String, UsedByVO> nearest = new LinkedHashMap<>();
            for (UsedByVO u : closureService.whereUsed(partId, 500).usedBy()) {
                nearest.merge(u.getAncestorPartId() + "|" + u.getParentRevision(), u, (a, b) -> a.getDepth() <= b.getDepth() ? a : b);
            }
            used = List.copyOf(nearest.values());
        } catch (BizException e) {
            note = e.getMessage();
        }
        return new TraceVO(partId, p.getPartNumber(), p.getName(), used, note,
                toVOs(mapper.selectList(issues().eq(QualityIssue::getPartId, partId).orderByDesc(QualityIssue::getId).last("LIMIT 200"))),
                inspectionVOs(inspectionMapper.selectList(inspections().eq(QualityInspection::getPartId, partId)
                        .orderByDesc(QualityInspection::getInspectedOn).last("LIMIT 200"))));
    }

    // ------------------------------------------------------------------ workbench

    @Override
    public List<Todo> todos(long userId) {
        List<Todo> out = new ArrayList<>();
        mapper.selectList(issues().eq(QualityIssue::getAssigneeId, userId).in(QualityIssue::getStateCode, "OPEN", "ANALYZING", "ACTION")
                        .orderByAsc(QualityIssue::getDueDate).last("LIMIT 50"))
                .forEach(q -> out.add(todo(GROUP_TASK, "质量问题处理", q)));
        if (aclService.can(userId, AclTargets.QUALITY, 0L, PermBits.CHANGE_STATE)) {
            mapper.selectList(issues().eq(QualityIssue::getStateCode, "VERIFYING")
                            .and(x -> x.isNull(QualityIssue::getAssigneeId).or().ne(QualityIssue::getAssigneeId, userId)).last("LIMIT 50"))
                    .forEach(q -> out.add(todo(GROUP_APPROVAL, "质量整改验证", q)));
        }
        return out;
    }

    private static Todo todo(String group, String kind, QualityIssue q) {
        return new Todo(group, kind, q.getIssueNo(), q.getTitle(), null, q.getDueDate(), q.getUpdatedAt(), LINK + q.getId());
    }

    // ------------------------------------------------------------------ helpers

    private List<String> actions(QualityIssue q, long me) {
        List<String> out = new ArrayList<>();
        if (ENDED.contains(q.getStateCode())) {
            return out;
        }
        boolean write = aclService.can(me, AclTargets.QUALITY, 0L, PermBits.UPDATE);
        boolean decide = aclService.can(me, AclTargets.QUALITY, 0L, PermBits.CHANGE_STATE);
        boolean assignee = Objects.equals(q.getAssigneeId(), me);
        if (write) {
            out.add("EDIT");
        }
        switch (q.getStateCode()) {
            case "OPEN" -> {
                if (assignee || write) {
                    out.add("START");
                }
            }
            case "ANALYZING" -> {
                if (assignee || decide) {
                    out.add("CAUSE");
                }
            }
            case "ACTION" -> {
                if (assignee || decide) {
                    out.add("ACTION");
                }
            }
            default -> {
                if (decide && !assignee) {
                    out.addAll(List.of("PASS", "FAIL"));
                }
            }
        }
        if (q.getChangeIssueId() == null && aclService.can(me, AclTargets.CHANGE, 0L, PermBits.CREATE)) {
            out.add("REQUEST_CHANGE");
        }
        if (decide) {
            out.add("CANCEL");
        }
        return out;
    }

    private Long currentRevision(Long partId) {
        if (partId == null) {
            return null;
        }
        aclService.require(UserContext.get(), AclTargets.PART, partId, PermBits.READ);
        PartRevision r = revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery().eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getTenantId, TenantContext.get()).eq(PartRevision::getViewCode, "DESIGN")
                .eq(PartRevision::getLatest, true).eq(PartRevision::getDeletedAt, 0L).last("LIMIT 1"));
        if (r == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "物料不存在：" + partId);
        }
        return r.getId();
    }

    private static LambdaQueryWrapper<QualityIssue> issues() {
        return Wrappers.<QualityIssue>lambdaQuery().eq(QualityIssue::getTenantId, TenantContext.get()).eq(QualityIssue::getDeletedAt, 0L);
    }

    private static LambdaQueryWrapper<QualityInspection> inspections() {
        return Wrappers.<QualityInspection>lambdaQuery().eq(QualityInspection::getTenantId, TenantContext.get())
                .eq(QualityInspection::getDeletedAt, 0L);
    }

    private void read() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.QUALITY, PermBits.READ);
    }

    private Map<Long, Part> parts(Collection<Long> ids) {
        Map<Long, Part> out = new HashMap<>();
        List<Long> list = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (!list.isEmpty()) {
            partMapper.selectBatchIds(list).forEach(p -> out.put(p.getId(), p));
        }
        return out;
    }

    private Map<Long, String> revisions(Collection<Long> ids) {
        Map<Long, String> out = new HashMap<>();
        List<Long> list = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (!list.isEmpty()) {
            revisionMapper.selectBatchIds(list).forEach(r -> out.put(r.getId(), r.getRevision()));
        }
        return out;
    }

    private List<IssueVO> toVOs(List<QualityIssue> list) {
        Map<Long, Part> parts = parts(list.stream().map(QualityIssue::getPartId).toList());
        Map<Long, String> revs = revisions(list.stream().map(QualityIssue::getPartRevisionId).toList());
        List<Long> people = new ArrayList<>();
        list.forEach(q -> {
            people.add(q.getAssigneeId());
            people.add(q.getCreatedBy());
        });
        Map<Long, String> names = directory.names(people);
        Map<Long, String> changes = new HashMap<>();
        List<Long> changeIds = list.stream().map(QualityIssue::getChangeIssueId).filter(Objects::nonNull).toList();
        if (!changeIds.isEmpty()) {
            changeIssueMapper.selectBatchIds(changeIds).forEach((ChangeIssue c) -> changes.put(c.getId(), c.getIssueNo()));
        }
        LocalDate today = LocalDate.now();
        return list.stream().map(q -> {
            Part p = parts.get(q.getPartId());
            return new IssueVO(q.getId(), q.getIssueNo(), q.getTitle(), q.getSourceType(), q.getSeverity(), q.getStateCode(),
                    q.getDescription(), q.getPartId(), p == null ? null : p.getPartNumber(), p == null ? null : p.getName(),
                    revs.get(q.getPartRevisionId()), q.getBatchNo(), q.getDefectQty(), q.getFoundDate(), q.getAssigneeId(),
                    names.get(q.getAssigneeId()), q.getDueDate(),
                    q.getDueDate() != null && q.getDueDate().isBefore(today) && !ENDED.contains(q.getStateCode()), q.getCause(),
                    q.getAction(), q.getVerification(), q.getProjectId(), q.getChangeIssueId(), changes.get(q.getChangeIssueId()),
                    q.getExternalRef(), q.getExternalUrl(), names.get(q.getCreatedBy()), q.getCreatedAt(), q.getClosedAt());
        }).toList();
    }

    private List<InspectionVO> inspectionVOs(List<QualityInspection> list) {
        Map<Long, Part> parts = parts(list.stream().map(QualityInspection::getPartId).toList());
        Map<Long, String> revs = revisions(list.stream().map(QualityInspection::getPartRevisionId).toList());
        Map<Long, String> nos = new HashMap<>();
        List<Long> ids = list.stream().map(QualityInspection::getIssueId).filter(Objects::nonNull).distinct().toList();
        if (!ids.isEmpty()) {
            mapper.selectBatchIds(ids).forEach(q -> nos.put(q.getId(), q.getIssueNo()));
        }
        return list.stream().map(q -> {
            Part p = parts.get(q.getPartId());
            return new InspectionVO(q.getId(), q.getInspectionNo(), q.getInspectionType(), q.getPartId(),
                    p == null ? null : p.getPartNumber(), p == null ? null : p.getName(), revs.get(q.getPartRevisionId()), q.getIssueId(),
                    nos.get(q.getIssueId()), q.getBatchNo(), q.getResult(), q.getInspectedQty(), q.getDefectQty(), q.getInspectedOn(),
                    q.getExternalUrl(), q.getRemark());
        }).toList();
    }
}
