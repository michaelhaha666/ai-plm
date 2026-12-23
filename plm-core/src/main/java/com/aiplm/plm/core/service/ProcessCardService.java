package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.ProcessCard;
import com.aiplm.plm.core.domain.ProcessCardIssue;
import com.aiplm.plm.core.domain.ProcessCardTemplate;
import com.aiplm.plm.core.domain.ProcessRoute;
import com.aiplm.plm.core.dto.ProcessRouteVO;
import com.aiplm.plm.core.mapper.ProcessCardIssueMapper;
import com.aiplm.plm.core.mapper.ProcessCardMapper;
import com.aiplm.plm.core.mapper.ProcessCardTemplateMapper;
import com.aiplm.plm.core.mapper.ProcessRouteMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Process cards: the sheet that goes to the shop floor. A card holds a copy of the route from the moment
 * it was made, so what was approved is what is printed, whatever happens to the route later.
 *
 * <pre>DRAFT → REVIEWING → RELEASED → OBSOLETE      REVIEWING → DRAFT (sent back)</pre>
 *
 * Releasing a card makes older released cards of the same route, operation and template obsolete, and
 * recalls their copies.
 */
@Service
@RequiredArgsConstructor
public class ProcessCardService implements TodoSource {

    private static final String DRAFT = "DRAFT";
    private static final String REVIEWING = "REVIEWING";
    private static final String RELEASED = "RELEASED";
    private static final String OBSOLETE = "OBSOLETE";
    private static final Set<String> TYPES = Set.of("ROUTE", "OPERATION");
    private static final String LINK = "/process/card?id=";

    private final ProcessCardMapper mapper;
    private final ProcessCardTemplateMapper templateMapper;
    private final ProcessCardIssueMapper issueMapper;
    private final ProcessRouteMapper routeMapper;
    private final ProcessRouteService routeService;
    private final ProcessResourceService resourceService;
    private final NumberGeneratorService numbers;
    private final DirectoryService directory;
    private final CapabilityService capabilities;
    private final AclService aclService;
    private final AuditService auditService;
    private final ObjectMapper json;

    public record TemplateVO(Long id, String tplCode, String name, String cardType, JsonNode layout, boolean enabled) {
    }

    public record CardVO(Long id, String cardNo, String cardType, String title, int revisionNo, String stateCode,
                         Long routeId, String routeCode, String routeName, String partNumber, String opNo,
                         String templateName, String createdByName, LocalDateTime createdAt, String submittedByName,
                         LocalDateTime submittedAt, String approvedByName, LocalDateTime approvedAt, String reviewComment) {
    }

    public record IssueVO(Long id, String station, Long receiverId, String receiverName, String stateCode,
                          LocalDateTime issuedAt, LocalDateTime ackedAt, LocalDateTime recalledAt) {
    }

    /**
     * @param content  the copied route with {@code resources}; for an operation card with that operation only
     * @param outdated the route has changed since the card was made
     */
    public record DetailVO(CardVO header, TemplateVO template, JsonNode content, boolean outdated,
                           List<IssueVO> issues, List<String> actions) {
    }

    // ------------------------------------------------------------------ templates

