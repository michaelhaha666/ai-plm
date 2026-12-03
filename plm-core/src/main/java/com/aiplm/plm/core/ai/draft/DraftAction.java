package com.aiplm.plm.core.ai.draft;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 一类可由 AI 起草的写操作（L2 起草-确认的执行体）。
 *
 * <p>每类写操作只回答两件事，其余（自治级别、ACL、过期、陈旧检测、事务、审计、审阅队列）
 * 全部由 {@link DraftService} 统一做 —— 否则每加一类 AI 写操作都要把这些规则重写一遍，漏一处就是事故：
 * <ol>
 *   <li>{@link #prepare}：校验参数、定位目标、算出"执行前快照 + 变更预览"。<b>不得写任何业务表</b>。</li>
 *   <li>{@link #apply}：真正执行。<b>必须走领域服务</b>（权限、"已发布不可变"、检出规则在那里），
 *       不得直接写 Mapper —— AI 绕不过的规则只写一次（AI-D2）。</li>
 * </ol>
 *
 * <p>{@code prepare} 在起草时与确认时各调一次：两次的 {@link Prepared#before()} 不一致，
 * 说明目标在草稿等待期间被别人改过 —— 草稿判 STALE，不执行（不静默覆盖他人改动）。
 */
public interface DraftAction {

    /** 操作类型，必须已登记在 {@code ai_autonomy_policy} */
    String opCode();

    /** 鉴权落点（{@code AclTargets}） */
    String aclTarget();

    /** 起草与确认都要求调用者自己具备的权限 —— AI 不拥有人没有的权限 */
    long requiredPerm();

    /**
     * @param payload    动作参数（AI 起草的或人改过的）
     * @param sourceText 起草依据的原文（可为 null）。用于标注每个提议值"在原文里找得到出处"与否
     * @throws com.aiplm.plm.common.exception.BizException 参数不合法、目标不存在、目标状态不允许
     */
    Prepared prepare(JsonNode payload, String sourceText);

    /**
     * 执行。在确认事务内调用；抛异常即整体回滚，草稿保持原状态。
     *
     * @return 执行回执（如"生成的导入任务号"）。存进 {@code ai_draft.result_json} 并回给确认者 ——
     *         有些动作确认完的产出不是一个能直接看到的对象（导入映射确认后产出的是任务号），
     *         没有回执位用户就不知道下一步去哪。没有可回执的内容就返回 null。
     */
    Map<String, Object> apply(JsonNode payload);

    /**
     * 执行成功后、同一事务内回调，带上草稿 id。用于在业务对象上留"由哪份 AI 草稿建成"的标记
     * （如 ECR 的 {@code ai_draft_id}）——{@link #apply} 拿不到草稿 id，标记只能在这里补。
     */
    default void afterApplied(Long draftId, Map<String, Object> result) {
    }

    // ------------------------------------------------------------------ L3（V1_30）

    /**
     * 这个动作的执行能不能被一键撤销回执行前状态。只有返回 true 的动作，
     * 级别到了 L3 才会被 AI 直接执行；否则即使配置成 L3 也仍按 L2 起草（不静默升级）。
     */
    default boolean undoable() {
        return false;
    }

    /**
     * 目标当前状态的快照（只放字符串值，同 {@link Prepared#before()} 的约束）。
     *
     * <p>L3 用它两次：执行后存一份 after；撤销前再算一份与 after 比 ——
     * 不一致说明 AI 执行之后又有人改过，撤销会把人的改动一起抹掉，必须拒绝。
     * 与 {@link #prepare} 分开：prepare 在"提议值 = 现值"时会拒绝起草，执行后恰好就是这种状态。
     */
    default Map<String, String> snapshot(JsonNode payload) {
        throw new UnsupportedOperationException(opCode() + " 未实现 snapshot（不可撤销的动作不该走到这里）");
    }

    /**
     * 撤销：把目标恢复到 {@code before}。在撤销事务内调用，必须走领域服务（同 {@link #apply}）。
     */
    default void undo(JsonNode payload, Map<String, String> before) {
        throw new UnsupportedOperationException(opCode() + " 不可撤销");
    }

    /**
     * @param before  执行前快照。<b>只放字符串值</b>：它要落库再读回比对，
     *                数字 / 小数经 JSON 列往返后类型与精度可能变，会造成假"陈旧"
     * @param preview 给人看的变更预览（确认卡片直接渲染）
     */
    record Prepared(Long targetId, String targetName, String summary,
                    Map<String, String> before, Object preview) {
    }
}
