package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 变更执行日志的一行（{@code change_action_log} 的展示形态）。
 *
 * <p><b>★ 为什么要有独立的一条链，不能只用全局 sys_audit_log</b>：
 * 全局审计回答"谁动了系统"，变更要回答"<b>这张单走到哪一步了</b>"。
 * 后者是一条业务链，必须能被"按 change_id 排序读出来"，
 * 混在全局审计里就要靠 target_type/target_id 反查，且丢掉了 from → to 的语义。
 *
 * <p><b>★ {@code detail} 不做二次解析</b>：detail_json 的结构随 action 变化
 * （驳回带理由、执行带前后版本标签），在 VO 里拆成固定列，
 * 加一种动作就要改一次 VO —— 那就把"动作是数据"这件事又写死回代码了。
 * 前端按需读键即可。
 *
 * <p>★ {@code changeNo} / {@code changeTitle} 是给<b>跨单检索</b>用的：
 * 只给 changeId 的话，用户在检索结果里看到一行"APPROVE · 谁 · 何时"，
 * 却不知道是哪张单，还得点进去看一次 —— 而检索的意义恰恰是"不点进去也能判断该不该看"。
 */
public record ChangeLogVO(
        String id,
        String changeId,
        /** 变更单号（如 ECO-2026-0007）。跨单检索时这列比 changeId 有用得多 */
        String changeNo,
        String changeTitle,
        String affectedItemId,
        /** SUBMIT / APPROVE / REJECT / EXECUTE / IMPLEMENT / VERIFY / CLOSE / COUNTERSIGN … */
        String action,
        String fromState,
        String toState,
        String targetType,
        String targetId,
        /** 明细（JSON 字符串，结构随 action 变化） */
        String detail,
        String operatorId,
        String operatorName,
        LocalDateTime operatedAt
) {
}
