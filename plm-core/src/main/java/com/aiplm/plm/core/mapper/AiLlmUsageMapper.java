package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.AiLlmUsage;
import com.aiplm.plm.core.dto.LlmUsageSummary;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 模型用量记账 */
public interface AiLlmUsageMapper extends BaseMapper<AiLlmUsage> {

    /** 某时刻以来的折算金额合计（无记录时为 0） */
    @Select("SELECT IFNULL(SUM(cost_cny), 0) FROM ai_llm_usage WHERE tenant_id = #{tenantId} AND created_at >= #{since}")
    BigDecimal costSince(@Param("tenantId") Long tenantId, @Param("since") LocalDateTime since);

    /** 某时刻以来的汇总（调用数 / token / 金额）。给模型配置页的「用量与预算」看 */
    @Select("SELECT COUNT(*) AS calls,"
            + " IFNULL(SUM(prompt_tokens), 0) AS promptTokens,"
            + " IFNULL(SUM(completion_tokens), 0) AS completionTokens,"
            + " IFNULL(SUM(cost_cny), 0) AS costCny"
            + " FROM ai_llm_usage WHERE tenant_id = #{tenantId} AND created_at >= #{since}")
    LlmUsageSummary summarySince(@Param("tenantId") Long tenantId, @Param("since") LocalDateTime since);

    /** 本月按模型分开看：一共就几条，但"哪个模型在花钱"只有分组才看得出来 */
    @Select("SELECT plugin_code AS pluginCode, COUNT(*) AS calls,"
            + " IFNULL(SUM(prompt_tokens), 0) AS promptTokens,"
            + " IFNULL(SUM(completion_tokens), 0) AS completionTokens,"
            + " IFNULL(SUM(cost_cny), 0) AS costCny"
            + " FROM ai_llm_usage WHERE tenant_id = #{tenantId} AND created_at >= #{since}"
            + " GROUP BY plugin_code ORDER BY 4 DESC")
    List<LlmUsageSummary> summaryByModelSince(@Param("tenantId") Long tenantId,
                                              @Param("since") LocalDateTime since);
}
