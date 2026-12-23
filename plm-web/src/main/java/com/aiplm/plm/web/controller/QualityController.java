package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.QualityService;
import com.aiplm.plm.core.service.QualityService.DetailVO;
import com.aiplm.plm.core.service.QualityService.InspectionCmd;
import com.aiplm.plm.core.service.QualityService.InspectionVO;
import com.aiplm.plm.core.service.QualityService.IssueCmd;
import com.aiplm.plm.core.service.QualityService.IssueVO;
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

/** Quality issues, inspection results and tracing. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/quality")
public class QualityController {

    private final QualityService quality;

    @GetMapping("/issues")
    public R<PageResult<IssueVO>> issues(@RequestParam(required = false) String keyword, @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String severity, @RequestParam(required = false) Long partId,
                                         @RequestParam(defaultValue = "false") boolean mine, @RequestParam(defaultValue = "1") int current,
                                         @RequestParam(defaultValue = "20") int size) {
        return R.ok(quality.page(keyword, state, severity, partId, mine, current, Math.min(size, 200)));
    }

    @GetMapping("/summary")
    public R<QualityService.Summary> summary() {
        return R.ok(quality.summary());
    }

    @GetMapping("/issues/{id}")
    public R<DetailVO> issue(@PathVariable Long id) {
        return R.ok(quality.detail(id));
    }

    @PostMapping("/issues")
    public R<DetailVO> create(@RequestBody JsonNode b) {
        return R.ok(quality.save(null, issue(b)));
    }

    @PutMapping("/issues/{id}")
    public R<DetailVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(quality.save(id, issue(b)));
    }

    /** Body: {@code action} (START, CAUSE, ACTION, PASS, FAIL, CANCEL) and {@code text}. */
    @PostMapping("/issues/{id}/transition")
    public R<DetailVO> transition(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(quality.transition(id, String.valueOf(Body.text(b, "action")), Body.text(b, "text")));
    }

    @PostMapping("/issues/{id}/change")
    public R<DetailVO> requestChange(@PathVariable Long id) {
        return R.ok(quality.requestChange(id));
    }

    @GetMapping("/inspections")
    public R<PageResult<InspectionVO>> inspections(@RequestParam(required = false) String keyword, @RequestParam(required = false) String result,
                                                   @RequestParam(required = false) Long partId, @RequestParam(defaultValue = "1") int current,
                                                   @RequestParam(defaultValue = "20") int size) {
        return R.ok(quality.pageInspections(keyword, result, partId, current, Math.min(size, 200)));
    }

    @PostMapping("/inspections")
    public R<InspectionVO> createInspection(@RequestBody JsonNode b) {
        return R.ok(quality.saveInspection(null, inspection(b)));
    }

    @PutMapping("/inspections/{id}")
    public R<InspectionVO> updateInspection(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(quality.saveInspection(id, inspection(b)));
    }

    @DeleteMapping("/inspections/{id}")
    public R<Void> deleteInspection(@PathVariable Long id) {
        quality.deleteInspection(id);
        return R.ok();
    }

    @GetMapping("/trace/{partId}")
    public R<QualityService.TraceVO> trace(@PathVariable Long partId) {
        return R.ok(quality.trace(partId));
    }

    private static IssueCmd issue(JsonNode b) {
        return new IssueCmd(Body.text(b, "title"), Body.text(b, "sourceType"), Body.text(b, "severity"), Body.text(b, "description"),
                Body.id(b, "partId"), Body.text(b, "batchNo"), Body.decimal(b, "defectQty"), Body.date(b, "foundDate"), Body.id(b, "assigneeId"),
                Body.date(b, "dueDate"), Body.id(b, "projectId"), Body.text(b, "externalRef"), Body.text(b, "externalUrl"));
    }

    private static InspectionCmd inspection(JsonNode b) {
        return new InspectionCmd(Body.text(b, "inspectionNo"), Body.text(b, "inspectionType"), Body.id(b, "partId"), Body.id(b, "issueId"),
                Body.text(b, "batchNo"), Body.text(b, "result"), Body.decimal(b, "inspectedQty"), Body.decimal(b, "defectQty"),
                Body.date(b, "inspectedOn"), Body.text(b, "externalUrl"), Body.text(b, "remark"));
    }
}
