package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.DupRuleService;
import com.aiplm.plm.core.service.PartApplicationService;
import com.aiplm.plm.web.support.Body;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Duplicate rules and part applications: what happens before a part gets its number. */
@RestController
@RequiredArgsConstructor
public class PartGovernanceController {

    private final DupRuleService rules;
    private final PartApplicationService applications;
    private final ObjectMapper json;

    @GetMapping("/api/dup-rules")
    public R<List<DupRuleService.RuleVO>> rules() {
        return R.ok(rules.list());
    }

    @PostMapping("/api/dup-rules")
    public R<DupRuleService.RuleVO> createRule(@RequestBody JsonNode b) {
        return R.ok(rules.save(null, rule(b)));
    }

    @PutMapping("/api/dup-rules/{id}")
    public R<DupRuleService.RuleVO> updateRule(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(rules.save(id, rule(b)));
    }

    @DeleteMapping("/api/dup-rules/{id}")
    public R<Void> deleteRule(@PathVariable Long id) {
        rules.delete(id);
        return R.ok();
    }

    /** Existing parts that the rules take for the same as the one described. */
    @PostMapping("/api/dup-rules/check")
    public R<DupRuleService.Result> check(@RequestBody JsonNode b) {
        return R.ok(rules.check(new DupRuleService.Candidate(Body.text(b, "name"), Body.id(b, "typeId"), Body.id(b, "classificationId"),
                Body.text(b, "unit"), Body.text(b, "sourceType"), attributes(b))));
    }

    @GetMapping("/api/dup-rules/scan")
    public R<DupRuleService.ScanResult> scan() {
        return R.ok(rules.scan());
    }

    @GetMapping("/api/part-applications")
    public R<PageResult<PartApplicationService.AppVO>> applications(@RequestParam(defaultValue = "MINE") String scope,
                                                                    @RequestParam(required = false) String state,
                                                                    @RequestParam(required = false) String keyword,
                                                                    @RequestParam(defaultValue = "1") int current,
                                                                    @RequestParam(defaultValue = "20") int size) {
        return R.ok(applications.page(scope, state, keyword, current, Math.min(size, 200)));
    }

    @GetMapping("/api/part-applications/{id}")
    public R<PartApplicationService.DetailVO> application(@PathVariable Long id) {
        return R.ok(applications.detail(id));
    }

    @PostMapping("/api/part-applications")
    public R<PartApplicationService.DetailVO> createApplication(@RequestBody JsonNode b) {
        return R.ok(applications.save(null, application(b)));
    }

    @PutMapping("/api/part-applications/{id}")
    public R<PartApplicationService.DetailVO> updateApplication(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(applications.save(id, application(b)));
    }

    @PostMapping("/api/part-applications/{id}/submit")
    public R<PartApplicationService.DetailVO> submit(@PathVariable Long id) {
        return R.ok(applications.submit(id));
    }

    @PostMapping("/api/part-applications/{id}/cancel")
    public R<PartApplicationService.DetailVO> cancel(@PathVariable Long id) {
        return R.ok(applications.cancel(id));
    }

    @PostMapping("/api/part-applications/{id}/approve")
    public R<PartApplicationService.DetailVO> approve(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(applications.approve(id, Body.text(b, "comment")));
    }

    @PostMapping("/api/part-applications/{id}/reject")
    public R<PartApplicationService.DetailVO> reject(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(applications.reject(id, Body.text(b, "comment")));
    }

    private static DupRuleService.SaveCmd rule(JsonNode b) {
        List<String> keys = new ArrayList<>();
        b.path("keyFields").forEach(k -> keys.add(k.asText()));
        return new DupRuleService.SaveCmd(Body.text(b, "name"), Body.id(b, "classificationId"), keys, Body.text(b, "action"),
                Body.bool(b, "enabled", true), Body.text(b, "remark"));
    }

    private PartApplicationService.SaveCmd application(JsonNode b) {
        List<PartApplicationService.ItemCmd> items = new ArrayList<>();
        for (JsonNode i : b.path("items")) {
            items.add(new PartApplicationService.ItemCmd(Body.text(i, "name"), Body.id(i, "typeId"), Body.id(i, "classificationId"),
                    Body.text(i, "unit"), Body.text(i, "sourceType"), Body.text(i, "description"), attributes(i)));
        }
        return new PartApplicationService.SaveCmd(Body.text(b, "appType"), Body.text(b, "title"), Body.text(b, "reason"),
                Body.date(b, "needDate"), Body.id(b, "projectId"), items);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> attributes(JsonNode b) {
        JsonNode a = b.get("attributes");
        return a == null || !a.isObject() ? Map.of() : json.convertValue(a, LinkedHashMap.class);
    }
}
