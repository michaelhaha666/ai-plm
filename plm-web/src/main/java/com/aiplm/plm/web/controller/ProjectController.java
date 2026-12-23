package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.ProjectService;
import com.aiplm.plm.core.service.ProjectService.DeliverableVO;
import com.aiplm.plm.core.service.ProjectService.DepVO;
import com.aiplm.plm.core.service.ProjectService.DetailVO;
import com.aiplm.plm.core.service.ProjectService.MemberVO;
import com.aiplm.plm.core.service.ProjectService.ProjectCmd;
import com.aiplm.plm.core.service.ProjectService.ProjectVO;
import com.aiplm.plm.core.service.ProjectService.TaskCmd;
import com.aiplm.plm.core.service.ProjectService.TaskVO;
import com.aiplm.plm.core.service.ProjectService.TimesheetVO;
import com.aiplm.plm.web.support.Body;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Projects, tasks, deliverables and time sheets. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projects;

    @GetMapping
    public R<PageResult<ProjectVO>> page(@RequestParam(required = false) String keyword, @RequestParam(required = false) String state,
                                         @RequestParam(defaultValue = "false") boolean mine, @RequestParam(defaultValue = "1") int current,
                                         @RequestParam(defaultValue = "20") int size) {
        return R.ok(projects.page(keyword, state, mine, current, Math.min(size, 200)));
    }

    @PostMapping
    public R<DetailVO> create(@RequestBody JsonNode b) {
        return R.ok(projects.save(null, cmd(b)));
    }

    @GetMapping("/{id}")
    public R<DetailVO> detail(@PathVariable Long id) {
        return R.ok(projects.detail(id));
    }

    @PutMapping("/{id}")
    public R<DetailVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(projects.save(id, cmd(b)));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        projects.delete(id);
        return R.ok();
    }

    @PutMapping("/{id}/members")
    public R<DetailVO> members(@PathVariable Long id, @RequestBody JsonNode b) {
        List<MemberVO> list = new ArrayList<>();
        b.path("members").forEach(m -> list.add(new MemberVO(Body.id(m, "userId"), null, Body.text(m, "role"))));
        return R.ok(projects.setMembers(id, list));
    }

    /** Body: {@code action} (START, HOLD, RESUME, CLOSE, CANCEL) and optionally {@code reason}. */
    @PostMapping("/{id}/transition")
    public R<DetailVO> transition(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(projects.transition(id, Body.text(b, "action"), Body.text(b, "reason")));
    }

    @GetMapping("/{id}/tasks")
    public R<List<TaskVO>> tasks(@PathVariable Long id) {
        return R.ok(projects.tasks(id));
    }

    @PostMapping("/{id}/tasks")
    public R<List<TaskVO>> createTask(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(projects.saveTask(id, null, task(b)));
    }

    @PutMapping("/{id}/tasks/{taskId}")
    public R<List<TaskVO>> updateTask(@PathVariable Long id, @PathVariable Long taskId, @RequestBody JsonNode b) {
        return R.ok(projects.saveTask(id, taskId, task(b)));
    }

    @DeleteMapping("/{id}/tasks/{taskId}")
    public R<List<TaskVO>> deleteTask(@PathVariable Long id, @PathVariable Long taskId) {
        return R.ok(projects.deleteTask(id, taskId));
    }

    @PutMapping("/{id}/tasks/{taskId}/predecessors")
    public R<List<TaskVO>> predecessors(@PathVariable Long id, @PathVariable Long taskId, @RequestBody JsonNode b) {
        List<DepVO> list = new ArrayList<>();
        b.path("predecessors").forEach(d -> {
            Integer lag = Body.integer(d, "lagDays");
            list.add(new DepVO(Body.id(d, "predecessorId"), null, lag == null ? 0 : lag));
        });
        return R.ok(projects.setPredecessors(id, taskId, list));
    }

    @PostMapping("/{id}/reschedule")
    public R<List<TaskVO>> reschedule(@PathVariable Long id) {
        return R.ok(projects.reschedule(id));
    }

    @PostMapping("/tasks/{taskId}/report")
    public R<List<TaskVO>> report(@PathVariable Long taskId, @RequestBody JsonNode b) {
        return R.ok(projects.report(taskId, Body.integer(b, "progress"), Body.text(b, "stateCode")));
    }

    @GetMapping("/{id}/deliverables")
    public R<List<DeliverableVO>> deliverables(@PathVariable Long id) {
        return R.ok(projects.deliverables(id));
    }

    @PostMapping("/{id}/deliverables")
    public R<List<DeliverableVO>> createDeliverable(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(projects.saveDeliverable(id, null, Body.text(b, "name"), Body.id(b, "taskId"), Body.bool(b, "required", true)));
    }

    @PutMapping("/{id}/deliverables/{deliverableId}")
    public R<List<DeliverableVO>> updateDeliverable(@PathVariable Long id, @PathVariable Long deliverableId, @RequestBody JsonNode b) {
        return R.ok(projects.saveDeliverable(id, deliverableId, Body.text(b, "name"), Body.id(b, "taskId"), Body.bool(b, "required", true)));
    }

    @DeleteMapping("/{id}/deliverables/{deliverableId}")
    public R<List<DeliverableVO>> deleteDeliverable(@PathVariable Long id, @PathVariable Long deliverableId) {
        return R.ok(projects.deleteDeliverable(id, deliverableId));
    }

    @PostMapping("/deliverables/{deliverableId}/submit")
    public R<List<DeliverableVO>> submitDeliverable(@PathVariable Long deliverableId, @RequestBody JsonNode b) {
        return R.ok(projects.submitDeliverable(deliverableId, Body.text(b, "targetType"), Body.id(b, "targetId")));
    }

    @PostMapping("/deliverables/{deliverableId}/review")
    public R<List<DeliverableVO>> reviewDeliverable(@PathVariable Long deliverableId, @RequestBody JsonNode b) {
        return R.ok(projects.reviewDeliverable(deliverableId, Body.bool(b, "approve", false), Body.text(b, "comment")));
    }

    @GetMapping("/timesheets")
    public R<List<TimesheetVO>> timesheets(@RequestParam(defaultValue = "MINE") String scope, @RequestParam(required = false) Long projectId,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return R.ok(projects.timesheets(scope, projectId, from, to));
    }

    @PostMapping("/timesheets")
    public R<Void> book(@RequestBody JsonNode b) {
        projects.book(Body.id(b, "taskId"), Body.date(b, "workDate"), Body.decimal(b, "hours"), Body.text(b, "note"));
        return R.ok();
    }

    @PostMapping("/timesheets/submit")
    public R<Integer> submitHours(@RequestBody JsonNode b) {
        return R.ok(projects.submitHours(Body.date(b, "from"), Body.date(b, "to")));
    }

    @PostMapping("/timesheets/review")
    public R<Integer> reviewHours(@RequestBody JsonNode b) {
        return R.ok(projects.reviewHours(Body.ids(b, "ids"), Body.bool(b, "approve", false), Body.text(b, "comment")));
    }

    private static ProjectCmd cmd(JsonNode b) {
        return new ProjectCmd(Body.text(b, "name"), Body.text(b, "category"), Body.id(b, "managerId"), Body.id(b, "rootPartId"),
                Body.date(b, "planStart"), Body.date(b, "planEnd"), Body.text(b, "description"));
    }

    private static TaskCmd task(JsonNode b) {
        return new TaskCmd(Body.id(b, "parentId"), Body.text(b, "name"), Body.text(b, "taskType"), Body.id(b, "assigneeId"),
                Body.date(b, "planStart"), Body.date(b, "planEnd"), Body.decimal(b, "planHours"), Body.integer(b, "sortOrder"),
                Body.text(b, "description"));
    }
}
