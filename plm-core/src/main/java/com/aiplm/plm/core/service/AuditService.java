package com.aiplm.plm.core.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 操作审计的唯一写入口（{@code sys_audit_log}）。
 *
 * <p>在本类之前，{@code sys_audit_log} 有表无写入点 —— 全仓零调用。
 * PA 先把"AI 的每一次动作都留痕"落下来（AI-D8），人工路径的写入点逐模块补齐
 * （未补的人工写操作不进审计，"人工操作占比"在那些模块上无从统计，见 docs/21 §8）。
 *
 * <p>{@code operator_id} 恒取当前登录人：AI 不拥有独立权限（docs/21 §2），
 * 它动手时的权限主体永远是发起它的那个人，所以调用方不传、也不能传。
 */
public interface AuditService {

    String ACTOR_HUMAN = "HUMAN";
    String ACTOR_AI = "AI";
    String ACTOR_SYSTEM = "SYSTEM";

    String AI_MODE_READ = "READ";
    String AI_MODE_DRAFT = "DRAFT";
    String AI_MODE_EXECUTE = "EXECUTE";

    /**
     * 写一条审计。
     *
     * <p>审计写失败<b>不吞</b>：调用方在事务里时随事务回滚 ——
     * "操作成功但没有审计"比"操作失败"更糟（受审系统里那是一次无法追溯的变更）。
     * 只读的 AI 调用由调用方自行决定是否容忍（见 {@code AiToolRegistry}）。
     */
    void record(AuditEntry entry);

    /**
     * 人工路径的便捷写法：记一条成功的 {@code ACTOR_HUMAN}，{@code after} 序列化成 JSON（null 不写）。
     * 必须在 {@link #scope()} 内调用 —— 否则被别的服务嵌套调用时不会被抑制。
     */
    void human(String action, String targetType, Long targetId, String targetName, Object after);

    /**
     * 系统自己做的动作（策略推导出的密级、定时任务重建的统计、转换流水线的产物…）。
     *
     * <p>★ 为什么不能一律记成 {@link #human}：{@code sys_audit_log.actor_type} 是
     * "人工操作占比"这个指标的分母（docs/21 §8）。把系统算出来的结论记成人做的，
     * 会让"AI 替代了多少人工"这个数被系统自己的动作撑大 —— 而它正是我们
     * 向客户证明 AI 价值的唯一凭据。人的动作记 HUMAN，系统推导记 SYSTEM，
     * 两者不可混用。
     */
    void system(String action, String targetType, Long targetId, String targetName, Object after);

    /** 允许 null 值的有序 map（{@code Map.of} 遇 null 直接 NPE，而备注、属性常为空） */
    static Map<String, Object> kv(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return m;
    }

    /**
     * 打开一个审计作用域（try-with-resources）。嵌套时<b>只有最外层</b>作用域里的 {@link #record} 生效。
     *
     * <p>为什么：审计记的是"一次动作"，不是"动了几行"。导入 3000 个物料是<b>一次</b>人工操作，
     * 若内层 {@code PartService#createWithNumber} 也各记一条，"人工操作占比"会被批量操作撑大到失真。
     * 同理，将来 AI 的写路径在最外层开作用域并记 {@code ACTOR_AI}，它调用的领域服务里的 HUMAN 记录
     * 自动被抑制 —— <b>谁在最外层，就算谁做的</b>，不会把 AI 的动作误记成人的。
     *
     * <p>不在任何作用域内调用 {@link #record}（如 AI 只读工具、改自治级别）照常写入。
     * 作用域只抑制记录，不影响事务：外层抛异常时整个事务回滚，本次动作不留审计（动作本身也没发生）。
     */
    Scope scope();

    /** {@link #scope()} 的句柄；{@code close} 不抛受检异常 */
    interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * 最近 {@code days} 天写操作按业务域拆开的「人 / AI」计数与人工占比。
     *
     * <p>口径见 {@code SysAuditLogMapper#countWritesByModuleAndActor}：只数写操作，AI 只读调用不计。
     */
    List<OperationShare> operationShare(int days);

    /**
     * 审计条目。字段与 {@code sys_audit_log} 一一对应；{@code operatorId} 不在这里（恒为当前用户）。
     */
    record AuditEntry(
            String actorType,
            String aiMode,
            String action,
            String targetType,
            Long targetId,
            String targetName,
            String beforeJson,
            String afterJson,
            boolean success,
            String errorMessage,
            Integer durationMs,
            Long confirmedBy,
            Long apiKeyId,
            String modelRef,
            String promptVersion,
            Integer autonomyLevel,
            String aiSessionId
    ) {
        /** 人做的操作 */
        public static AuditEntry human(String action, String targetType, Long targetId, String targetName,
                                       String beforeJson, String afterJson) {
            return new AuditEntry(ACTOR_HUMAN, null, action, targetType, targetId, targetName,
                    beforeJson, afterJson, true, null, null, null, null, null, null, null, null);
        }

        /** 系统自己做的动作 —— 与 {@link #human} 唯一的区别是 actorType（为什么重要见 AuditService#system） */
        public static AuditEntry system(String action, String targetType, Long targetId, String targetName,
                                        String beforeJson, String afterJson) {
            return new AuditEntry(ACTOR_SYSTEM, null, action, targetType, targetId, targetName,
                    beforeJson, afterJson, true, null, null, null, null, null, null, null, null);
        }
    }

    /** 一个业务域的人 / AI 写操作计数。{@code humanShare} 在分母为 0 时为 null（没有数据 ≠ 0%） */
    record OperationShare(String module, long human, long ai, long system, Double humanShare) {
    }
}
