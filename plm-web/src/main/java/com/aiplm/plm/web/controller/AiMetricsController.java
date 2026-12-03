package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.metrics.AiMetricsService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 「减人」指标（docs/21 §3.6）：人工操作占比（按模块 / 按周）+ 每类 AI 写操作的升级证据 + 本底快照。
 *
 * <p>★ 不随 AI 开关隐藏：AI 关了，"人工占比回到 100%"本身就是要看的数。
 * 查看要系统域只读权限；记录本底要系统域授权管理权限（本底会被拿去定阈值）。
 */
@RestController
@RequestMapping("/api/ai/metrics")
public class AiMetricsController {

    private final AiMetricsService service;

    public AiMetricsController(AiMetricsService service) {
        this.service = service;
    }

    @GetMapping
    public R<AiMetricsService.Metrics> metrics(@RequestParam(defaultValue = "30") int days) {
        return R.ok(service.metrics(days));
    }

    @GetMapping("/baselines")
    public R<List<AiMetricsService.BaselineVO>> baselines(@RequestParam(defaultValue = "20") int limit) {
        return R.ok(service.baselines(limit));
    }

    /** body：{@code days}（窗口，默认 30）、{@code note}（必填：数据来源与用途） */
    @PostMapping("/baselines")
    public R<AiMetricsService.BaselineVO> snapshot(@RequestBody JsonNode body) {
        return R.ok(service.snapshot(body == null ? 30 : body.path("days").asInt(30),
                body == null ? null : body.path("note").asText(null)));
    }
}
