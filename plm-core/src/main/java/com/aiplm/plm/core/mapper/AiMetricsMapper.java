package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.AiMetricBaseline;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 「减人」指标的原始计数（docs/21 §3.6）+ 本底快照读写。
 *
 * <p>写操作口径与 {@code SysAuditLogMapper#countWritesByModuleAndActor} 完全一致（只数写；AI 只读调用、
 * {@code AI_} 元动作不计）—— 两处口径一旦分叉，页面上的周趋势和总占比就对不上。
 * 只有 COUNT / SUM 聚合（不会出现坑 31 的 MIN/MAX 为 NULL），resultType=map 安全。
 */
public interface AiMetricsMapper extends BaseMapper<AiMetricBaseline> {

    /** 按 ISO 周 × 业务域 × 谁动的手 计数 */
    @Select("""
            SELECT YEARWEEK(created_at, 3) AS wk, MIN(DATE(created_at)) AS firstDay,
                   target_type AS module, actor_type AS actor, COUNT(*) AS cnt
              FROM sys_audit_log
             WHERE tenant_id = #{tenantId}
               AND created_at >= #{since}
               AND (ai_mode IS NULL OR ai_mode <> 'READ')
               AND action NOT LIKE 'AI\\_%'
             GROUP BY YEARWEEK(created_at, 3), target_type, actor_type
             ORDER BY wk, module, actor
            """)
    List<Map<String, Object>> weeklyWrites(@Param("tenantId") long tenantId, @Param("since") LocalDateTime since);

    /**
     * 每类 AI 写操作的草稿结局计数（窗口按起草时间）。
     * decidedSeconds：人做出确认 / 拒绝决定所花的总秒数（签字位处理时长的原始数据）。
     */
    @Select("""
            SELECT op_code AS opCode,
                   COUNT(*)                                                       AS total,
                   SUM(status = 'PENDING')                                        AS pending,
                   SUM(status = 'CONFIRMED')                                      AS confirmed,
                   SUM(status = 'CONFIRMED' AND modified = 1)                     AS modified,
                   SUM(status = 'REJECTED')                                       AS rejected,
                   SUM(status IN ('STALE', 'EXPIRED'))                            AS stale,
                   SUM(status IN ('EXECUTED', 'UNDONE'))                          AS executed,
                   SUM(status = 'UNDONE')                                         AS undone,
                   SUM(sampled = 1)                                               AS sampled,
                   SUM(review_state = 'PASS')                                     AS reviewPass,
                   SUM(review_state = 'FAIL')                                     AS reviewFail,
                   SUM(status IN ('CONFIRMED', 'REJECTED') AND decided_at IS NOT NULL) AS decidedN,
                   SUM(CASE WHEN status IN ('CONFIRMED', 'REJECTED') AND decided_at IS NOT NULL
                            THEN TIMESTAMPDIFF(SECOND, created_at, decided_at) ELSE 0 END) AS decidedSeconds
              FROM ai_draft
             WHERE tenant_id = #{tenantId}
               AND created_at >= #{since}
             GROUP BY op_code
            """)
    List<Map<String, Object>> draftOutcomes(@Param("tenantId") long tenantId, @Param("since") LocalDateTime since);
}
