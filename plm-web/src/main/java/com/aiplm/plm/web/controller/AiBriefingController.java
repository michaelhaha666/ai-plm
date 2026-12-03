package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.briefing.AiBriefingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作台每日简报（L0）。{@code facts} 是代码按当前用户权限算出的待办（权威），{@code text} 是简报。
 * 同人同日同事实复用缓存（{@code cached=true}），{@code refresh=true} 强制重写。
 */
@RestController
@RequestMapping("/api/ai/briefing")
public class AiBriefingController {

    private final AiBriefingService service;

    public AiBriefingController(AiBriefingService service) {
        this.service = service;
    }

    @GetMapping
    public R<AiBriefingService.Briefing> briefing(@RequestParam(defaultValue = "false") boolean refresh) {
        return R.ok(service.briefing(refresh));
    }
}
