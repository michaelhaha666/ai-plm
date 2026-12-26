package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.ChangeBaselineService;
import com.aiplm.plm.core.service.ChangeBaselineService.RefVO;
import com.aiplm.plm.core.service.ImpactGraphService;
import com.aiplm.plm.core.service.PrintTemplateService;
import com.aiplm.plm.core.service.PrintTemplateService.TemplateVO;
import com.aiplm.plm.web.support.Body;
import com.aiplm.plm.web.support.Download;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Baselines of a change, the impact graph, the export of a baseline comparison, and print layouts. */
@RestController
@RequiredArgsConstructor
public class ChangeExtraController {

    private final ChangeBaselineService baselines;
    private final ImpactGraphService graphs;
    private final PrintTemplateService templates;

    @GetMapping("/api/changes/{id}/baselines")
    public R<List<RefVO>> baselines(@PathVariable Long id) {
        return R.ok(baselines.ofChange(id));
    }

    /** Body: {@code baselineId}, {@code refRole} (BEFORE, AFTER or RELATED), {@code remark}. */
    @PostMapping("/api/changes/{id}/baselines")
    public R<List<RefVO>> addBaseline(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(baselines.add(id, Body.id(b, "baselineId"), Body.text(b, "refRole"), Body.text(b, "remark")));
    }

    @DeleteMapping("/api/changes/{id}/baselines/{refId}")
    public R<List<RefVO>> removeBaseline(@PathVariable Long id, @PathVariable Long refId) {
        return R.ok(baselines.remove(id, refId));
    }

    @GetMapping("/api/bom/baselines/{id}/changes")
    public R<List<RefVO>> changesOfBaseline(@PathVariable Long id) {
        return R.ok(baselines.ofBaseline(id));
    }

    @GetMapping("/api/bom/baselines/compare/export")
    public ResponseEntity<byte[]> exportDiff(@RequestParam Long fromId, @RequestParam Long toId) {
        return Download.xlsx("基线差异.xlsx", baselines.exportDiff(fromId, toId));
    }

    @GetMapping("/api/changes/{id}/impact/graph")
    public R<ImpactGraphService.Graph> graph(@PathVariable Long id,
                                             @RequestParam(required = false) List<Long> seedPartIds) {
        return R.ok(graphs.graph(id, seedPartIds));
    }

    @GetMapping("/api/print-templates")
    public R<List<TemplateVO>> templates(@RequestParam String bizType, @RequestParam(defaultValue = "false") boolean all) {
        return R.ok(templates.list(bizType, all));
    }

    @PostMapping("/api/print-templates")
    public R<TemplateVO> create(@RequestBody JsonNode b) {
        return R.ok(save(null, b));
    }

    @PutMapping("/api/print-templates/{id}")
    public R<TemplateVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(save(id, b));
    }

    @DeleteMapping("/api/print-templates/{id}")
    public R<Void> delete(@PathVariable Long id) {
        templates.delete(id);
        return R.ok();
    }

    private TemplateVO save(Long id, JsonNode b) {
        return templates.save(id, Body.text(b, "bizType"), Body.text(b, "name"), b.get("layout"),
                Body.bool(b, "isDefault", false), Body.bool(b, "enabled", true));
    }
}
