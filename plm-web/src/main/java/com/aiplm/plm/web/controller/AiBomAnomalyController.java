package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.bom.AiBomAnomalyService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * BOM 语义异常提示（L0，只提示不改 BOM）。规则 / 统计由代码判，材质与件是否相符由 AI 判；
 * 每条提示带 {@code source}（RULE / STAT / AI）与代码给出的依据 {@code evidence}。
 */
@RestController
@RequestMapping("/api/ai/bom")
public class AiBomAnomalyController {

    private final AiBomAnomalyService service;

    public AiBomAnomalyController(AiBomAnomalyService service) {
        this.service = service;
    }

    @PostMapping("/structures/{id}/anomalies")
    public R<AiBomAnomalyService.Result> anomalies(@PathVariable Long id) {
        return R.ok(service.check(id));
    }
}
