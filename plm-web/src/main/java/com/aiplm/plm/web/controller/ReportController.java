package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.DashboardVO;
import com.aiplm.plm.core.dto.ReportVO;
import com.aiplm.plm.core.service.ReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 企业报表与看板（只读）。期间 from / to 含两端，缺省最近 30 天；orgId 含下级组织。
 */
@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final ReportService service;
    private final AclService aclService;

    public ReportController(ReportService service, AclService aclService) {
        this.service = service;
        this.aclService = aclService;
    }

    /** A report shows data of one domain, so it needs READ on that domain; an unknown kind is rejected by the service. */
    private void requireReport(String kind) {
        String target = switch (kind == null ? "" : kind.toUpperCase()) {
            case "PART" -> AclTargets.PART;
            case "DOC" -> AclTargets.DOC;
            case "BOM" -> AclTargets.BOM;
            case "CHANGE" -> AclTargets.CHANGE;
            default -> AclTargets.CONTAINER;
        };
        aclService.requireDomainPerm(UserContext.get(), target, PermBits.READ);
    }

    @GetMapping("/dashboard")
    public R<DashboardVO> dashboard(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                    @RequestParam(required = false) Long orgId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CONTAINER, PermBits.READ);
        return R.ok(service.dashboard(new ReportService.Query(from, to, orgId)));
    }

    @GetMapping("/orgs")
    public R<List<Map<String, Object>>> orgs() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.CONTAINER, PermBits.READ);
        return R.ok(service.orgOptions());
    }

    /** kind：PART / DOC / BOM / CHANGE；view 仅变更报表用（CREATED / BACKLOG / ECO_CLOSED） */
    @GetMapping("/{kind}")
    public R<ReportVO> report(@PathVariable String kind,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                              @RequestParam(required = false) Long orgId,
                              @RequestParam(required = false) String view) {
        requireReport(kind);
        return R.ok(service.report(kind, new ReportService.Query(from, to, orgId, view)));
    }

    @GetMapping("/{kind}/export")
    public ResponseEntity<byte[]> export(@PathVariable String kind,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                         @RequestParam(required = false) Long orgId,
                                         @RequestParam(required = false) String view) {
        requireReport(kind);
        byte[] xlsx = service.export(kind, new ReportService.Query(from, to, orgId, view));
        String name = "report-" + kind.toLowerCase() + "-" + (to == null ? LocalDate.now() : to) + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(xlsx);
    }
}
