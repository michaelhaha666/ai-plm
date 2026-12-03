package com.aiplm.plm.core.ai.search;

import com.aiplm.plm.core.ai.AiConversationRunner.ToolStep;
import com.aiplm.plm.core.ai.CitationGuard.Citation;

import java.util.List;

/**
 * PA 样板场景之一：<b>一句话检索</b>（docs/21 §3.5）。
 *
 * <p>自然语言问题 → 模型规划只读工具调用 → 工具（领域服务 + ACL）取数 → 模型组织回答 →
 * <b>代码校验回答里引用的每一个物料编码</b> → 返回带出处的结果。
 *
 * <p>硬规则（AI-D4、docs/21 §6 第 5 条）：回答里出现的编码必须出自本次工具结果，
 * 未经工具核实的一律拦截（替换为提示并列入 {@code blockedCodes}），不靠提示词"请不要编造"。
 *
 * <p>降级（AI-D6、验收 6）：模型不可用时返回 {@code degraded=true} + 原因，
 * 不抛异常、不报 500；结构化筛选（物料列表页）是始终可用的人工兜底。
 */
public interface AiSearchService {

    String CAPABILITY = "AI_SEARCH";
    String OP_CODE = "PART_SEARCH";
    /** 提示词版本。改了系统提示词或工具描述的语义就 +1，评测结果按版本比对（AI-D7） */
    // @3（2026-10-21）：变更执行日志问答（query_change_log）；@2（2026-10-20）：覆盖文档 / 变更 / 审计；引用支持文档编号与变更单号
    String PROMPT_VERSION = "ai-search@3";

    AiSearchResult search(String question);

    record AiSearchResult(
            String sessionId,
            String question,
            boolean degraded,
            String degradeReason,
            String answer,
            List<Citation> citations,
            List<String> blockedCodes,
            List<ToolStep> steps,
            String modelRef,
            String promptVersion,
            long durationMs
    ) {
    }


}
