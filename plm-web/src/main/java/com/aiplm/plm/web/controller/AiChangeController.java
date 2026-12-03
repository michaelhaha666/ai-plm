package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.change.AiChangeService;
import com.aiplm.plm.core.ai.change.AiImpactExplainService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 变更域 AI（P3 样板）：起草 ECR（L2）/ 审批摘要（L0）/ 通知单正文（L0，只填表单）。
 *
 * <p>★ 三个端点都不直接改变更数据：起草的产物是草稿（确认走 {@code /api/ai/drafts/{id}/confirm}），
 * 摘要和正文只是文字。
 */
@RestController
@RequestMapping("/api/ai/changes")
public class AiChangeController {

    private final AiChangeService service;
    private final AiImpactExplainService impactService;

    public AiChangeController(AiChangeService service, AiImpactExplainService impactService) {
        this.service = service;
        this.impactService = impactService;
    }

    /** body：{@code text}（问题描述，必填）、{@code issueIds}（可选，字符串数组） */
    @PostMapping("/ecr-draft")
    public R<AiChangeService.EcrDraftResult> draftEcr(@RequestBody JsonNode body) {
        List<String> issueIds = new ArrayList<>();
        JsonNode arr = body == null ? null : body.get("issueIds");
        if (arr != null && arr.isArray()) {
            arr.forEach(n -> {
                if (!n.isNull() && !n.asText().isBlank()) {
                    issueIds.add(n.asText().trim());
                }
            });
        }
        return R.ok(service.draftEcr(body == null ? null : body.path("text").asText(null), issueIds));
    }

    /** 审批摘要：{@code computed} 是代码算出的审批事实（权威），{@code text} 是 AI 的摘要 */
    @PostMapping("/{id}/summary")
    public R<AiChangeService.TextResult> summary(@PathVariable Long id) {
        return R.ok(service.reviewSummary(id));
    }

    /** 通知单正文：只返回文字（AI 或模板），前端填进新建表单；发布仍由人点 */
    @PostMapping("/{id}/notice-draft")
    public R<AiChangeService.TextResult> noticeDraft(@PathVariable Long id) {
        return R.ok(service.composeNotice(id));
    }

    /**
     * 影响分析逐项解释（L0）：body 可带 {@code seedPartIds}（字符串数组；不带 = 取本单已有的物料类影响项）。
     * 每一项的反查路径与风险标记由代码算，{@code explain} 是 AI 写的（source=AI）或代码拼的（source=CODE）
     */
    @PostMapping("/{id}/impact-explain")
    public R<AiImpactExplainService.Result> impactExplain(@PathVariable Long id,
                                                          @RequestBody(required = false) JsonNode body) {
        List<Long> seeds = new ArrayList<>();
        JsonNode arr = body == null ? null : body.get("seedPartIds");
        if (arr != null && arr.isArray()) {
            arr.forEach(n -> {
                if (!n.isNull() && !n.asText().isBlank()) {
                    seeds.add(Long.valueOf(n.asText().trim()));
                }
            });
        }
        return R.ok(impactService.explain(id, seeds));
    }
}
