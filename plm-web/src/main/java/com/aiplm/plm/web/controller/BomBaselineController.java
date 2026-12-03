package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.BaselineVO;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.SaveBaselineCmd;
import com.aiplm.plm.core.service.BaselineService;
import com.fasterxml.jackson.databind.JsonNode;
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

/**
 * BOM 基线（P3）。
 *
 * <p>★ body 里的 id 一律按<b>文本</b>解析（前端雪花 ID 恒为字符串，docs/20 坑 11）。
 * <p>★ 状态动作各一个端点（freeze / release / obsolete），不走通用 transition：
 * 冻结要抄快照内容、作废要必填原因，它们不是"改个状态码"。
 */
@RestController
@RequestMapping("/api/bom/baselines")
public class BomBaselineController {

    private final BaselineService service;

    public BomBaselineController(BaselineService service) {
        this.service = service;
    }

    @GetMapping
    public R<List<BaselineVO>> list(@RequestParam(required = false) Long partId,
                                    @RequestParam(required = false) String state,
                                    @RequestParam(required = false) String keyword) {
        return R.ok(service.list(partId, state, keyword));
    }

    @GetMapping("/{id}")
    public R<BaselineVO> get(@PathVariable Long id) {
        return R.ok(service.get(id));
    }

    @PostMapping
    public R<BaselineVO> create(@RequestBody JsonNode b) {
        return R.ok(service.create(cmd(null, b)));
    }

    @PutMapping("/{id}")
    public R<BaselineVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.update(id, cmd(String.valueOf(id), b)));
    }

    @PostMapping("/{id}/freeze")
    public R<BaselineVO> freeze(@PathVariable Long id) {
        return R.ok(service.freeze(id));
    }

    @PostMapping("/{id}/release")
    public R<BaselineVO> release(@PathVariable Long id) {
        return R.ok(service.release(id));
    }

    @PostMapping("/{id}/obsolete")
    public R<BaselineVO> obsolete(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(service.obsolete(id, text(b, "reason")));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return R.ok();
    }

    /** 两条已冻结基线的差异（只读冻结副本） */
    @GetMapping("/compare")
    public R<BomDiffVO> compare(@RequestParam Long fromId, @RequestParam Long toId) {
        return R.ok(service.compare(fromId, toId));
    }

    private static SaveBaselineCmd cmd(String id, JsonNode b) {
        return new SaveBaselineCmd(id, text(b, "baselineCode"), text(b, "name"), text(b, "partId"),
                text(b, "partRevisionId"), text(b, "structureId"), text(b, "snapshotId"),
                text(b, "description"), text(b, "baselineDate"), text(b, "changeId"));
    }

    private static String text(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }
}
