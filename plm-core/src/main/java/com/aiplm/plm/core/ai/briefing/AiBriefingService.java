package com.aiplm.plm.core.ai.briefing;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.CitationGuard;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.domain.AiBriefing;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.dto.DistTargetVO;
import com.aiplm.plm.core.mapper.AiBriefingMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.ChangeService;
import com.aiplm.plm.core.service.DocDistributionService;
import com.aiplm.plm.core.service.WorkTaskService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * <b>工作台每日简报</b>（docs/21 §3.4「我的工作台」：AI 每日简报 —— 待我审批、我的检出、即将超期、异常）。
 *
 * <p>「代码算、AI 讲」：
 * <ol>
 *   <li><b>事实由代码按当前用户的权限算出</b>（{@link #facts}）：待我审批的变更（按状态机规则判我有没有 APPROVE 权）、
 *       我发起 / 负责的变更、超期与即将超期（目标日期）、紧急变更待补签（CCB 才有）、我的检出（超过
 *       {@value #STALE_CHECKOUT_DAYS} 天算久未检入）、待我签收的受控副本、AI 审阅队列。
 *       某个域没权限或能力没开 → 那一节不出现，不报错；</li>
 *   <li><b>AI 只把这些排出轻重缓急写成几句话</b>。不给工具；引用的编码过 {@link CitationGuard}；</li>
 *   <li><b>事实为空不调模型</b>（没有待办就不花钱）；模型不可用时给代码拼的简报；</li>
 *   <li><b>同人同日同事实复用缓存</b>（{@code ai_briefing}）：打开工作台十次只花一次额度；事实一变哈希就变，自动重写。</li>
 * </ol>
 */
@Service
public class AiBriefingService {

    public static final String CAP = "AI_BRIEFING";
    public static final String OP = "WORKBENCH_BRIEFING";
    public static final String PV = "ai-briefing@4";
    public static final String SRC_AI = "AI";
    public static final String SRC_CODE = "CODE";

    static final int STALE_CHECKOUT_DAYS = 7;
    static final int DUE_SOON_DAYS = 3;
    private static final int LIST_LIMIT = 20;
    private static final int MAX_TOKENS = 3000;
    private static final List<String> APPROVE_STATES = List.of("SUBMITTED", "UNDER_REVIEW");

    /**
     * @3（2026-10-21 评测 B2）：无紧急事项时模型会把空类别逐个否定一遍（"没有超期、没有待补签……"），
     * 读者要先读完一串"没有"才看到正事 —— 第 4 条改为连否定句也不许写。
     * @4（临时任务）：派给我的任务进简报，超期 / 即将到期的任务与同级的变更并列排序。
     */
    static final String PROMPT = """
            你是 PLM 系统工作台上的每日简报助手。用户消息里是系统**计算出的**当前用户今天的待办事实（JSON）。
            请写一段 3~6 句的中文简报，直接对用户说（用"你"），要求：
            1. 按轻重缓急排序：已超期（overdue 变更、overdueTasks 任务）> 紧急变更待补签 > 待你审批 > 即将超期（dueSoon 变更、dueSoonTasks 任务）> 派给你的其他任务（myTasks）> 久未检入的检出 > 待签收的受控副本 > AI 审阅队列。
            2. "待补签"只能讲 countersignPending 清单里的单；其他单上的 emergencyFastTrack 只表示走过紧急快车道，不等于待补签。
            3. 每类给出数量；点名最要紧的 1~3 个对象，编码写成 [[编码]]，且只能用 JSON 里出现过的编码。
            4. 只能依据给出的 JSON，不得推测原因、责任人或 JSON 里没有的事项。JSON 里没有的类别一个字都不要提，也不要写"没有超期 / 没有待补签"这类否定句。
            5. 不要替用户做审批决定，不要输出 JSON，不要复述这些规则。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AiConversationRunner runner;
    private final ChangeService changeService;
    private final DocDistributionService distributionService;
    private final DraftService draftService;
    private final WorkTaskService taskService;
    private final AiBriefingMapper briefingMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public AiBriefingService(CapabilityService capabilityService, AutonomyService autonomyService,
                             AclService aclService, AiConversationRunner runner, ChangeService changeService,
                             DocDistributionService distributionService, DraftService draftService,
                             WorkTaskService taskService, AiBriefingMapper briefingMapper, AuditService auditService,
                             ObjectMapper objectMapper) {
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.runner = runner;
        this.changeService = changeService;
        this.distributionService = distributionService;
        this.draftService = draftService;
        this.taskService = taskService;
        this.briefingMapper = briefingMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /**
     * @param facts    代码算的事实（权威，前端据此渲染待办清单）
     * @param source   AI = 模型写的 / CODE = 代码拼的（无待办、模型不可用、AI 写空）
     * @param cached   true = 复用了今天同一份事实的简报，没有调模型
     */
    public record Briefing(String date, boolean degraded, String degradeReason, String text, String source,
                           boolean cached, boolean empty, Map<String, Object> facts,
                           List<CitationGuard.Citation> citations, List<String> blockedCodes, String modelRef,
                           String promptVersion, long durationMs) {
    }

    /**
     * Builds the daily briefing for the current user. All facts come from queries under the user's
     * own permissions; the model only writes the text. The result is cached per user, day and fact
     * hash.
     */
    public Briefing briefing(boolean refresh) {
        capabilityService.requireEffective(CAP);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();
        LocalDate today = LocalDate.now();
        long t0 = System.nanoTime();

        Map<String, String> evidence = new LinkedHashMap<>();
        Map<String, String> kinds = new LinkedHashMap<>();
        Map<String, Object> facts = facts(tenantId, userId, today, evidence, kinds);
        boolean empty = isEmpty(facts);
        String factsJson = json(facts);
        // 提示词换版本也算"事实变了"：不拿旧版提示词写的简报冒充新版
        String hash = sha256(PV + "\n" + factsJson);

        if (empty) {
            return new Briefing(today.toString(), false, null, "今天没有需要你处理的待办。", SRC_CODE, false, true,
                    facts, List.of(), List.of(), null, PV, (System.nanoTime() - t0) / 1_000_000);
        }
        // ---- 缓存：同人同日同事实 ----
        AiBriefing hit = briefingMapper.selectOne(Wrappers.<AiBriefing>lambdaQuery()
                .eq(AiBriefing::getTenantId, tenantId).eq(AiBriefing::getUserId, userId)
                .eq(AiBriefing::getBriefDate, today).eq(AiBriefing::getFactsHash, hash).last("LIMIT 1"));
        if (hit != null && !refresh) {
            CitationGuard.Verified v = CitationGuard.verify(hit.getBriefText(), evidence, kinds);
            return new Briefing(today.toString(), false, null, v.text(), SRC_AI, true, false, facts, v.citations(),
                    v.blocked(), hit.getModelRef(), hit.getPromptVersion(), (System.nanoTime() - t0) / 1_000_000);
        }

        int level = autonomyService.levelOf(OP);
        String sessionId = UUID.randomUUID().toString();
        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(PROMPT,
                "今天是 " + today + "。我的待办事实：\n" + factsJson, List.of(), sessionId, PV, null,
                LlmGateway.LEVEL_INTERNAL, 1, MAX_TOKENS));
        boolean degraded = o.degradeReason() != null;
        CitationGuard.Verified v = CitationGuard.verify(degraded ? null : o.answer(), evidence, kinds);
        String text = v.text();
        String source = SRC_AI;
        if (degraded || !StringUtils.hasText(text)) {
            text = template(facts);
            source = SRC_CODE;
        } else {
            if (hit != null) {
                briefingMapper.deleteById(hit.getId());
            }
            AiBriefing b = new AiBriefing();
            b.setTenantId(tenantId);
            b.setUserId(userId);
            b.setBriefDate(today);
            b.setFactsHash(hash);
            b.setFactsJson(factsJson);
            // 存的是模型原文（未替换拦截占位）：读取时按当时的事实重新过一遍 CitationGuard
            b.setBriefText(o.answer());
            b.setModelRef(o.modelRef());
            b.setPromptVersion(PV);
            b.setCreatedBy(userId);
            try {
                briefingMapper.insert(b);
            } catch (DuplicateKeyException ignore) {
                // 并发打开工作台：另一个请求先写了同一份 —— 两份都是对同一事实的简报，留哪份都行
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        ObjectNode after = objectMapper.createObjectNode();
        after.put("factsHash", hash);
        after.put("source", source);
        after.put("refresh", refresh);
        after.set("blocked", objectMapper.valueToTree(v.blocked()));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_READ, "AI_" + OP,
                AclTargets.SYS, userId, null, null, after.toString(), !degraded, o.degradeReason(), (int) ms,
                null, null, o.modelRef(), PV, level, sessionId));
        return new Briefing(today.toString(), degraded,
                degraded ? o.degradeReason() + "。下面是系统按待办事实拼的简报" : null,
                text, source, false, false, facts, v.citations(), v.blocked(), o.modelRef(), PV, ms);
    }

    // ==================================================================
    // 事实（代码算）
    // ==================================================================

    /**
     * Collects everything the briefing may mention. Each section is skipped when the user lacks
     * permission or the capability is off. {@code evidence} and {@code kinds} receive the codes that
     * the text is allowed to cite.
     */
    Map<String, Object> facts(long tenantId, long userId, LocalDate today, Map<String, String> evidence,
                              Map<String, String> kinds) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("date", today.toString());

        // ---- 变更：待我审批 / 我的变更 / 超期 ----
        if (can(userId, AclTargets.CHANGE) && capabilityService.isEffective("CHANGE_CORE")) {
            List<String> approveStates = APPROVE_STATES.stream()
                    .filter(s -> safe(() -> changeService.allowedActions(s), List.<String>of()).contains("APPROVE"))
                    .toList();
            List<Map<String, Object>> toApprove = new ArrayList<>();
            List<Map<String, Object>> mine = new ArrayList<>();
            List<Map<String, Object>> overdue = new ArrayList<>();
            List<Map<String, Object>> dueSoon = new ArrayList<>();
            for (Map<String, Object> c : briefingMapper.openChanges(tenantId, userId, approveStates, 200)) {
                String state = str(c.get("stateCode"));
                boolean approve = approveStates.contains(state);
                boolean own = Objects.equals(toLong(c.get("authorId")), userId)
                        || Objects.equals(toLong(c.get("assigneeId")), userId);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("changeNo", c.get("changeNo"));
                m.put("name", c.get("name"));
                m.put("changeType", c.get("changeType"));
                m.put("state", state);
                if (c.get("priority") != null) {
                    m.put("priority", c.get("priority"));
                }
                if (truthy(c.get("emergency"))) {
                    // ★ 只说明"走过紧急快车道"，不等于"待补签"：待补签以 countersignPending 清单为准。
                    //   真实模型实测过把 emergency=true 讲成"需要你补签"（2026-10-20 冒烟），所以字段名就写明白
                    m.put("emergencyFastTrack", true);
                }
                LocalDate due = toDate(c.get("targetDate"));
                if (due != null) {
                    m.put("targetDate", due.toString());
                    int days = (int) ChronoUnit.DAYS.between(today, due); // int：long 会被全局序列化成字符串（前端 id 精度规则），天数不该是字符串
                    if (days < 0) {
                        m.put("overdueDays", -days);
                        overdue.add(m);
                    } else if (days <= DUE_SOON_DAYS) {
                        m.put("dueInDays", days);
                        dueSoon.add(m);
                    }
                }
                if (approve) {
                    toApprove.add(m);
                } else if (own) {
                    m.put("myRole", Objects.equals(toLong(c.get("assigneeId")), userId) ? "负责人" : "发起人");
                    mine.add(m);
                }
                cite(evidence, kinds, str(c.get("changeNo")), str(c.get("name")), AiConversationRunner.KIND_CHANGE);
            }
            putList(f, "toApprove", toApprove);
            putList(f, "myChanges", mine);
            putList(f, "overdue", overdue);
            putList(f, "dueSoon", dueSoon);
            if (!approveStates.isEmpty()) {
                List<ChangeVO> cs = safe(changeService::pendingCountersign, List.<ChangeVO>of());
                List<Map<String, Object>> cl = new ArrayList<>();
                for (ChangeVO c : cs) {
                    cl.add(Map.of("changeNo", c.changeNo(), "name", String.valueOf(c.name())));
                    cite(evidence, kinds, c.changeNo(), c.name(), AiConversationRunner.KIND_CHANGE);
                }
                putList(f, "countersignPending", cl);
            }
        }

        // ---- 我的检出 ----
        List<Map<String, Object>> co = new ArrayList<>();
        if (can(userId, AclTargets.PART)) {
            for (Map<String, Object> r : briefingMapper.myPartCheckouts(tenantId, userId, LIST_LIMIT)) {
                co.add(checkout(r, "物料", today));
                cite(evidence, kinds, str(r.get("code")), str(r.get("name")), AiConversationRunner.KIND_PART);
            }
        }
        if (can(userId, AclTargets.DOC)) {
            for (Map<String, Object> r : briefingMapper.myDocCheckouts(tenantId, userId, LIST_LIMIT)) {
                co.add(checkout(r, "文档", today));
                cite(evidence, kinds, str(r.get("code")), str(r.get("name")), AiConversationRunner.KIND_DOC);
            }
        }
        putList(f, "myCheckouts", co);
        int stale = (int) co.stream().filter(m -> Boolean.TRUE.equals(m.get("stale"))).count();
        if (stale > 0) {
            f.put("staleCheckoutCount", stale);
        }

        // ---- 派给我的临时任务：超期 / 即将到期 / 其他（截止日含当天，所以"今天到期"是 dueInDays=0，不是超期）----
        List<Map<String, Object>> overdueTasks = new ArrayList<>();
        List<Map<String, Object>> dueSoonTasks = new ArrayList<>();
        List<Map<String, Object>> myTasks = new ArrayList<>();
        for (WorkTaskService.TaskVO t : safe(() -> taskService.openAssignedTo(userId, 200), List.<WorkTaskService.TaskVO>of())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("taskNo", t.taskNo());
            m.put("title", t.title());
            m.put("state", t.stateCode());
            m.put("priority", t.priority());
            if (t.dueDate() != null) {
                m.put("dueDate", t.dueDate());
            }
            if (t.overdueDays() != null) {
                m.put("overdueDays", t.overdueDays());
                overdueTasks.add(m);
            } else if (t.dueInDays() != null && t.dueInDays() <= DUE_SOON_DAYS) {
                m.put("dueInDays", t.dueInDays());
                dueSoonTasks.add(m);
            } else {
                myTasks.add(m);
            }
            cite(evidence, kinds, t.taskNo(), t.title(), AiConversationRunner.KIND_TASK);
        }
        putList(f, "overdueTasks", overdueTasks);
        putList(f, "dueSoonTasks", dueSoonTasks);
        putList(f, "myTasks", myTasks);

        // ---- 待我签收的受控副本 ----
        List<DistTargetVO> acks = safe(distributionService::myPending, List.<DistTargetVO>of());
        List<Map<String, Object>> al = new ArrayList<>();
        for (DistTargetVO t : acks) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("docNumber", t.docNumber());
            m.put("title", t.docTitle());
            m.put("copyNo", t.copyNo());
            al.add(m);
            cite(evidence, kinds, t.docNumber(), t.docTitle(), AiConversationRunner.KIND_DOC);
        }
        putList(f, "toAcknowledge", al);

        // ---- AI 审阅队列（只数我有资格处理的）----
        if (capabilityService.isEffective("AI_CORE")) {
            int pending = safe(() -> draftService.queue(null, 100), List.<DraftService.DraftVO>of()).size();
            int review = safe(() -> draftService.queue("REVIEW", 100), List.<DraftService.DraftVO>of()).size();
            if (pending > 0) {
                f.put("aiDraftsToConfirm", pending);
            }
            if (review > 0) {
                f.put("aiSamplesToReview", review);
            }
        }
        return f;
    }

    private static boolean isEmpty(Map<String, Object> f) {
        return f.size() <= 1; // 只有 date
    }

    /** One checked-out object, marked {@code stale} when it has been held too long. */
    private static Map<String, Object> checkout(Map<String, Object> r, String kind, LocalDate today) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", r.get("code"));
        m.put("name", r.get("name"));
        m.put("kind", kind);
        m.put("version", r.get("version"));
        LocalDateTime at = toDateTime(r.get("checkedOutAt"));
        if (at != null) {
            int days = (int) ChronoUnit.DAYS.between(at.toLocalDate(), today);
            m.put("heldDays", days);
            if (days > STALE_CHECKOUT_DAYS) {
                m.put("stale", true);
            }
        }
        return m;
    }

    /** 模型不可用时：代码按同样的轻重缓急拼几行 */
    @SuppressWarnings("unchecked")
    static String template(Map<String, Object> f) {
        StringBuilder sb = new StringBuilder();
        line(sb, (List<Map<String, Object>>) f.get("overdue"), "已超期", "changeNo");
        line(sb, (List<Map<String, Object>>) f.get("overdueTasks"), "已超期的任务", "taskNo");
        line(sb, (List<Map<String, Object>>) f.get("countersignPending"), "紧急变更待补签", "changeNo");
        line(sb, (List<Map<String, Object>>) f.get("toApprove"), "待你审批", "changeNo");
        line(sb, (List<Map<String, Object>>) f.get("dueSoon"), DUE_SOON_DAYS + " 天内到期", "changeNo");
        line(sb, (List<Map<String, Object>>) f.get("dueSoonTasks"), DUE_SOON_DAYS + " 天内到期的任务", "taskNo");
        line(sb, (List<Map<String, Object>>) f.get("myChanges"), "你发起或负责的变更", "changeNo");
        line(sb, (List<Map<String, Object>>) f.get("myTasks"), "派给你的其他任务", "taskNo");
        List<Map<String, Object>> co = (List<Map<String, Object>>) f.get("myCheckouts");
        if (co != null) {
            List<Map<String, Object>> stale = co.stream().filter(m -> Boolean.TRUE.equals(m.get("stale"))).toList();
            line(sb, co, "你检出中的对象", "code");
            if (!stale.isEmpty()) {
                line(sb, stale, "其中超过 " + STALE_CHECKOUT_DAYS + " 天未检入", "code");
            }
        }
        line(sb, (List<Map<String, Object>>) f.get("toAcknowledge"), "待你签收的受控副本", "docNumber");
        if (f.get("aiDraftsToConfirm") != null) {
            sb.append("· AI 草稿待你确认 ").append(f.get("aiDraftsToConfirm")).append(" 份\n");
        }
        if (f.get("aiSamplesToReview") != null) {
            sb.append("· AI 已执行、被抽中待复核 ").append(f.get("aiSamplesToReview")).append(" 份\n");
        }
        return sb.toString().strip();
    }

    private static void line(StringBuilder sb, List<Map<String, Object>> list, String label, String codeKey) {
        if (list == null || list.isEmpty()) {
            return;
        }
        sb.append("· ").append(label).append(" ").append(list.size()).append(" 项：");
        int n = 0;
        for (Map<String, Object> m : list) {
            if (n++ == 3) {
                sb.append(" 等");
                break;
            }
            sb.append(n > 1 ? "、" : "").append("[[").append(m.get(codeKey)).append("]]");
        }
        sb.append('\n');
    }

    // ==================================================================
    // 小工具
    // ==================================================================

    private boolean can(long userId, String target) {
        return aclService.can(userId, target, 0L, PermBits.READ);
    }

    /** 某一节取不到（能力关 / 没权限）就当没有，不让整份简报失败 */
    private static <T> T safe(java.util.function.Supplier<T> s, T fallback) {
        try {
            return s.get();
        } catch (BizException e) {
            return fallback;
        }
    }

    private static void putList(Map<String, Object> f, String key, List<Map<String, Object>> list) {
        if (!list.isEmpty()) {
            f.put(key, list.size() > LIST_LIMIT ? list.subList(0, LIST_LIMIT) : list);
            if (list.size() > LIST_LIMIT) {
                f.put(key + "Total", list.size());
            }
        }
    }

    private static void cite(Map<String, String> evidence, Map<String, String> kinds, String code, String name,
                             String kind) {
        if (StringUtils.hasText(code)) {
            evidence.putIfAbsent(code, name);
            kinds.putIfAbsent(code, kind);
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Long toLong(Object o) {
        return o instanceof Number n ? n.longValue() : o == null ? null : Long.valueOf(String.valueOf(o));
    }

    private static boolean truthy(Object o) {
        return o instanceof Boolean b ? b : o instanceof Number n && n.intValue() != 0;
    }

    private static LocalDate toDate(Object o) {
        if (o instanceof LocalDate d) {
            return d;
        }
        if (o instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        if (o instanceof LocalDateTime t) {
            return t.toLocalDate();
        }
        return o == null ? null : LocalDate.parse(String.valueOf(o).substring(0, 10));
    }

    private static LocalDateTime toDateTime(Object o) {
        if (o instanceof LocalDateTime t) {
            return t;
        }
        if (o instanceof java.sql.Timestamp t) {
            return t.toLocalDateTime();
        }
        return o == null ? null : LocalDateTime.parse(String.valueOf(o).replace(' ', 'T'));
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
