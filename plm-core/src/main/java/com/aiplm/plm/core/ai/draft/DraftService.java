package com.aiplm.plm.core.ai.draft;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * L2 起草-确认框架（docs/21 §3.5 / §3.6，AI-D3，验收 3）。
 *
 * <pre>
 *   AI 起草  ──draft()──▶  PENDING ──confirm()──▶ CONFIRMED（此刻才写业务表，审计 actor=AI + confirmed_by=人）
 *                             │      ──reject()───▶ REJECTED（业务表零变化）
 *                             │      数据已被别人改 ─▶ STALE   （不执行，不覆盖他人改动）
 *                             └──    超过有效期   ──▶ EXPIRED
 * </pre>
 *
 * <p>几条硬规则，全部在这里统一做：
 * <ul>
 *   <li>起草要求该操作当前自治级别 ≥ L2（L0 只读 / L1 只建议，都不该产出写操作草稿）；</li>
 *   <li>起草人与确认人都必须<b>自己</b>具备该操作的权限 —— AI 不拥有人没有的权限；</li>
 *   <li>确认时重算执行前快照，与起草时不一致即 STALE；</li>
 *   <li>执行在一个事务里，审计在最外层作用域记 actor=AI / ai_mode=DRAFT / confirmed_by=确认人，
 *       领域服务内部的 HUMAN 记录被作用域抑制 —— 一次确认 = 一条 AI 写操作。</li>
 * </ul>
 *
 * <p><b>L3（V1_30）</b>：操作当前级别 ≥ L3 且动作可撤销时，{@link #draft} 不再等人，而是
 * <b>直接执行</b>（状态 EXECUTED，审计 ai_mode=EXECUTE、无确认人），并存执行后快照；
 * 按 {@code sample_rate} 抽中的进复核队列（{@link #review}）。人随时可 {@link #undo}：
 * 撤销前重算现状与执行后快照比，执行后又被人改过就拒绝（不把人的改动一起抹掉）。
 * 撤销 / 复核不通过后按 {@code demote_rule_json} 统计撤销率，超阈值自动降回 L2。
 * 动作不可撤销时，即使级别被配成 L3 也仍按 L2 起草 —— 不静默执行。
 */
public interface DraftService {

    String STATUS_PENDING = "PENDING";
    String STATUS_CONFIRMED = "CONFIRMED";
    String STATUS_REJECTED = "REJECTED";
    String STATUS_STALE = "STALE";
    String STATUS_FAILED = "FAILED";
    String STATUS_EXPIRED = "EXPIRED";
    /** L3：AI 已直接执行（无人确认），可撤销 */
    String STATUS_EXECUTED = "EXECUTED";
    /** L3：已撤销回执行前状态 */
    String STATUS_UNDONE = "UNDONE";

    /**
     * AI 起草。只写 {@code ai_draft}，业务表零变化。
     *
     * @throws com.aiplm.plm.common.exception.BizException 操作类型未登记 / 级别不足 / 无权 / 参数不合法
     */
    DraftVO draft(String opCode, JsonNode payload, DraftContext ctx);

    /**
     * 人确认并执行。
     *
     * @param editedPayload 人改过的参数；null = 按 AI 起草的原样执行
     * @return 终态草稿（CONFIRMED / STALE / FAILED）。业务规则拒绝（如"不是你检出的"）抛异常且草稿保持 PENDING ——
     *         换一个有资格的人仍可确认，草稿不该因为点错人而作废
     */
    DraftVO confirm(Long draftId, JsonNode editedPayload);

    /**
     * 撤销一次 L3 执行（状态 EXECUTED → UNDONE）。必须写理由（撤销率是自动降级的证据）。
     *
     * @throws com.aiplm.plm.common.exception.BizException 不是 EXECUTED / 执行后又被改过 / 无权
     */
    DraftVO undo(Long draftId, String reason);

    /**
     * 抽检复核一次 L3 执行。pass=false 等于"复核认为 AI 做错了"：自动撤销，并计入撤销率。
     */
    DraftVO review(Long draftId, boolean pass, String comment);

    /** 人拒绝。必须写理由（"AI 提议被拒的原因"是改进提示词与评测集的原料） */
    DraftVO reject(Long draftId, String reason);

    DraftVO get(Long draftId);

    /**
     * 审阅队列：当前用户有权处理的草稿，按创建时间倒序。status 为空 = 只看待确认；
     * status = {@code REVIEW} 时返回"L3 已执行、被抽中、待复核"的那一批。
     */
    List<DraftVO> queue(String status, int limit);

    /**
     * 起草上下文：哪轮对话、哪个模型、哪版提示词、依据的原文、用的是哪把 Key。
     *
     * <p>★ {@code apiKeyId} 为什么必须在这里：审计要求"AI 做的每一次写操作都能追到
     * 用了哪把 Key"（UC-AI-02 AC）。工具调用那条记录由 {@code AiToolRegistry} 自己写，
     * 本就能拿到 {@code CallContext.apiKeyId}；但<b>AI 起草/建单</b>这条记录写在
     * {@code DraftServiceImpl} 里，它只能从上下文拿 —— 上下文没有这个字段，
     * 就必然落 NULL。追责时"哪把 Key 干的"变成"不知道"，而这正是这份审计存在的唯一理由。
     *
     * <p>站内 AI 会话（页面上的对话）没有 API Key，填 null 是<b>如实反映</b>，不是遗漏；
     * 只有 MCP 站外调用才有 Key。二者在审计里靠这一列区分。
     */
    record DraftContext(String aiSessionId, String modelRef, String promptVersion, String sourceText,
                        Long apiKeyId) {
        /** 站内调用：保留四参写法，不必在每个调用点手补 null（补了就容易漏改真的该传的那一处） */
        public DraftContext(String aiSessionId, String modelRef, String promptVersion, String sourceText) {
            this(aiSessionId, modelRef, promptVersion, sourceText, null);
        }
    }

    record DraftVO(
            Long id,
            String opCode,
            String status,
            String targetType,
            Long targetId,
            String targetName,
            String summary,
            JsonNode payload,
            JsonNode finalPayload,
            Boolean modified,
            JsonNode preview,
            String reason,
            /** 执行回执（导入映射 → 任务号）。确认前恒为 null */
            JsonNode result,
            /** L3：是否被抽中复核 / 复核状态（PENDING / PASS / FAIL） */
            Boolean sampled,
            String reviewState,
            /** L3：撤销人与时间 */
            Long undoneBy,
            LocalDateTime undoneAt,
            Integer autonomyLevel,
            String aiSessionId,
            String modelRef,
            String promptVersion,
            Long draftedBy,
            Long confirmedBy,
            LocalDateTime createdAt,
            LocalDateTime decidedAt,
            LocalDateTime expiresAt
    ) {
    }
}
