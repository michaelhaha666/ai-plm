package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.ProcessCardService;
import com.aiplm.plm.core.service.ProcessCardService.CardVO;
import com.aiplm.plm.core.service.ProcessCardService.DetailVO;
import com.aiplm.plm.core.service.ProcessCardService.TemplateVO;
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

import java.util.List;

/** Process cards, their layouts and handing them out to the shop floor. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/process/cards")
public class ProcessCardController {

    private final ProcessCardService cards;

    @GetMapping
    public R<PageResult<CardVO>> page(@RequestParam(required = false) String keyword, @RequestParam(required = false) String state,
                                      @RequestParam(required = false) Long routeId, @RequestParam(defaultValue = "1") int current,
                                      @RequestParam(defaultValue = "20") int size) {
        return R.ok(cards.page(keyword, state, routeId, current, Math.min(size, 200)));
    }

    @PostMapping
    public R<List<CardVO>> generate(@RequestBody JsonNode b) {
        return R.ok(cards.generate(Body.text(b, "routeCode"), Body.id(b, "templateId"), Body.ids(b, "operationIds")));
    }

    @GetMapping("/{id}")
    public R<DetailVO> detail(@PathVariable Long id) {
        return R.ok(cards.detail(id));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        cards.delete(id);
        return R.ok();
    }

    @PostMapping("/{id}/submit")
    public R<DetailVO> submit(@PathVariable Long id) {
        return R.ok(cards.submit(id));
    }

    @PostMapping("/{id}/approve")
    public R<DetailVO> approve(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(cards.approve(id, Body.text(b, "comment")));
    }

    @PostMapping("/{id}/reject")
    public R<DetailVO> reject(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(cards.reject(id, Body.text(b, "comment")));
    }

    @PostMapping("/{id}/obsolete")
    public R<DetailVO> obsolete(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(cards.obsolete(id, Body.text(b, "comment")));
    }

    @PostMapping("/{id}/issues")
    public R<DetailVO> issue(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(cards.issue(id, Body.text(b, "station"), Body.id(b, "receiverId")));
    }

    @PostMapping("/issues/{issueId}/ack")
    public R<DetailVO> acknowledge(@PathVariable Long issueId) {
        return R.ok(cards.acknowledge(issueId));
    }

    @PostMapping("/issues/{issueId}/recall")
    public R<DetailVO> recall(@PathVariable Long issueId) {
        return R.ok(cards.recall(issueId));
    }

    @GetMapping("/templates")
    public R<List<TemplateVO>> templates(@RequestParam(defaultValue = "false") boolean all) {
        return R.ok(cards.templates(all));
    }

    @PostMapping("/templates")
    public R<TemplateVO> createTemplate(@RequestBody JsonNode b) {
        return R.ok(save(null, b));
    }

    @PutMapping("/templates/{id}")
    public R<TemplateVO> updateTemplate(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(save(id, b));
    }

    @DeleteMapping("/templates/{id}")
    public R<Void> deleteTemplate(@PathVariable Long id) {
        cards.deleteTemplate(id);
        return R.ok();
    }

    private TemplateVO save(Long id, JsonNode b) {
        return cards.saveTemplate(id, Body.text(b, "tplCode"), Body.text(b, "name"), Body.text(b, "cardType"), b.get("layout"),
                Body.bool(b, "enabled", true));
    }
}
