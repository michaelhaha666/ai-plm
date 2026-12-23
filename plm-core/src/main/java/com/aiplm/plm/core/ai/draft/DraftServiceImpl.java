package com.aiplm.plm.core.ai.draft;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.domain.AiDraft;
import com.aiplm.plm.core.mapper.AiDraftMapper;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Life cycle of AI drafts: create, confirm or reject, execute and undo. The registered {@code
 * DraftAction} of the operation does the actual business write.
 */
@Slf4j
@Service
public class DraftServiceImpl implements DraftService {

    /** 草稿有效期。过期不能再确认：一周前的提议所依据的情况，多半已经不是现在的情况 */
    private static final int TTL_DAYS = 7;
    private static final int MAX_QUEUE = 200;

    public static final String AUDIT_DRAFT_CREATE = "AI_DRAFT_CREATE";
    public static final String AUDIT_DRAFT_REJECT = "AI_DRAFT_REJECT";
    public static final String AUDIT_UNDO = "AI_DRAFT_UNDO";
    public static final String AUDIT_REVIEW = "AI_DRAFT_REVIEW";
    /** 队列查询的伪状态：L3 已执行、被抽中、待复核 */
    public static final String QUEUE_REVIEW = "REVIEW";
    private static final String REVIEW_PENDING = "PENDING";
    private static final String REVIEW_PASS = "PASS";
    private static final String REVIEW_FAIL = "FAIL";

    private final Map<String, DraftAction> actions = new LinkedHashMap<>();
    private final AiDraftMapper draftMapper;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AuditService auditService;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;

