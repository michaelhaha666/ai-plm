package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.integration.AiIntegrationDiagnoseService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 集成失败诊断（L0，只读）。归类与重放建议由代码判，AI 只写结论 / 原因 / 建议三句；
 * 重放仍走集成日志页的「重放」（人的动作）。总览只做统计、不调模型。
 */
@RestController
@RequestMapping("/api/ai/integration")
public class AiIntegrationController {

    private final AiIntegrationDiagnoseService service;

    public AiIntegrationController(AiIntegrationDiagnoseService service) {
        this.service = service;
    }

    @PostMapping("/logs/{id}/diagnose")
    public R<AiIntegrationDiagnoseService.Result> diagnose(@PathVariable Long id) {
        return R.ok(service.diagnose(id));
    }

    @GetMapping("/failures/overview")
    public R<AiIntegrationDiagnoseService.Overview> overview(@RequestParam(defaultValue = "7") int days) {
        return R.ok(service.overview(days));
    }
}
