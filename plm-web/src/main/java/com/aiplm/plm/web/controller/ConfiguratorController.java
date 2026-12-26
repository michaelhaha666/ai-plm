package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.ConfiguratorService;
import com.aiplm.plm.core.service.ConfiguratorService.DetailVO;
import com.aiplm.plm.core.service.ConfiguratorService.InstanceDetail;
import com.aiplm.plm.core.service.ConfiguratorService.InstanceVO;
import com.aiplm.plm.core.service.ConfiguratorService.ItemVO;
import com.aiplm.plm.core.service.ConfiguratorService.Option;
import com.aiplm.plm.core.service.ConfiguratorService.RuleVO;
import com.aiplm.plm.core.service.ConfiguratorService.Selection;
import com.aiplm.plm.core.service.ConfiguratorService.VariableVO;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Configurable products, their variables and rules, and the variants made from them. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/configurator")
public class ConfiguratorController {

    private final ConfiguratorService configurator;

    @GetMapping("/items")
    public R<PageResult<ItemVO>> page(@RequestParam(required = false) String keyword, @RequestParam(defaultValue = "1") int current,
                                      @RequestParam(defaultValue = "20") int size) {
        return R.ok(configurator.page(keyword, current, Math.min(size, 200)));
    }

    @GetMapping("/items/{id}")
    public R<DetailVO> detail(@PathVariable Long id) {
        return R.ok(configurator.detail(id));
    }

    @PostMapping("/items")
    public R<DetailVO> create(@RequestBody JsonNode b) {
        return R.ok(save(null, b));
    }

    @PutMapping("/items/{id}")
    public R<DetailVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(save(id, b));
    }

    @DeleteMapping("/items/{id}")
    public R<Void> delete(@PathVariable Long id) {
        configurator.delete(id);
        return R.ok();
    }

    @PostMapping("/items/{id}/variables")
    public R<DetailVO> createVariable(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(configurator.saveVariable(id, null, variable(b)));
    }

    @PutMapping("/items/{id}/variables/{variableId}")
    public R<DetailVO> updateVariable(@PathVariable Long id, @PathVariable Long variableId, @RequestBody JsonNode b) {
        return R.ok(configurator.saveVariable(id, variableId, variable(b)));
    }

    @DeleteMapping("/items/{id}/variables/{variableId}")
    public R<DetailVO> deleteVariable(@PathVariable Long id, @PathVariable Long variableId) {
        return R.ok(configurator.deleteVariable(id, variableId));
    }

    @PostMapping("/items/{id}/rules")
    public R<DetailVO> createRule(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(configurator.saveRule(id, null, rule(b)));
    }

    @PutMapping("/items/{id}/rules/{ruleId}")
    public R<DetailVO> updateRule(@PathVariable Long id, @PathVariable Long ruleId, @RequestBody JsonNode b) {
        return R.ok(configurator.saveRule(id, ruleId, rule(b)));
    }

    @DeleteMapping("/items/{id}/rules/{ruleId}")
    public R<DetailVO> deleteRule(@PathVariable Long id, @PathVariable Long ruleId) {
        return R.ok(configurator.deleteRule(id, ruleId));
    }

    @GetMapping("/items/{id}/check")
    public R<ConfiguratorService.CheckResult> check(@PathVariable Long id) {
        return R.ok(configurator.check(id));
    }

    @PostMapping("/items/{id}/evaluate")
    public R<ConfiguratorService.Result> evaluate(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(configurator.evaluate(id, selection(b)));
    }

    @PostMapping("/items/{id}/instances")
    public R<InstanceDetail> createInstance(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(configurator.createInstance(id, Body.text(b, "name"), selection(b), Body.text(b, "remark")));
    }

    @GetMapping("/instances")
    public R<PageResult<InstanceVO>> instances(@RequestParam(required = false) Long itemId, @RequestParam(required = false) String keyword,
                                               @RequestParam(defaultValue = "1") int current, @RequestParam(defaultValue = "20") int size) {
        return R.ok(configurator.pageInstances(itemId, keyword, current, Math.min(size, 200)));
    }

    @GetMapping("/instances/{id}")
    public R<InstanceDetail> instance(@PathVariable Long id) {
        return R.ok(configurator.instance(id));
    }

    @DeleteMapping("/instances/{id}")
    public R<Void> deleteInstance(@PathVariable Long id) {
        configurator.deleteInstance(id);
        return R.ok();
    }

    @GetMapping("/instances/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id) {
        return Download.xlsx("选配BOM.xlsx", configurator.exportInstance(id));
    }

    private DetailVO save(Long id, JsonNode b) {
        return configurator.save(id, Body.text(b, "itemCode"), Body.text(b, "name"), Body.id(b, "rootPartId"), Body.text(b, "description"));
    }

    private static VariableVO variable(JsonNode b) {
        List<Option> options = new ArrayList<>();
        b.path("options").forEach(o -> options.add(new Option(Body.text(o, "value"), Body.text(o, "label"))));
        return new VariableVO(null, Body.text(b, "varCode"), Body.text(b, "name"), Body.text(b, "valueType"), options, Body.decimal(b, "min"),
                Body.decimal(b, "max"), Body.text(b, "defaultValue"), Body.bool(b, "required", true), order(b));
    }

    private static RuleVO rule(JsonNode b) {
        return new RuleVO(null, Body.text(b, "ruleType"), Body.id(b, "parentPartId"), null, Body.id(b, "childPartId"), null, null,
                Body.text(b, "lineNumber"), Body.text(b, "expression"), Body.text(b, "message"), order(b), false);
    }

    private static int order(JsonNode b) {
        Integer n = Body.integer(b, "sortOrder");
        return n == null ? 0 : n;
    }

    private static Selection selection(JsonNode b) {
        Map<String, String> values = new HashMap<>();
        b.path("values").fields().forEachRemaining(e -> values.put(e.getKey(), e.getValue().isNull() ? null : e.getValue().asText()));
        return new Selection(values, Body.date(b, "asOf"), Body.text(b, "serial"));
    }
}
