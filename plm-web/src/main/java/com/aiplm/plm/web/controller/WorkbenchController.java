package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.DocSearchService;
import com.aiplm.plm.core.service.WorkbenchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The personal page and the search in document contents. */
@RestController
@RequiredArgsConstructor
public class WorkbenchController {

    private final WorkbenchService workbench;
    private final DocSearchService search;

    @GetMapping("/api/workbench")
    public R<WorkbenchService.Workbench> workbench() {
        return R.ok(workbench.mine());
    }

    @GetMapping("/api/doc-search")
    public R<DocSearchService.SearchResult> search(@RequestParam String q,
                                                   @RequestParam(required = false) String category,
                                                   @RequestParam(required = false) String state,
                                                   @RequestParam(defaultValue = "false") boolean contentOnly,
                                                   @RequestParam(defaultValue = "1") int current,
                                                   @RequestParam(defaultValue = "20") int size) {
        return R.ok(search.search(q, category, state, contentOnly, current, Math.min(size, 100)));
    }

    @GetMapping("/api/doc-search/status")
    public R<DocSearchService.IndexStatus> status() {
        return R.ok(search.status());
    }

    @PostMapping("/api/doc-search/rebuild")
    public R<DocSearchService.IndexStatus> rebuild() {
        search.rebuild();
        return R.ok(search.status());
    }
}
