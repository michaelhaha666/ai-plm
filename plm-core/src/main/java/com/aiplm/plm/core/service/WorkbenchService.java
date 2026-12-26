package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.core.dto.ChangeNoticeVO;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.mapper.AiBriefingMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.TodoSource.Todo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The personal page: everything that waits for the reader, what they have handed in, their documents and
 * their messages. The page only collects; whether a person may act is decided by the module that owns
 * the item, both here and again when they act.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkbenchService {

    private static final int LIMIT = 100;
    private static final Comparator<Todo> BY_URGENCY = Comparator
            .comparing(Todo::dueDate, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Todo::since, Comparator.nullsLast(Comparator.naturalOrder()));

    private final List<TodoSource> sources;
    private final AiBriefingMapper briefingMapper;
    private final ChangeService changeService;
    private final ChangeNoticeService noticeService;
    private final DocDistributionService distributionService;
    private final DocPrintService printService;
    private final WorkTaskService taskService;
    private final CapabilityService capabilities;
    private final AclService aclService;
    private final NamedParameterJdbcTemplate jdbc;

    /** @param id document id; {@code checkedOutAt} is set while the reader has it checked out */
    public record DocVO(Long id, String docNumber, String name, String revision, String stateCode, LocalDateTime updatedAt,
                        LocalDateTime checkedOutAt) {
    }

    public record CheckoutVO(String kind, String code, String name, String version, LocalDateTime since, String link) {
    }

    public record MessageVO(String id, String title, String from, LocalDateTime at, boolean read, boolean acknowledged, String link) {
    }

    /**
     * @param unavailable modules whose items could not be read, so that an error does not look like "nothing to do"
     */
    public record Workbench(List<Todo> todos, List<Todo> submitted, List<CheckoutVO> checkouts, List<DocVO> docs,
                            List<MessageVO> messages, List<String> unavailable) {
    }

    public Workbench mine() {
        capabilities.requireEffective("WORKBENCH");
        long me = UserContext.get();
        List<String> failed = new ArrayList<>();
        List<Todo> todos = new ArrayList<>();
        List<Todo> submitted = new ArrayList<>();
        List<MessageVO> messages = new ArrayList<>();
        List<CheckoutVO> checkouts = new ArrayList<>();
        for (TodoSource s : sources) {
            String name = s.getClass().getSimpleName().replaceAll("\\$.*", "");
            todos.addAll(load(name, failed, () -> s.todos(me)));
            submitted.addAll(load(name, failed, () -> s.submitted(me)));
        }
        if (aclService.can(me, AclTargets.CHANGE, 0L, PermBits.READ) && capabilities.isEffective("CHANGE_CORE")) {
            load("变更单", failed, () -> changes(me, todos, submitted));
        }
        todos.addAll(load("任务", failed, () -> taskService.openAssignedTo(me, LIMIT).stream()
                .map(t -> new Todo(TodoSource.GROUP_TASK, "任务", t.taskNo(), t.title(), t.priorityLabel(),
                        t.dueDate() == null ? null : LocalDate.parse(t.dueDate().substring(0, 10)), null,
                        "/change/tasks?keyword=" + t.taskNo())).toList()));
        todos.addAll(load("文档分发", failed, () -> distributionService.myPending().stream()
                .map(d -> new Todo(TodoSource.GROUP_CONFIRM, "文档签收", d.docNumber(), d.docTitle(), "份号 " + d.copyNo(), null, d.createdAt(),
                        "/doc/distribution")).toList()));
        if (aclService.can(me, AclTargets.DOC, 0L, PermBits.UPDATE)) {
            todos.addAll(load("打印申请", failed, () -> printService.list("PENDING", null).stream()
                    .filter(p -> !Objects.equals(p.applyUserId(), String.valueOf(me))).limit(LIMIT)
                    .map(p -> new Todo(TodoSource.GROUP_APPROVAL, "打印审批", p.reqNo(), p.docNumber() + " " + p.docTitle(),
                            p.applyUserName() + " 申请 " + p.requestedCopies() + " 份", null, p.createdAt(), "/doc/print")).toList()));
        }
        submitted.addAll(load("打印申请", failed, () -> printService.mine().stream().filter(p -> "PENDING".equals(p.state()))
                .map(p -> new Todo(TodoSource.GROUP_APPROVAL, "打印审批", p.reqNo(), p.docNumber() + " " + p.docTitle(), null, null, p.createdAt(),
                        "/doc/print")).toList()));
        for (ChangeNoticeVO n : load("变更通知", failed, noticeService::mine)) {
            boolean acked = n.recipients() == null || n.recipients().stream().allMatch(r -> r.ackAt() != null);
            boolean read = n.recipients() == null || n.recipients().stream().allMatch(r -> r.readAt() != null || r.ackAt() != null);
            String link = "/change/notices?id=" + n.id();
            messages.add(new MessageVO(n.id(), n.title(), n.issuedByName(), n.issuedAt(), read, acked, link));
            if (!acked) {
                todos.add(new Todo(TodoSource.GROUP_CONFIRM, "通知确认", n.noticeNo(), n.title(), n.changeNo(), null, n.issuedAt(), link));
            }
        }
        if (aclService.can(me, AclTargets.PART, 0L, PermBits.READ)) {
            load("物料检出", failed, () -> briefingMapper.myPartCheckouts(TenantContext.get(), me, LIMIT))
                    .forEach(r -> checkouts.add(checkout("物料", r, "/parts?keyword=")));
        }
        List<DocVO> docs = List.of();
        if (aclService.can(me, AclTargets.DOC, 0L, PermBits.READ)) {
            load("文档检出", failed, () -> briefingMapper.myDocCheckouts(TenantContext.get(), me, LIMIT))
                    .forEach(r -> checkouts.add(checkout("文档", r, "/doc?keyword=")));
            docs = load("我的文档", failed, () -> docs(me));
        }
        todos.sort(BY_URGENCY);
        submitted.sort(BY_URGENCY);
        return new Workbench(todos, submitted, checkouts, docs, messages, failed.stream().distinct().toList());
    }

    /** One broken module must not take the whole page down. Missing permission is not a failure, just nothing to show. */
    private static <T> List<T> load(String module, List<String> failed, Supplier<List<T>> s) {
        try {
            return s.get();
        } catch (BizException e) {
            return List.of();
        } catch (RuntimeException e) {
            log.warn("Workbench: {} could not be read", module, e);
            failed.add(module);
            return List.of();
        }
    }

    private List<Todo> changes(long me, List<Todo> todos, List<Todo> submitted) {
        List<String> approve = List.of("SUBMITTED", "UNDER_REVIEW").stream()
                .filter(s -> changeService.allowedActions(s).contains("APPROVE")).toList();
        for (Map<String, Object> c : briefingMapper.openChanges(TenantContext.get(), me, approve, 200)) {
            String state = String.valueOf(c.get("stateCode"));
            boolean review = List.of("SUBMITTED", "UNDER_REVIEW").contains(state);
            boolean author = same(c.get("authorId"), me);
            boolean assignee = same(c.get("assigneeId"), me);
            Todo t = new Todo(review ? TodoSource.GROUP_APPROVAL : TodoSource.GROUP_TASK, review ? "变更审批" : "变更处理",
                    String.valueOf(c.get("changeNo")), String.valueOf(c.get("name")), String.valueOf(c.get("changeType")),
                    c.get("targetDate") == null ? null : LocalDate.parse(c.get("targetDate").toString().substring(0, 10)), null,
                    "/change?id=" + c.get("id"));
            if (approve.contains(state)) {
                todos.add(t);
            } else if (review && author) {
                submitted.add(t);
            } else if (!review && (assignee || author && c.get("assigneeId") == null)) {
                todos.add(t);
            }
        }
        if (!approve.isEmpty()) {
            for (ChangeVO c : changeService.pendingCountersign()) {
                todos.add(new Todo(TodoSource.GROUP_APPROVAL, "紧急变更补签", c.changeNo(), c.name(), null, c.targetDate(), c.approvedAt(),
                        "/change?id=" + c.id()));
            }
        }
        return List.of();
    }

    private static boolean same(Object id, long user) {
        return id instanceof Number n && n.longValue() == user;
    }

    private static CheckoutVO checkout(String kind, Map<String, Object> r, String link) {
        Object at = r.get("checkedOutAt");
        LocalDateTime since = at instanceof LocalDateTime t ? t : at instanceof java.sql.Timestamp t ? t.toLocalDateTime() : null;
        return new CheckoutVO(kind, String.valueOf(r.get("code")), String.valueOf(r.get("name")), String.valueOf(r.get("version")), since,
                link + java.net.URLEncoder.encode(String.valueOf(r.get("code")), java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Documents the reader created or worked on, most recent first. */
    private List<DocVO> docs(long me) {
        return jdbc.query("""
                SELECT d.id, d.doc_number, d.name, r.revision, r.state_code, MAX(i.updated_at) updated_at,
                       MAX(IF(i.checked_out = 1 AND i.checked_out_by = :me, i.checked_out_at, NULL)) checked_out_at
                  FROM doc d
                  JOIN doc_revision r ON r.doc_id = d.id AND r.latest = 1 AND r.deleted_at = 0
                  JOIN doc_iteration i ON i.doc_revision_id = r.id AND i.deleted_at = 0
                 WHERE d.tenant_id = :t AND d.deleted_at = 0
                   AND (d.created_by = :me OR i.created_by = :me OR i.checked_out_by = :me)
                 GROUP BY d.id, d.doc_number, d.name, r.revision, r.state_code
                 ORDER BY updated_at DESC LIMIT 30
                """, new MapSqlParameterSource("t", TenantContext.get()).addValue("me", me),
                (rs, n) -> new DocVO(rs.getLong("id"), rs.getString("doc_number"), rs.getString("name"), rs.getString("revision"),
                        rs.getString("state_code"), rs.getObject("updated_at", LocalDateTime.class), rs.getObject("checked_out_at", LocalDateTime.class)));
    }
}
