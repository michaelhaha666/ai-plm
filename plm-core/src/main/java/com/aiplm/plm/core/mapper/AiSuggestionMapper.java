package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.AiSuggestion;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** L1 建议留痕 */
public interface AiSuggestionMapper extends BaseMapper<AiSuggestion> {

    /** 每类建议的结局计数（减人指标页：采纳率 = 采纳 ÷（采纳 + 不采纳）；选了非第一候选 ≈ 人工修改） */
    @Select("""
            SELECT op_code AS opCode,
                   COUNT(*)                                                   AS total,
                   SUM(status = 'PENDING')                                    AS pending,
                   SUM(status = 'ADOPTED')                                    AS adopted,
                   SUM(status = 'ADOPTED' AND chosen_index > 0)               AS notFirst,
                   SUM(status = 'DISMISSED')                                  AS dismissed,
                   SUM(status IN ('ADOPTED', 'DISMISSED') AND decided_at IS NOT NULL) AS decidedN,
                   SUM(CASE WHEN status IN ('ADOPTED', 'DISMISSED') AND decided_at IS NOT NULL
                            THEN TIMESTAMPDIFF(SECOND, created_at, decided_at) ELSE 0 END) AS decidedSeconds
              FROM ai_suggestion
             WHERE tenant_id = #{tenantId} AND created_at >= #{since}
             GROUP BY op_code
            """)
    List<Map<String, Object>> outcomes(@Param("tenantId") long tenantId, @Param("since") LocalDateTime since);
}