    public List<TemplateVO> templates(boolean all) {
        read();
        return templateMapper.selectList(Wrappers.<ProcessCardTemplate>lambdaQuery()
                        .eq(ProcessCardTemplate::getTenantId, TenantContext.get()).eq(ProcessCardTemplate::getDeletedAt, 0L)
                        .eq(!all, ProcessCardTemplate::getEnabled, true).orderByAsc(ProcessCardTemplate::getId))
                .stream().map(this::toVO).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public TemplateVO saveTemplate(Long id, String code, String name, String type, JsonNode layout, boolean enabled) {
        write();
        ProcessCardTemplate t = id == null ? new ProcessCardTemplate() : Records.require(templateMapper, id, "卡片模板");
        t.setTplCode(Records.text(code, "模板编码", 64, true));
        t.setName(Records.text(name, "模板名称", 100, true));
        t.setCardType(Records.oneOf(type, TYPES, "卡片类型"));
        if (layout == null || !StringUtils.hasText(layout.path("title").asText(null)) || !layout.path("columns").isArray()
                || layout.path("columns").isEmpty() || !layout.path("signatures").isArray()) {
            throw Records.bad("版式需要标题、至少一列和签字栏");
        }
        t.setLayoutJson(layout.toString());
        t.setEnabled(enabled);
        String dup = "模板编码 " + t.getTplCode() + " 已存在";
        try (var scope = auditService.scope()) {
            if (id == null) {
                Records.insert(templateMapper, t, dup);
            } else {
                Records.update(templateMapper, t, dup);
            }
            auditService.human("CARD_TEMPLATE_SAVE", AclTargets.PROCESS, t.getId(), t.getTplCode(), kv("name", t.getName()));
        }
        return toVO(t);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(Long id) {
        write();
        ProcessCardTemplate t = Records.require(templateMapper, id, "卡片模板");
        long used = mapper.selectCount(cards().eq(ProcessCard::getTemplateId, id));
        if (used > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "已有 " + used + " 张卡片使用这个模板，不能删除；不再使用请停用");
        }
        try (var scope = auditService.scope()) {
            Records.delete(templateMapper, id);
            auditService.human("CARD_TEMPLATE_DELETE", AclTargets.PROCESS, id, t.getTplCode(), null);
        }
    }

    // ------------------------------------------------------------------ cards

    public PageResult<CardVO> page(String keyword, String state, Long routeId, int current, int size) {
        read();
        LambdaQueryWrapper<ProcessCard> w = cards().eq(StringUtils.hasText(state), ProcessCard::getStateCode, state)
                .eq(routeId != null, ProcessCard::getRouteId, routeId);
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(ProcessCard::getCardNo, k).or().like(ProcessCard::getTitle, k));
        }
        Page<ProcessCard> p = mapper.selectPage(Page.of(current, size), w.orderByDesc(ProcessCard::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), toVOs(p.getRecords()));
    }

    /**
     * Makes cards from a route: one with a route template; with an operation template one for each given
     * operation, or for all of them when none is given.
     *
     * @return the new cards
     */
    @Transactional(rollbackFor = Exception.class)
    public List<CardVO> generate(String routeCode, Long templateId, List<Long> operationIds) {
        capabilities.requireEffective("PROCESS_REF");
        write();
        ProcessCardTemplate t = Records.require(templateMapper, templateId, "卡片模板");
        if (!Boolean.TRUE.equals(t.getEnabled())) {
            throw Records.bad("模板 " + t.getName() + " 已停用");
        }
        ProcessRouteVO route = routeService.detail(routeCode);
        if (OBSOLETE.equals(route.stateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "工艺路线 " + routeCode + " 已作废，不能再生成卡片");
        }
        if (route.operations() == null || route.operations().isEmpty()) {
            throw BizException.of(ErrorCode.CONFLICT, "工艺路线 " + routeCode + " 还没有工序，生成不出卡片");
        }
        List<Long> ops = new ArrayList<>();
        if ("OPERATION".equals(t.getCardType())) {
            route.operations().stream().map(ProcessRouteVO.OperationVO::id)
                    .filter(id -> operationIds == null || operationIds.isEmpty() || operationIds.contains(id)).forEach(ops::add);
            if (ops.isEmpty()) {
                throw Records.bad("所选工序不在这条路线里");
            }
        } else {
            ops.add(null);
        }
        List<ProcessCard> made = new ArrayList<>();
        try (var scope = auditService.scope()) {
            for (Long op : ops) {
                ObjectNode content = content(route, op);
                ProcessCard c = new ProcessCard();
                c.setCardNo(numbers.generate("PROCESS_CARD_NO"));
                c.setTemplateId(templateId);
                c.setCardType(t.getCardType());
                c.setRouteId(route.id());
                c.setOperationId(op);
                c.setTitle(cut(t.getName() + " · " + route.routeName() + (op == null ? "" : " · "
                        + content.path("operations").path(0).path("opNo").asText() + " " + content.path("operations").path(0).path("opName").asText())));
                Long made0 = mapper.selectCount(sameSlot(route.id(), op, templateId));
                c.setRevisionNo(made0.intValue() + 1);
                c.setStateCode(DRAFT);
                c.setContentJson(content.toString());
                c.setRouteHash(hash(content));
                Records.insert(mapper, c, "卡片编号重复，请重试");
                made.add(c);
            }
            auditService.human("CARD_GENERATE", AclTargets.PROCESS, route.id(), routeCode,
                    kv("template", t.getTplCode(), "cards", made.stream().map(ProcessCard::getCardNo).toList()));
        }
        return toVOs(made);
    }

    public DetailVO detail(Long id) {
        ProcessCard c = Records.require(mapper, id, "工艺卡片");
        long me = UserContext.get();
        List<ProcessCardIssue> issues = issueMapper.selectList(Wrappers.<ProcessCardIssue>lambdaQuery()
                .eq(ProcessCardIssue::getCardId, id).eq(ProcessCardIssue::getDeletedAt, 0L).orderByAsc(ProcessCardIssue::getId));
        // Someone on the shop floor may have no general right, but has to see a card that was handed to them.
        if (issues.stream().noneMatch(i -> i.getReceiverId() == me)) {
            read();
        }
        return detailOf(c, issues, me);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO submit(Long id) {
        write();
        ProcessCard c = Records.require(mapper, id, "工艺卡片");
        move(c, DRAFT, REVIEWING, "CARD_SUBMIT", null, w -> w.set(ProcessCard::getSubmittedBy, UserContext.get())
                .set(ProcessCard::getSubmittedAt, LocalDateTime.now()).set(ProcessCard::getReviewComment, null));
        return detail(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO approve(Long id, String comment) {
        ProcessCard c = requireReviewable(id);
        move(c, REVIEWING, RELEASED, "CARD_APPROVE", comment, w -> w.set(ProcessCard::getApprovedBy, UserContext.get())
                .set(ProcessCard::getApprovedAt, LocalDateTime.now()).set(ProcessCard::getReviewComment, comment));
        for (ProcessCard old : mapper.selectList(sameSlot(c.getRouteId(), c.getOperationId(), c.getTemplateId())
                .eq(ProcessCard::getStateCode, RELEASED).ne(ProcessCard::getId, id))) {
            retire(old, "被 " + c.getCardNo() + " 取代");
        }
        return detail(id);
    }

    /** Sends the card back. It becomes a draft again; usually a new one is made after the route was corrected. */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO reject(Long id, String comment) {
        ProcessCard c = requireReviewable(id);
        String reason = Records.text(comment, "退回原因", 1000, true);
        move(c, REVIEWING, DRAFT, "CARD_REJECT", reason, w -> w.set(ProcessCard::getReviewComment, reason));
        return detail(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO obsolete(Long id, String reason) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PROCESS, PermBits.CHANGE_STATE);
        ProcessCard c = Records.require(mapper, id, "工艺卡片");
        if (!RELEASED.equals(c.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "只有已发布的卡片能作废，草稿请直接删除");
        }
        retire(c, Records.text(reason, "作废原因", 1000, true));
        return detail(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        write();
        ProcessCard c = Records.require(mapper, id, "工艺卡片");
        if (!DRAFT.equals(c.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "只有草稿能删除");
        }
        try (var scope = auditService.scope()) {
            Records.delete(mapper, id);
            auditService.human("CARD_DELETE", AclTargets.PROCESS, id, c.getCardNo(), null);
        }
    }

    // ------------------------------------------------------------------ handing out

    /** Hands a released card to a station; the receiver has to confirm it. */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO issue(Long id, String station, Long receiverId) {
        write();
        ProcessCard c = Records.require(mapper, id, "工艺卡片");
        if (!RELEASED.equals(c.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "只有已发布的卡片能下发到现场");
        }
        directory.requireActive(receiverId);
        ProcessCardIssue i = new ProcessCardIssue();
        i.setCardId(id);
        i.setStation(Records.text(station, "接收工位", 100, true));
        i.setReceiverId(receiverId);
        i.setStateCode("ISSUED");
        long open = issueMapper.selectCount(Wrappers.<ProcessCardIssue>lambdaQuery().eq(ProcessCardIssue::getCardId, id)
                .eq(ProcessCardIssue::getStation, i.getStation()).eq(ProcessCardIssue::getReceiverId, receiverId)
                .ne(ProcessCardIssue::getStateCode, "RECALLED").eq(ProcessCardIssue::getDeletedAt, 0L));
        if (open > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "这张卡片已经发给该工位的同一接收人");
        }
        try (var scope = auditService.scope()) {
            Records.insert(issueMapper, i, "重复下发");
            auditService.human("CARD_ISSUE", AclTargets.PROCESS, id, c.getCardNo(), kv("station", i.getStation(), "receiverId", receiverId));
        }
        return detail(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO acknowledge(Long issueId) {
        ProcessCardIssue i = Records.require(issueMapper, issueId, "下发记录");
        if (!Objects.equals(i.getReceiverId(), UserContext.get())) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有接收人本人能签收");
        }
        moveIssue(i, Set.of("ISSUED"), "ACKED", "CARD_ACK");
        return detail(i.getCardId());
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO recall(Long issueId) {
        write();
        ProcessCardIssue i = Records.require(issueMapper, issueId, "下发记录");
        moveIssue(i, Set.of("ISSUED", "ACKED"), "RECALLED", "CARD_RECALL");
        return detail(i.getCardId());
    }

    // ------------------------------------------------------------------ workbench

    @Override
    public List<Todo> todos(long userId) {
        List<Todo> out = new ArrayList<>();
        if (aclService.can(userId, AclTargets.PROCESS, 0L, PermBits.CHANGE_STATE)) {
            mapper.selectList(cards().eq(ProcessCard::getStateCode, REVIEWING).ne(ProcessCard::getSubmittedBy, userId)
                            .orderByAsc(ProcessCard::getSubmittedAt).last("LIMIT 50"))
                    .forEach(c -> out.add(new Todo(GROUP_APPROVAL, "工艺卡片审核", c.getCardNo(), c.getTitle(), null, null,
                            c.getSubmittedAt(), LINK + c.getId())));
        }
        issueMapper.selectList(Wrappers.<ProcessCardIssue>lambdaQuery().eq(ProcessCardIssue::getTenantId, TenantContext.get())
                        .eq(ProcessCardIssue::getDeletedAt, 0L).eq(ProcessCardIssue::getReceiverId, userId)
                        .eq(ProcessCardIssue::getStateCode, "ISSUED").last("LIMIT 50"))
                .forEach(i -> {
                    ProcessCard c = mapper.selectById(i.getCardId());
                    out.add(new Todo(GROUP_CONFIRM, "工艺卡片签收", c.getCardNo(), c.getTitle(), "工位：" + i.getStation(), null,
                            i.getCreatedAt(), LINK + c.getId()));
                });
        return out;
    }

    @Override
    public List<Todo> submitted(long userId) {
        return mapper.selectList(cards().eq(ProcessCard::getStateCode, REVIEWING).eq(ProcessCard::getSubmittedBy, userId)
                        .last("LIMIT 50")).stream()
                .map(c -> new Todo(GROUP_APPROVAL, "工艺卡片审核", c.getCardNo(), c.getTitle(), null, null, c.getSubmittedAt(),
                        LINK + c.getId())).toList();
    }

    // ------------------------------------------------------------------ helpers

    /** The route as JSON, reduced to one operation if given, with the resources of each operation. */
    private ObjectNode content(ProcessRouteVO route, Long operationId) {
        ObjectNode n = json.valueToTree(route);
        Map<String, ArrayNode> resources = new HashMap<>();
        for (ProcessResourceService.OpResourceVO r : resourceService.ofRoute(route.id())) {
            resources.computeIfAbsent(String.valueOf(r.operationId()), k -> json.createArrayNode()).addObject()
                    .put("code", r.resourceCode()).put("name", r.name()).put("type", r.resourceType())
                    .put("spec", r.spec()).put("quantity", r.quantity());
        }
        ArrayNode ops = json.createArrayNode();
        for (JsonNode op : n.path("operations")) {
            if (operationId == null || op.path("id").asText().equals(operationId.toString())) {
                ((ObjectNode) op).set("resources", resources.getOrDefault(op.path("id").asText(), json.createArrayNode()));
                ops.add(op);
            }
        }
        n.set("operations", ops);
        return n;
    }

    /** Digest of what is printed. State and publication time are left out: releasing the route changes no work. */
    private static String hash(ObjectNode content) {
        ObjectNode c = content.deepCopy();
        c.remove(List.of("stateCode", "publishedAt", "contentHash"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(c.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean outdated(ProcessCard c, long me) {
        ProcessRoute r = routeMapper.selectById(c.getRouteId());
        if (r == null || !Objects.equals(r.getDeletedAt(), 0L)) {
            return true;
        }
        if (!aclService.can(me, AclTargets.PROCESS, 0L, PermBits.READ)) {
            return false;
        }
        return !hash(content(routeService.detail(r.getRouteCode()), c.getOperationId())).equals(c.getRouteHash());
    }

    private void retire(ProcessCard c, String reason) {
        move(c, RELEASED, OBSOLETE, "CARD_OBSOLETE", reason, w -> w.set(ProcessCard::getReviewComment, reason));
        issueMapper.update(null, Wrappers.<ProcessCardIssue>lambdaUpdate().set(ProcessCardIssue::getStateCode, "RECALLED")
                .set(ProcessCardIssue::getRecalledAt, LocalDateTime.now()).set(ProcessCardIssue::getUpdatedBy, UserContext.get())
                .eq(ProcessCardIssue::getCardId, c.getId()).ne(ProcessCardIssue::getStateCode, "RECALLED"));
    }

    private ProcessCard requireReviewable(Long id) {
        long me = UserContext.get();
        aclService.requireDomainPerm(me, AclTargets.PROCESS, PermBits.CHANGE_STATE);
        ProcessCard c = Records.require(mapper, id, "工艺卡片");
        if (Objects.equals(c.getSubmittedBy(), me)) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "不能审核自己提交的卡片");
        }
        return c;
    }

    private void move(ProcessCard c, String from, String to, String action, String comment,
                      java.util.function.Consumer<LambdaUpdateWrapper<ProcessCard>> more) {
        LambdaUpdateWrapper<ProcessCard> w = Wrappers.<ProcessCard>lambdaUpdate().set(ProcessCard::getStateCode, to)
                .set(ProcessCard::getUpdatedBy, UserContext.get());
        more.accept(w);
        try (var scope = auditService.scope()) {
            Records.changed(mapper.update(null, w.eq(ProcessCard::getId, c.getId()).eq(ProcessCard::getStateCode, from)));
            auditService.human(action, AclTargets.PROCESS, c.getId(), c.getCardNo(), kv("from", from, "to", to, "comment", comment));
        }
    }

    private void moveIssue(ProcessCardIssue i, Set<String> from, String to, String action) {
        boolean ack = "ACKED".equals(to);
        try (var scope = auditService.scope()) {
            Records.changed(issueMapper.update(null, Wrappers.<ProcessCardIssue>lambdaUpdate()
                    .set(ProcessCardIssue::getStateCode, to)
                    .set(ack, ProcessCardIssue::getAckedAt, LocalDateTime.now())
                    .set(!ack, ProcessCardIssue::getRecalledAt, LocalDateTime.now())
                    .set(ProcessCardIssue::getUpdatedBy, UserContext.get())
                    .eq(ProcessCardIssue::getId, i.getId()).in(ProcessCardIssue::getStateCode, from)));
            auditService.human(action, AclTargets.PROCESS, i.getCardId(), i.getStation(), kv("issueId", i.getId()));
        }
    }

    private static LambdaQueryWrapper<ProcessCard> cards() {
        return Wrappers.<ProcessCard>lambdaQuery().eq(ProcessCard::getTenantId, TenantContext.get()).eq(ProcessCard::getDeletedAt, 0L);
    }

    private static LambdaQueryWrapper<ProcessCard> sameSlot(Long routeId, Long operationId, Long templateId) {
        return cards().eq(ProcessCard::getRouteId, routeId).eq(ProcessCard::getTemplateId, templateId)
                .isNull(operationId == null, ProcessCard::getOperationId)
                .eq(operationId != null, ProcessCard::getOperationId, operationId);
    }

    private DetailVO detailOf(ProcessCard c, List<ProcessCardIssue> issues, long me) {
        boolean canWrite = aclService.can(me, AclTargets.PROCESS, 0L, PermBits.UPDATE);
        boolean canDecide = aclService.can(me, AclTargets.PROCESS, 0L, PermBits.CHANGE_STATE);
        List<String> actions = new ArrayList<>();
        switch (c.getStateCode()) {
            case DRAFT -> {
                if (canWrite) {
                    actions.addAll(List.of("SUBMIT", "DELETE"));
                }
            }
            case REVIEWING -> {
                if (canDecide && !Objects.equals(c.getSubmittedBy(), me)) {
                    actions.addAll(List.of("APPROVE", "REJECT"));
                }
            }
            case RELEASED -> {
                if (canWrite) {
                    actions.add("ISSUE");
                }
                if (canDecide) {
                    actions.add("OBSOLETE");
                }
            }
            default -> { }
        }
        Map<Long, String> names = directory.names(issues.stream().map(ProcessCardIssue::getReceiverId).toList());
        return new DetailVO(toVOs(List.of(c)).get(0), toVO(templateMapper.selectById(c.getTemplateId())), tree(c.getContentJson()),
                !OBSOLETE.equals(c.getStateCode()) && outdated(c, me),
                issues.stream().map(i -> new IssueVO(i.getId(), i.getStation(), i.getReceiverId(), names.get(i.getReceiverId()),
                        i.getStateCode(), i.getCreatedAt(), i.getAckedAt(), i.getRecalledAt())).toList(), actions);
    }

    private List<CardVO> toVOs(List<ProcessCard> list) {
        List<Long> people = new ArrayList<>();
        list.forEach(c -> {
            people.add(c.getCreatedBy());
            people.add(c.getSubmittedBy());
            people.add(c.getApprovedBy());
        });
        Map<Long, String> names = directory.names(people);
        Map<Long, String> templates = new HashMap<>();
        if (!list.isEmpty()) {
            templateMapper.selectBatchIds(list.stream().map(ProcessCard::getTemplateId).distinct().toList())
                    .forEach(t -> templates.put(t.getId(), t.getName()));
        }
        return list.stream().map(c -> {
            JsonNode n = tree(c.getContentJson());
            return new CardVO(c.getId(), c.getCardNo(), c.getCardType(), c.getTitle(), c.getRevisionNo(), c.getStateCode(),
                    c.getRouteId(), n.path("routeCode").asText(null), n.path("routeName").asText(null),
                    n.path("partNumber").asText(null), c.getOperationId() == null ? null : n.path("operations").path(0).path("opNo").asText(null),
                    templates.get(c.getTemplateId()), names.get(c.getCreatedBy()), c.getCreatedAt(), names.get(c.getSubmittedBy()),
                    c.getSubmittedAt(), names.get(c.getApprovedBy()), c.getApprovedAt(), c.getReviewComment());
        }).toList();
    }

    private TemplateVO toVO(ProcessCardTemplate t) {
        return new TemplateVO(t.getId(), t.getTplCode(), t.getName(), t.getCardType(), tree(t.getLayoutJson()), Boolean.TRUE.equals(t.getEnabled()));
    }

    private JsonNode tree(String s) {
        try {
            return json.readTree(s);
        } catch (JsonProcessingException e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "卡片数据已损坏");
        }
    }

    private static String cut(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200);
    }

    private void read() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PROCESS, PermBits.READ);
    }

    private void write() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PROCESS, PermBits.UPDATE);
    }
}