    public DraftServiceImpl(Collection<DraftAction> beans, AiDraftMapper draftMapper,
                            AutonomyService autonomyService, AclService aclService, AuditService auditService,
                            TransactionTemplate tx, ObjectMapper objectMapper) {
        for (DraftAction a : beans) {
            if (actions.put(a.opCode(), a) != null) {
                throw new IllegalStateException("DraftAction 重复登记：" + a.opCode());
            }
        }
        this.draftMapper = draftMapper;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.auditService = auditService;
        this.tx = tx;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 起草

    @Override
    public DraftVO draft(String opCode, JsonNode payload, DraftContext ctx) {
        DraftAction action = requireAction(opCode);
        int level = autonomyService.levelOf(opCode);
        if (level < AutonomyService.L2_DRAFT_CONFIRM) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION, opCode + " 当前自治级别为 L" + level
                    + "，AI 不得为它起草写操作（L2 起才允许起草-确认）");
        }
        long userId = UserContext.get();
        aclService.requireDomainPerm(userId, action.aclTarget(), action.requiredPerm());
        if (payload == null || !payload.isObject()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "草稿参数必须是 JSON 对象");
        }

        DraftAction.Prepared p = action.prepare(payload, ctx == null ? null : ctx.sourceText());

        if (level >= AutonomyService.L3_EXECUTE_SAMPLED) {
            if (action.undoable()) {
                return executeDirect(action, opCode, payload, p, level, ctx, userId);
            }
            // 级别配成了 L3，但动作本身撤销不了：不静默执行，仍按 L2 等人确认
            log.warn("{} 级别为 L{}，但动作不可撤销，按 L2 起草", opCode, level);
        }

        AiDraft d = new AiDraft();
        d.setTenantId(TenantContext.get());
        d.setOpCode(opCode);
        d.setStatus(STATUS_PENDING);
        d.setTargetType(action.aclTarget());
        d.setTargetId(p.targetId());
        d.setTargetName(p.targetName());
        d.setSummary(cut(p.summary(), 500));
        d.setPayloadJson(payload.toString());
        d.setModified(false);
        d.setBeforeJson(json(p.before()));
        d.setPreviewJson(json(p.preview()));
        // 快照的是"起草这一刻"的级别；之后级别再变，不影响这份草稿要不要人确认 —— 它已经在等人了
        d.setAutonomyLevel(level);
        if (ctx != null) {
            d.setAiSessionId(ctx.aiSessionId());
            d.setModelRef(ctx.modelRef());
            d.setPromptVersion(ctx.promptVersion());
        }
        d.setExpiresAt(LocalDateTime.now().plusDays(TTL_DAYS));
        d.setCreatedBy(userId);
        draftMapper.insert(d);

        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_DRAFT, AUDIT_DRAFT_CREATE,
                action.aclTarget(), p.targetId(), p.targetName(), null,
                json(Map.of("draftId", String.valueOf(d.getId()), "opCode", opCode, "summary", d.getSummary())),
                true, null, null, null, ctx == null ? null : ctx.apiKeyId(),
                d.getModelRef(), d.getPromptVersion(), level, d.getAiSessionId()));
        return toVO(draftMapper.selectById(d.getId()));
    }

    // ------------------------------------------------------------------ L3：直接执行

    /**
     * L3：AI 直接执行。草稿行与业务写在<b>同一个事务</b>里 —— 业务被拒（不是你检出的…）就整体回滚，
     * 不留一行"EXECUTED 却什么都没做"的记录；成功则草稿行就是这次执行的凭据（撤销、抽检都靠它）。
     */
    private DraftVO executeDirect(DraftAction action, String opCode, JsonNode payload, DraftAction.Prepared p,
                                  int level, DraftContext ctx, long userId) {
        boolean sampled = ThreadLocalRandom.current().nextDouble() < autonomyService.sampleRateOf(opCode).doubleValue();
        Long[] id = new Long[1];
        tx.executeWithoutResult(status -> {
            AiDraft d = new AiDraft();
            d.setTenantId(TenantContext.get());
            d.setOpCode(opCode);
            d.setStatus(STATUS_EXECUTED);
            d.setTargetType(action.aclTarget());
            d.setTargetId(p.targetId());
            d.setTargetName(p.targetName());
            d.setSummary(cut(p.summary(), 500));
            d.setPayloadJson(payload.toString());
            d.setFinalPayloadJson(payload.toString());
            d.setModified(false);
            d.setBeforeJson(json(p.before()));
            d.setPreviewJson(json(p.preview()));
            d.setAutonomyLevel(level);
            d.setSampled(sampled);
            d.setReviewState(sampled ? REVIEW_PENDING : null);
            d.setDecidedAt(LocalDateTime.now());
            if (ctx != null) {
                d.setAiSessionId(ctx.aiSessionId());
                d.setModelRef(ctx.modelRef());
                d.setPromptVersion(ctx.promptVersion());
            }
            // 已执行的不会过期：过期只对"还在等人"的草稿有意义
            d.setExpiresAt(LocalDateTime.now().plusDays(TTL_DAYS));
            d.setCreatedBy(userId);
            draftMapper.insert(d);
            id[0] = d.getId();
            try (var scope = auditService.scope()) {
                long t0 = System.nanoTime();
                Map<String, Object> result = action.apply(payload);
                action.afterApplied(d.getId(), result);
                Map<String, String> after = action.snapshot(payload);
                draftMapper.update(null, Wrappers.<AiDraft>lambdaUpdate()
                        .set(AiDraft::getAfterJson, json(after))
                        .set(result != null && !result.isEmpty(), AiDraft::getResultJson, json(result))
                        .eq(AiDraft::getId, d.getId()));
                // ★ actor=AI、ai_mode=EXECUTE、confirmed_by 为空：这一次没有人点确认，审计必须如实反映
                auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_EXECUTE,
                        opCode, action.aclTarget(), p.targetId(), p.targetName(), d.getBeforeJson(),
                        json(Map.of("draftId", String.valueOf(d.getId()), "payload", payload,
                                "after", after, "sampled", sampled)),
                        true, null, (int) ((System.nanoTime() - t0) / 1_000_000), null,
                        ctx == null ? null : ctx.apiKeyId(),
                        d.getModelRef(), d.getPromptVersion(), level, d.getAiSessionId()));
            }
        });
        return get(id[0]);
    }

    // ------------------------------------------------------------------ L3：撤销 / 抽检

    @Override
    public DraftVO undo(Long draftId, String reason) {
        if (!StringUtils.hasText(reason)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "撤销 AI 的执行必须写理由 —— 撤销率是自动降级的证据，没有理由的撤销无法复盘");
        }
        AiDraft d = requireExecuted(draftId);
        DraftAction action = requireAction(d.getOpCode());
        long userId = UserContext.get();
        aclService.require(userId, action.aclTarget(), d.getTargetId() == null ? 0L : d.getTargetId(),
                action.requiredPerm());
        doUndo(d, action, userId, reason.trim(), null);
        checkDemote(d.getOpCode());
        return get(d.getId());
    }

    @Override
    public DraftVO review(Long draftId, boolean pass, String comment) {
        AiDraft d = requireDraft(draftId);
        if (!REVIEW_PENDING.equals(d.getReviewState())) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID,
                    "这条执行不在待复核状态（当前：" + (d.getReviewState() == null ? "未被抽中" : d.getReviewState()) + "）");
        }
        DraftAction action = requireAction(d.getOpCode());
        long userId = UserContext.get();
        aclService.require(userId, action.aclTarget(), d.getTargetId() == null ? 0L : d.getTargetId(),
                action.requiredPerm());
        if (pass) {
            int n = draftMapper.update(null, Wrappers.<AiDraft>lambdaUpdate()
                    .set(AiDraft::getReviewState, REVIEW_PASS)
                    .set(AiDraft::getReviewedBy, userId)
                    .set(AiDraft::getReviewedAt, LocalDateTime.now())
                    .eq(AiDraft::getId, d.getId())
                    .eq(AiDraft::getReviewState, REVIEW_PENDING));
            if (n != 1) {
                throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "已被别人复核过");
            }
            auditService.record(new AuditEntry(AuditService.ACTOR_HUMAN, null, AUDIT_REVIEW, action.aclTarget(),
                    d.getTargetId(), d.getTargetName(), null,
                    json(Map.of("draftId", String.valueOf(d.getId()), "verdict", REVIEW_PASS,
                            "comment", comment == null ? "" : comment)),
                    true, null, null, null, null, d.getModelRef(), d.getPromptVersion(), d.getAutonomyLevel(),
                    d.getAiSessionId()));
            return get(d.getId());
        }
        if (!StringUtils.hasText(comment)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "复核不通过必须写明 AI 哪里做错了（这是改提示词与评测集的原料）");
        }
        if (!STATUS_EXECUTED.equals(d.getStatus())) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "这条执行已被撤销过，无需再判不通过");
        }
        // 不通过 = 撤销 + 记 FAIL（同一个事务里，见 doUndo 的 reviewVerdict）
        doUndo(d, action, userId, "抽检不通过：" + comment.trim(), REVIEW_FAIL);
        checkDemote(d.getOpCode());
        return get(d.getId());
    }

    /**
     * 撤销的公共部分。
     *
     * <p>★ 撤销前先比"现状 vs 执行后快照"：AI 执行之后有人又改过这个对象，
     * 直接恢复到执行前就会把人的改动一起抹掉 —— 宁可拒绝撤销、让人手工处理。
     */
    private void doUndo(AiDraft d, DraftAction action, long userId, String reason, String reviewVerdict) {
        JsonNode payload = readTree(d.getFinalPayloadJson() != null ? d.getFinalPayloadJson() : d.getPayloadJson());
        Map<String, String> now = action.snapshot(payload);
        if (!Objects.equals(readTree(json(now)), readTree(d.getAfterJson()))) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "AI 执行之后该对象又被修改过（执行后："
                    + d.getAfterJson() + "；现在：" + json(now) + "），一键撤销会抹掉后来的改动，已拒绝 —— 请人工核对后手工改回");
        }
        Map<String, String> before = readStringMap(d.getBeforeJson());
        tx.executeWithoutResult(status -> {
            int n = draftMapper.update(null, Wrappers.<AiDraft>lambdaUpdate()
                    .set(AiDraft::getStatus, STATUS_UNDONE)
                    .set(AiDraft::getUndoneBy, userId)
                    .set(AiDraft::getUndoneAt, LocalDateTime.now())
                    .set(AiDraft::getUndoReason, cut(reason, 500))
                    .set(reviewVerdict != null, AiDraft::getReviewState, reviewVerdict)
                    .set(reviewVerdict != null, AiDraft::getReviewedBy, userId)
                    .set(reviewVerdict != null, AiDraft::getReviewedAt, LocalDateTime.now())
                    .eq(AiDraft::getId, d.getId())
                    .eq(AiDraft::getStatus, STATUS_EXECUTED));
            if (n != 1) {
                throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "已被撤销过");
            }
            try (var scope = auditService.scope()) {
                action.undo(payload, before);
                // 撤销是人的决定：actor=HUMAN；被撤销的那次 AI 执行由 draftId 关联
                auditService.record(new AuditEntry(AuditService.ACTOR_HUMAN, null, AUDIT_UNDO, action.aclTarget(),
                        d.getTargetId(), d.getTargetName(), d.getAfterJson(),
                        json(Map.of("draftId", String.valueOf(d.getId()), "restored", before, "reason", reason)),
                        true, null, null, null, null, d.getModelRef(), d.getPromptVersion(), d.getAutonomyLevel(),
                        d.getAiSessionId()));
            }
        });
    }

    /**
     * 出错自动降级（docs/21 §3.6 规则 3）：最近 window 次 L3 执行里撤销占比超过阈值 → 降回 L2。
     * 规则为 NULL（尚未量本底）时不降 —— 机制在位，阈值等数据（坑 21）。
     */
    private void checkDemote(String opCode) {
        String rule = autonomyService.demoteRuleOf(opCode);
        if (!StringUtils.hasText(rule)) {
            return;
        }
        JsonNode r = readTree(rule);
        int window = Math.max(1, r.path("window").asInt(20));
        int minSamples = Math.max(1, r.path("minSamples").asInt(5));
        double maxUndoRate = r.path("maxUndoRate").asDouble(1.0);
        List<AiDraft> recent = draftMapper.selectList(Wrappers.<AiDraft>lambdaQuery()
                .eq(AiDraft::getTenantId, TenantContext.get())
                .eq(AiDraft::getOpCode, opCode)
                .in(AiDraft::getStatus, STATUS_EXECUTED, STATUS_UNDONE)
                .orderByDesc(AiDraft::getCreatedAt)
                .orderByDesc(AiDraft::getId)
                .last("LIMIT " + window));
        long undone = recent.stream().filter(x -> STATUS_UNDONE.equals(x.getStatus())).count();
        if (recent.size() < minSamples) {
            return;
        }
        double rate = (double) undone / recent.size();
        if (rate > maxUndoRate) {
            autonomyService.autoDemote(opCode,
                    String.format("最近 %d 次 L3 执行撤销 %d 次（%.0f%%），超过阈值 %.0f%%",
                            recent.size(), undone, rate * 100, maxUndoRate * 100),
                    Map.of("samples", recent.size(), "undone", undone, "rate", rate, "threshold", maxUndoRate));
        }
    }

    private AiDraft requireExecuted(Long id) {
        AiDraft d = requireDraft(id);
        if (!STATUS_EXECUTED.equals(d.getStatus())) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID,
                    "只有 AI 已直接执行（EXECUTED）的记录能撤销，当前为 " + d.getStatus()
                            + (STATUS_CONFIRMED.equals(d.getStatus()) ? "（L2 确认过的操作由确认人负责，请走正常修改流程）" : ""));
        }
        return d;
    }

    private Map<String, String> readStringMap(String json) {
        try {
            return json == null ? Map.of() : objectMapper.readValue(json,
                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {
                    });
        } catch (Exception e) {
            throw new IllegalStateException("执行前快照无法解析：" + e.getMessage(), e);
        }
    }

    // ------------------------------------------------------------------ 确认

    @Override
    public DraftVO confirm(Long draftId, JsonNode editedPayload) {
        AiDraft d = requirePending(draftId);
        DraftAction action = requireAction(d.getOpCode());
        long userId = UserContext.get();
        aclService.require(userId, action.aclTarget(), d.getTargetId() == null ? 0L : d.getTargetId(),
                action.requiredPerm());

        JsonNode original = readTree(d.getPayloadJson());
        JsonNode finalPayload = editedPayload == null || editedPayload.isNull() ? original : editedPayload;
        boolean modified = !finalPayload.equals(original);

        // 陈旧检测：用 AI 起草时的参数重算"执行前快照"，与起草时存下的比
        Map<String, String> beforeNow = action.prepare(original, null).before();
        if (!Objects.equals(readTree(json(beforeNow)), readTree(d.getBeforeJson()))) {
            finish(d.getId(), STATUS_STALE, userId, "草稿等待期间目标已被修改（起草时："
                    + d.getBeforeJson() + "；现在：" + json(beforeNow) + "），为免覆盖他人改动已作废，请重新起草");
            return get(d.getId());
        }
        if (modified) {
            // 人改过的参数同样要过一遍校验，不能因为"是人改的"就绕过
            action.prepare(finalPayload, null);
        }

        try {
            tx.executeWithoutResult(status -> {
                // CAS 抢占：并发的两次确认只有一个能把 PENDING 改走（坑 2）
                int claimed = draftMapper.update(null, Wrappers.<AiDraft>lambdaUpdate()
                        .set(AiDraft::getStatus, STATUS_CONFIRMED)
                        .set(AiDraft::getConfirmedBy, userId)
                        .set(AiDraft::getDecidedAt, LocalDateTime.now())
                        .set(AiDraft::getFinalPayloadJson, finalPayload.toString())
                        .set(AiDraft::getModified, modified)
                        .set(AiDraft::getUpdatedBy, userId)
                        .eq(AiDraft::getId, d.getId())
                        .eq(AiDraft::getStatus, STATUS_PENDING));
                if (claimed != 1) {
                    throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "草稿已被处理，不能重复确认");
                }
                // 最外层作用域记 AI：领域服务内部的 HUMAN 记录被抑制 —— 谁在最外层就算谁做的
                try (var scope = auditService.scope()) {
                    long t0 = System.nanoTime();
                    Map<String, Object> result = action.apply(finalPayload);
                    action.afterApplied(d.getId(), result);
                    if (result != null && !result.isEmpty()) {
                        draftMapper.update(null, Wrappers.<AiDraft>lambdaUpdate()
                                .set(AiDraft::getResultJson, json(result))
                                .eq(AiDraft::getId, d.getId()));
                    }
                    auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_DRAFT,
                            d.getOpCode(), action.aclTarget(), d.getTargetId(), d.getTargetName(),
                            d.getBeforeJson(),
                            json(Map.of("draftId", String.valueOf(d.getId()), "payload", finalPayload,
                                    "modified", modified)),
                            true, null, (int) ((System.nanoTime() - t0) / 1_000_000), userId, null,
                            d.getModelRef(), d.getPromptVersion(), d.getAutonomyLevel(), d.getAiSessionId()));
                }
            });
        } catch (BizException e) {
            // 业务拒绝（不是你检出的、已发布不可改…）：事务已回滚，草稿仍是 PENDING，换有资格的人可再确认
            throw e;
        } catch (RuntimeException e) {
            log.error("草稿 {} 执行异常", d.getId(), e);
            finish(d.getId(), STATUS_FAILED, userId, "执行失败（系统内部错误，已记录日志）：" + e.getClass().getSimpleName());
            return get(d.getId());
        }
        return get(d.getId());
    }

    // ------------------------------------------------------------------ 拒绝

    @Override
    public DraftVO reject(Long draftId, String reason) {
        if (!StringUtils.hasText(reason)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "拒绝 AI 草稿必须写理由");
        }
        AiDraft d = requirePending(draftId);
        DraftAction action = requireAction(d.getOpCode());
        long userId = UserContext.get();
        aclService.require(userId, action.aclTarget(), d.getTargetId() == null ? 0L : d.getTargetId(),
                action.requiredPerm());
        if (!finish(d.getId(), STATUS_REJECTED, userId, reason.trim())) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID, "草稿已被处理");
        }
        auditService.record(new AuditEntry(AuditService.ACTOR_HUMAN, null, AUDIT_DRAFT_REJECT,
                action.aclTarget(), d.getTargetId(), d.getTargetName(), null,
                json(Map.of("draftId", String.valueOf(d.getId()), "reason", reason.trim())),
                true, null, null, null, null, d.getModelRef(), d.getPromptVersion(), d.getAutonomyLevel(),
                d.getAiSessionId()));
        return get(d.getId());
    }

    // ------------------------------------------------------------------ 查询

    @Override
    public DraftVO get(Long draftId) {
        return toVO(expireIfDue(requireDraft(draftId)));
    }

    @Override
    public List<DraftVO> queue(String status, int limit) {
        String st = StringUtils.hasText(status) ? status.trim().toUpperCase() : STATUS_PENDING;
        boolean review = QUEUE_REVIEW.equals(st);
        List<AiDraft> rows = draftMapper.selectList(Wrappers.<AiDraft>lambdaQuery()
                .eq(AiDraft::getTenantId, TenantContext.get())
                .eq(!review, AiDraft::getStatus, st)
                .eq(review, AiDraft::getStatus, STATUS_EXECUTED)
                .eq(review, AiDraft::getReviewState, REVIEW_PENDING)
                .orderByDesc(AiDraft::getCreatedAt)
                .last("LIMIT " + Math.max(1, Math.min(limit, MAX_QUEUE))));
        long userId = UserContext.get();
        Map<String, Boolean> canByOp = new LinkedHashMap<>();
        List<DraftVO> out = new ArrayList<>();
        for (AiDraft d : rows) {
            DraftAction a = actions.get(d.getOpCode());
            if (a == null) {
                continue;
            }
            // 审阅队列按"你有没有资格处理它"裁剪：看得到却点不动的卡片只会制造噪声
            boolean can = canByOp.computeIfAbsent(d.getOpCode(),
                    k -> aclService.can(userId, a.aclTarget(), 0L, a.requiredPerm()));
            if (!can) {
                continue;
            }
            AiDraft cur = expireIfDue(d);
            if (review || st.equals(cur.getStatus())) {
                out.add(toVO(cur));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------

    private DraftAction requireAction(String opCode) {
        DraftAction a = actions.get(opCode);
        if (a == null) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_NOT_FOUND, "没有可起草的操作类型：" + opCode);
        }
        return a;
    }

    private AiDraft requireDraft(Long id) {
        AiDraft d = id == null ? null : draftMapper.selectById(id);
        if (d == null || !Objects.equals(d.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.AI_DRAFT_NOT_FOUND, "草稿不存在：" + id);
        }
        return d;
    }

    private AiDraft requirePending(Long id) {
        AiDraft d = expireIfDue(requireDraft(id));
        if (!STATUS_PENDING.equals(d.getStatus())) {
            throw BizException.of(ErrorCode.AI_DRAFT_STATE_INVALID,
                    "草稿当前状态为 " + d.getStatus() + "，只有待确认（PENDING）的草稿能确认或拒绝");
        }
        return d;
    }

    /** 惰性过期：读到时才判，不另起定时任务（量小，且"何时被看见"才是过期有意义的时刻） */
    private AiDraft expireIfDue(AiDraft d) {
        if (STATUS_PENDING.equals(d.getStatus()) && d.getExpiresAt() != null
                && d.getExpiresAt().isBefore(LocalDateTime.now())) {
            finish(d.getId(), STATUS_EXPIRED, null, "超过 " + TTL_DAYS + " 天未处理，已过期");
            return draftMapper.selectById(d.getId());
        }
        return d;
    }

    /** PENDING → 终态（CAS）。返回是否真的改到了 */
    private boolean finish(Long id, String status, Long userId, String reason) {
        return draftMapper.update(null, Wrappers.<AiDraft>lambdaUpdate()
                .set(AiDraft::getStatus, status)
                .set(AiDraft::getReason, cut(reason, 500))
                .set(AiDraft::getConfirmedBy, userId)
                .set(AiDraft::getDecidedAt, userId == null ? null : LocalDateTime.now())
                .set(AiDraft::getUpdatedBy, userId)
                .eq(AiDraft::getId, id)
                .eq(AiDraft::getStatus, STATUS_PENDING)) == 1;
    }

    private DraftVO toVO(AiDraft d) {
        return new DraftVO(d.getId(), d.getOpCode(), d.getStatus(), d.getTargetType(), d.getTargetId(),
                d.getTargetName(), d.getSummary(), readTree(d.getPayloadJson()), readTree(d.getFinalPayloadJson()),
                d.getModified(), readTree(d.getPreviewJson()), d.getReason(), readTree(d.getResultJson()),
                d.getSampled(), d.getReviewState(), d.getUndoneBy(), d.getUndoneAt(),
                d.getAutonomyLevel(),
                d.getAiSessionId(), d.getModelRef(), d.getPromptVersion(), d.getCreatedBy(), d.getConfirmedBy(),
                d.getCreatedAt(), d.getDecidedAt(), d.getExpiresAt());
    }

    private String json(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException("草稿内容序列化失败：" + e.getMessage(), e);
        }
    }

    private JsonNode readTree(String s) {
        if (s == null) {
            return null;
        }
        try {
            return objectMapper.readTree(s);
        } catch (Exception e) {
            return objectMapper.getNodeFactory().textNode(s);
        }
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
