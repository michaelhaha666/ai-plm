package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.SysAuditLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Data access for {@code sys_audit_log}. */
public interface SysAuditLogMapper extends BaseMapper<SysAuditLog> {

    /**
     * 写操作按「业务域 × 谁动的手」计数 —— "人工操作占比"的原始数据（docs/21 §3.6）。
     *
     * <p>口径：只数<b>写</b>操作。AI 的只读调用（{@code ai_mode='READ'}）不是"操作"，
     * 计进分母会把占比稀释成一个好看但无意义的数。
     * 同理，{@code AI_} 前缀的是 AI 的"元动作"（工具调用、检索、起草草稿、拒绝草稿）——
     * 起草不是落库；只有草稿被确认、真正执行的那一条（action = 操作类型，如 PART_ATTR_FILL）才算一次 AI 写操作。
     * 每组只有 COUNT（不会为 NULL），所以 resultType=map 是安全的（坑 31 是 MIN/MAX 的 NULL）。
     */
    @Select("""
            SELECT target_type AS module, actor_type AS actor, COUNT(*) AS cnt
              FROM sys_audit_log
             WHERE tenant_id = #{tenantId}
               AND created_at >= #{since}
               AND (ai_mode IS NULL OR ai_mode <> 'READ')
               AND action NOT LIKE 'AI\\_%'
             GROUP BY target_type, actor_type
             ORDER BY target_type, actor_type
            """)
    List<Map<String, Object>> countWritesByModuleAndActor(@Param("tenantId") Long tenantId,
                                                         @Param("since") LocalDateTime since);
}
