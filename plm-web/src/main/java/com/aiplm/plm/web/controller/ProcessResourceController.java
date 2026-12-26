package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.ProcessResourceService;
import com.aiplm.plm.core.service.ProcessResourceService.FormulaVO;
import com.aiplm.plm.core.service.ProcessResourceService.OpResourceVO;
import com.aiplm.plm.core.service.ProcessResourceService.ResourceCmd;
import com.aiplm.plm.core.service.ProcessResourceService.ResourceVO;
import com.aiplm.plm.web.support.Body;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Equipment and tools, their use in routes, and material quota formulas. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/process/resources")
public class ProcessResourceController {

    private final ProcessResourceService resources;

    @GetMapping
    public R<PageResult<ResourceVO>> page(@RequestParam(required = false) String keyword, @RequestParam(required = false) String type,
                                          @RequestParam(required = false) String state,
                                          @RequestParam(defaultValue = "false") boolean problemOnly,
                                          @RequestParam(defaultValue = "1") int current, @RequestParam(defaultValue = "20") int size) {
        return R.ok(resources.page(keyword, type, state, problemOnly, current, Math.min(size, 200)));
    }

    @PostMapping
    public R<ResourceVO> create(@RequestBody JsonNode b) {
        return R.ok(resources.save(null, cmd(b)));
    }

    @PutMapping("/{id}")
    public R<ResourceVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(resources.save(id, cmd(b)));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        resources.delete(id);
        return R.ok();
    }

    @GetMapping("/{id}/usage")
    public R<List<ProcessResourceService.UsageVO>> usage(@PathVariable Long id) {
        return R.ok(resources.usage(id));
    }

    @GetMapping("/of-route/{routeId}")
    public R<List<OpResourceVO>> ofRoute(@PathVariable Long routeId) {
        return R.ok(resources.ofRoute(routeId));
    }

    @PostMapping("/of-operation/{operationId}")
    public R<List<OpResourceVO>> bind(@PathVariable Long operationId, @RequestBody JsonNode b) {
        return R.ok(resources.bind(operationId, Body.id(b, "resourceId"), Body.integer(b, "quantity"), Body.text(b, "remark")));
    }

    @DeleteMapping("/links/{linkId}")
    public R<List<OpResourceVO>> unbind(@PathVariable Long linkId) {
        return R.ok(resources.unbind(linkId));
    }

    @GetMapping("/formulas")
    public R<List<FormulaVO>> formulas() {
        return R.ok(resources.formulas());
    }

    @PostMapping("/formulas")
    public R<FormulaVO> createFormula(@RequestBody FormulaVO b) {
        return R.ok(resources.saveFormula(null, b));
    }

    @PutMapping("/formulas/{id}")
    public R<FormulaVO> updateFormula(@PathVariable Long id, @RequestBody FormulaVO b) {
        return R.ok(resources.saveFormula(id, b));
    }

    @DeleteMapping("/formulas/{id}")
    public R<Void> deleteFormula(@PathVariable Long id) {
        resources.deleteFormula(id);
        return R.ok();
    }

    @PostMapping("/formulas/{id}/calculate")
    public R<ProcessResourceService.QuotaResult> calculate(@PathVariable Long id, @RequestBody JsonNode b) {
        Map<String, BigDecimal> values = new HashMap<>();
        b.fieldNames().forEachRemaining(f -> {
            BigDecimal v = Body.decimal(b, f);
            if (v != null) {
                values.put(f, v);
            }
        });
        return R.ok(resources.calculate(id, values));
    }

    private static ResourceCmd cmd(JsonNode b) {
        return new ResourceCmd(Body.text(b, "resourceCode"), Body.text(b, "name"), Body.text(b, "resourceType"), Body.text(b, "spec"),
                Body.text(b, "workCenterCode"), Body.integer(b, "quantity"), Body.text(b, "stateCode"), Body.date(b, "calibrationDue"),
                Body.text(b, "remark"));
    }
}
