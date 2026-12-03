package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.WorkTaskService;
import com.aiplm.plm.core.service.WorkTaskService.Assignee;
import com.aiplm.plm.core.service.WorkTaskService.SaveCmd;
import com.aiplm.plm.core.service.WorkTaskService.Summary;
import com.aiplm.plm.core.service.WorkTaskService.TaskDetailVO;
import com.aiplm.plm.core.service.WorkTaskService.TaskVO;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * 临时任务（registry task-temp）。动作按钮以详情里的 {@code actions} 为准，前端不重算权限。
 * ★ id 一律字符串进出（雪花 ID，docs/20 坑 11）。
 */
@RestController
@RequestMapping("/api/tasks")
public class WorkTaskController {

    private final WorkTaskService service;

    public WorkTaskController(WorkTaskService service) {
        this.service = service;
    }

    /** scope：ASSIGNED（默认）/ CREATED / POOL / ALL；state 可传 OPEN_ALL = 全部未结束 */
    @GetMapping
    public R<PageResult<TaskVO>> page(@RequestParam(required = false) String scope,
                                      @RequestParam(required = false) String state,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(defaultValue = "false") boolean overdueOnly,
                                      @RequestParam(defaultValue = "1") int current,
                                      @RequestParam(defaultValue = "20") int size) {
        return R.ok(service.page(scope, state, keyword, overdueOnly, current, size));
    }

    @GetMapping("/summary")
    public R<Summary> summary() {
        return R.ok(service.summary());
    }

    @GetMapping("/assignees")
    public R<List<Assignee>> assignees(@RequestParam(required = false) String keyword) {
        return R.ok(service.assignees(keyword));
    }

    @GetMapping("/{id}")
    public R<TaskDetailVO> detail(@PathVariable Long id) {
        return R.ok(service.detail(id));
    }

    @PostMapping
    public R<TaskDetailVO> create(@RequestBody JsonNode b) {
        return R.ok(service.create(cmd(b)));
    }

    @PutMapping("/{id}")
    public R<TaskDetailVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.update(id, cmd(b)));
    }

    @PostMapping("/{id}/claim")
    public R<TaskDetailVO> claim(@PathVariable Long id) {
        return R.ok(service.claim(id));
    }

    @PostMapping("/{id}/start")
    public R<TaskDetailVO> start(@PathVariable Long id) {
        return R.ok(service.start(id));
    }

    @PostMapping("/{id}/transfer")
    public R<TaskDetailVO> transfer(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.transfer(id, id(b, "toUserId"), text(b, "comment")));
    }

    @PostMapping("/{id}/done")
    public R<TaskDetailVO> done(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.done(id, text(b, "resultNote")));
    }

    @PostMapping("/{id}/cancel")
    public R<TaskDetailVO> cancel(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.cancel(id, text(b, "comment")));
    }

    @PostMapping("/{id}/reopen")
    public R<TaskDetailVO> reopen(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.reopen(id, text(b, "comment")));
    }

    // ---------------- JSON 取值 ----------------

    private static SaveCmd cmd(JsonNode b) {
        return new SaveCmd(text(b, "title"), text(b, "description"), text(b, "category"), text(b, "priority"),
                id(b, "assigneeId"), date(b, "dueDate"), text(b, "refType"), id(b, "refId"));
    }

    private static String text(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static Long id(JsonNode b, String f) {
        String s = text(b, f);
        try {
            return s == null || s.isBlank() ? null : Long.valueOf(s.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, f + " 不是合法的 id");
        }
    }

    private static LocalDate date(JsonNode b, String f) {
        String s = text(b, f);
        try {
            return s == null || s.isBlank() ? null : LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, f + " 应为 yyyy-MM-dd");
        }
    }
}
