package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.Project;
import com.aiplm.plm.core.domain.ProjectDeliverable;
import com.aiplm.plm.core.domain.ProjectMember;
import com.aiplm.plm.core.domain.ProjectTask;
import com.aiplm.plm.core.domain.ProjectTaskDep;
import com.aiplm.plm.core.domain.ProjectTimesheet;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.ProjectDeliverableMapper;
import com.aiplm.plm.core.mapper.ProjectMapper;
import com.aiplm.plm.core.mapper.ProjectMemberMapper;
import com.aiplm.plm.core.mapper.ProjectTaskDepMapper;
import com.aiplm.plm.core.mapper.ProjectTaskMapper;
import com.aiplm.plm.core.mapper.ProjectTimesheetMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Projects with work breakdown, dependencies, deliverables and time sheets.
 *
 * <p>Who may do what: everybody with read permission on projects sees all of them, members and the manager
 * see theirs in any case. A project is run by its manager; people with the right to change states on
 * projects (a project office) can stand in for any manager. A task is reported on by its assignee.
 * Nobody approves their own deliverables or hours.
 */
@Service
@RequiredArgsConstructor
public class ProjectService implements TodoSource {

    private static final Set<String> TASK_TYPES = Set.of("PHASE", "TASK", "MILESTONE");
    private static final Set<String> TASK_STATES = Set.of("TODO", "DOING", "DONE", "CANCELLED");
    private static final Set<String> ENDED = Set.of("DONE", "CANCELLED");
    private static final int MAX_TASKS = 2000;
    private static final String LINK = "/project/plan?id=";

    private final ProjectMapper mapper;
    private final ProjectMemberMapper memberMapper;
    private final ProjectTaskMapper taskMapper;
    private final ProjectTaskDepMapper depMapper;
    private final ProjectDeliverableMapper deliverableMapper;
    private final ProjectTimesheetMapper timesheetMapper;
    private final PartMapper partMapper;
    private final DocMapper docMapper;
    private final MdDictService dictService;
    private final NumberGeneratorService numbers;
    private final DirectoryService directory;
    private final CapabilityService capabilities;
    private final AclService aclService;
    private final AuditService auditService;

    public record ProjectCmd(String name, String category, Long managerId, Long rootPartId, LocalDate planStart,
                             LocalDate planEnd, String description) {
    }

    /** @param light GREEN, YELLOW or RED, null for projects that are not running; {@code lightReason} says why */
    public record ProjectVO(Long id, String projectNo, String name, String category, String stateCode, Long managerId,
                            String managerName, Long rootPartId, String rootPartNumber, String rootPartName,
                            LocalDate planStart, LocalDate planEnd, LocalDate actualStart, LocalDate actualEnd,
                            String description, int progress, int taskCount, int overdueCount, BigDecimal planHours,
                            BigDecimal approvedHours, String light, String lightReason) {
    }

    public record MemberVO(Long userId, String name, String role) {
    }

    public record DetailVO(ProjectVO project, List<MemberVO> members, List<String> actions, boolean canManage) {
    }

    public record TaskCmd(Long parentId, String name, String taskType, Long assigneeId, LocalDate planStart,
                          LocalDate planEnd, BigDecimal planHours, Integer sortOrder, String description) {
    }

    public record DepVO(Long predecessorId, String predecessorName, int lagDays) {
    }

    /**
     * @param hours    approved hours
     * @param slack    days the task can slip without moving the end of the project; null without dates
     * @param critical slack is zero
     * @param conflict planned to start before a predecessor is finished
     * @param canReport the reader may report progress
     */
    public record TaskVO(Long id, Long parentId, String name, String taskType, String stateCode, Long assigneeId,
                         String assigneeName, LocalDate planStart, LocalDate planEnd, LocalDate actualStart,
                         LocalDate actualEnd, BigDecimal planHours, BigDecimal hours, int progress, int sortOrder,
                         String description, List<DepVO> predecessors, Integer slack, boolean critical, boolean conflict,
                         boolean overdue, boolean canReport) {
    }

    public record DeliverableVO(Long id, Long taskId, String taskName, String name, boolean required, String targetType,
                                Long targetId, String targetCode, String targetName, String targetState, String stateCode,
                                String submittedByName, LocalDateTime submittedAt, String reviewedByName,
                                LocalDateTime reviewedAt, String reviewComment, boolean canSubmit, boolean canReview) {
    }

    public record TimesheetVO(Long id, Long projectId, String projectNo, String projectName, Long taskId, String taskName,
                              Long userId, String userName, LocalDate workDate, BigDecimal hours, String note,
                              String stateCode, String reviewedByName, String reviewComment) {
    }

    // ------------------------------------------------------------------ projects

    public PageResult<ProjectVO> page(String keyword, String state, boolean mine, int current, int size) {
        long me = UserContext.get();
        LambdaQueryWrapper<Project> w = Wrappers.<Project>lambdaQuery().eq(Project::getTenantId, TenantContext.get())
                .eq(Project::getDeletedAt, 0L).eq(StringUtils.hasText(state), Project::getStateCode, state);
        if (mine || !aclService.can(me, AclTargets.PROJECT, 0L, PermBits.READ)) {
            List<Long> ids = memberMapper.selectList(Wrappers.<ProjectMember>lambdaQuery().eq(ProjectMember::getUserId, me)
                    .eq(ProjectMember::getDeletedAt, 0L)).stream().map(ProjectMember::getProjectId).toList();
            w.and(x -> x.eq(Project::getManagerId, me).or(!ids.isEmpty()).in(!ids.isEmpty(), Project::getId, ids));
        }
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(Project::getProjectNo, k).or().like(Project::getName, k));
        }
        Page<Project> p = mapper.selectPage(Page.of(current, size), w.orderByDesc(Project::getId));
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), toVOs(p.getRecords()));
    }

    public DetailVO detail(Long id) {
        Project p = visible(id);
        long me = UserContext.get();
        boolean manage = canManage(p, me);
        List<ProjectMember> members = members(id);
        Map<Long, String> names = directory.names(members.stream().map(ProjectMember::getUserId).toList());
        List<String> actions = new ArrayList<>();
        if (manage) {
            switch (p.getStateCode()) {
                case "DRAFT" -> actions.addAll(List.of("EDIT", "START", "CANCEL", "DELETE"));
                case "ACTIVE" -> actions.addAll(List.of("EDIT", "HOLD", "CLOSE", "CANCEL"));
                case "ON_HOLD" -> actions.addAll(List.of("EDIT", "RESUME", "CANCEL"));
                default -> { }
            }
        }
        return new DetailVO(toVOs(List.of(p)).get(0), members.stream()
                .map(m -> new MemberVO(m.getUserId(), names.get(m.getUserId()), m.getMemberRole())).toList(), actions, manage);
    }

    @Transactional(rollbackFor = Exception.class)
    public DetailVO save(Long id, ProjectCmd c) {
        capabilities.requireEffective("PROJECT_REF");
        Project p;
        if (id == null) {
            aclService.requireDomainPerm(UserContext.get(), AclTargets.PROJECT, PermBits.CREATE);
            p = new Project();
        } else {
            p = managedOpen(id);
        }
        p.setName(Records.text(c.name(), "项目名称", 200, true));
        p.setCategory(c.category() == null ? "NEW_PRODUCT" : c.category());
        if (dictService.listByType("PROJECT_CATEGORY").stream().noneMatch(d -> d.getDictCode().equals(p.getCategory()))) {
            throw Records.bad("项目类别不合法：" + p.getCategory());
        }
        p.setManagerId(c.managerId() == null ? UserContext.get() : c.managerId());
        directory.requireActive(p.getManagerId());
        if (c.rootPartId() != null && !Objects.equals(c.rootPartId(), p.getRootPartId())) {
            aclService.require(UserContext.get(), AclTargets.PART, c.rootPartId(), PermBits.READ);
            Part part = partMapper.selectById(c.rootPartId());
            if (part == null || !Objects.equals(part.getTenantId(), TenantContext.get()) || !Objects.equals(part.getDeletedAt(), 0L)) {
                throw Records.bad("物料不存在：" + c.rootPartId());
            }
        }
        p.setRootPartId(c.rootPartId());
        range(c.planStart(), c.planEnd());
        p.setPlanStart(c.planStart());
        p.setPlanEnd(c.planEnd());
        p.setDescription(Records.text(c.description(), "说明", 5000, false));
        try (var scope = auditService.scope()) {
            if (id == null) {
                p.setProjectNo(numbers.generate("PROJECT_NO"));
                p.setStateCode("DRAFT");
                Records.insert(mapper, p, "项目编号重复，请重试");
            } else {
                Records.update(mapper, p, "项目编号重复");
            }
            auditService.human(id == null ? "PROJECT_CREATE" : "PROJECT_UPDATE", AclTargets.PROJECT, p.getId(), p.getProjectNo(),
                    kv("name", p.getName(), "managerId", p.getManagerId()));
        }
        return detail(p.getId());
    }

    /** Replaces the team. People who still have open tasks cannot be left out. */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO setMembers(Long id, List<MemberVO> members) {
        Project p = managedOpen(id);
        Map<Long, String> wanted = new LinkedHashMap<>();
        for (MemberVO m : members) {
            directory.requireActive(m.userId());
            wanted.put(m.userId(), Records.text(m.role(), "角色", 50, false));
        }
        Set<Long> busy = new HashSet<>();
        tasks0(id).stream().filter(t -> !ENDED.contains(t.getStateCode()) && t.getAssigneeId() != null).forEach(t -> busy.add(t.getAssigneeId()));
        try (var scope = auditService.scope()) {
            for (ProjectMember m : members(id)) {
                if (!wanted.containsKey(m.getUserId())) {
                    if (busy.contains(m.getUserId()) && !m.getUserId().equals(p.getManagerId())) {
                        throw BizException.of(ErrorCode.CONFLICT, directory.name(m.getUserId()) + " 还有没完成的任务，请先改派");
                    }
                    Records.delete(memberMapper, m.getId());
                } else {
                    m.setMemberRole(wanted.remove(m.getUserId()));
                    Records.update(memberMapper, m, "成员重复");
                }
            }
            wanted.forEach((user, role) -> addMember(id, user, role));
            auditService.human("PROJECT_MEMBERS", AclTargets.PROJECT, id, p.getProjectNo(), kv("count", members.size()));
        }
        return detail(id);
    }

    /** @param action START, HOLD, RESUME, CLOSE or CANCEL */
    @Transactional(rollbackFor = Exception.class)
    public DetailVO transition(Long id, String action, String reason) {
        DetailVO d = detail(id);
        if (!Set.of("START", "HOLD", "RESUME", "CLOSE", "CANCEL").contains(String.valueOf(action)) || !d.actions().contains(action)) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "项目当前状态下你不能做这一步");
        }
        String to = switch (action) {
            case "START", "RESUME" -> "ACTIVE";
            case "HOLD" -> "ON_HOLD";
            case "CLOSE" -> "CLOSED";
            default -> "CANCELLED";
        };
        if ("CLOSE".equals(action)) {
            long open = tasks0(id).stream().filter(t -> !"PHASE".equals(t.getTaskType()) && !ENDED.contains(t.getStateCode())).count();
            long missing = deliverables0(id).stream().filter(x -> Boolean.TRUE.equals(x.getRequired()) && !"APPROVED".equals(x.getStateCode())).count();
            long hours = timesheetMapper.selectCount(sheets().eq(ProjectTimesheet::getProjectId, id).eq(ProjectTimesheet::getStateCode, "SUBMITTED"));
            if (open + missing + hours > 0) {
                throw BizException.of(ErrorCode.CONFLICT, "还不能结项：" + open + " 个任务没完成，" + missing + " 个必交输出物没通过，"
                        + hours + " 条工时待审批");
            }
        }
        LocalDate today = LocalDate.now();
        try (var scope = auditService.scope()) {
            Records.changed(mapper.update(null, Wrappers.<Project>lambdaUpdate().set(Project::getStateCode, to)
                    .set("START".equals(action), Project::getActualStart, today)
                    .set("CLOSED".equals(to) || "CANCELLED".equals(to), Project::getActualEnd, today)
                    .set(Project::getUpdatedBy, UserContext.get())
                    .eq(Project::getId, id).eq(Project::getStateCode, d.project().stateCode())));
            auditService.human("PROJECT_" + action, AclTargets.PROJECT, id, d.project().projectNo(),
                    kv("from", d.project().stateCode(), "to", to, "reason", reason));
        }
        return detail(id);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        Project p = managedOpen(id);
        if (!"DRAFT".equals(p.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "只有草稿项目能删除，已启动的请取消");
        }
        try (var scope = auditService.scope()) {
            Records.delete(mapper, id);
            auditService.human("PROJECT_DELETE", AclTargets.PROJECT, id, p.getProjectNo(), kv("name", p.getName()));
        }
    }

    // ------------------------------------------------------------------ tasks

    /** The breakdown in display order. Dates, progress and state of phases come from their children. */
    public List<TaskVO> tasks(Long projectId) {
        Project p = visible(projectId);
        long me = UserContext.get();
        boolean manage = canManage(p, me);
        List<ProjectTask> list = tasks0(projectId);
        rollUp(list);
        List<ProjectTaskDep> deps = deps(projectId);
        Map<Long, ProjectSchedule.Slot> slots = slots(list, deps);
        Map<Long, String> taskNames = new HashMap<>();
        list.forEach(t -> taskNames.put(t.getId(), t.getName()));
        Map<Long, BigDecimal> hours = new HashMap<>();
        timesheetMapper.selectList(sheets().eq(ProjectTimesheet::getProjectId, projectId).eq(ProjectTimesheet::getStateCode, "APPROVED"))
                .forEach(s -> hours.merge(s.getTaskId(), s.getHours(), BigDecimal::add));
        Map<Long, String> names = directory.names(list.stream().map(ProjectTask::getAssigneeId).toList());
        LocalDate today = LocalDate.now();
        List<TaskVO> out = new ArrayList<>();
        for (ProjectTask t : list) {
            ProjectSchedule.Slot s = slots.get(t.getId());
            out.add(new TaskVO(t.getId(), t.getParentId(), t.getName(), t.getTaskType(), t.getStateCode(), t.getAssigneeId(),
                    names.get(t.getAssigneeId()), t.getPlanStart(), t.getPlanEnd(), t.getActualStart(), t.getActualEnd(),
                    t.getPlanHours(), hours.getOrDefault(t.getId(), BigDecimal.ZERO), t.getProgress(), t.getSortOrder(), t.getDescription(),
                    deps.stream().filter(d -> d.getSuccessorId().equals(t.getId()))
                            .map(d -> new DepVO(d.getPredecessorId(), taskNames.get(d.getPredecessorId()), d.getLagDays())).toList(),
                    s == null ? null : (int) s.slack(), s != null && s.critical(), s != null && s.conflict(), overdue(t, today),
                    "ACTIVE".equals(p.getStateCode()) && !"PHASE".equals(t.getTaskType()) && (manage || Objects.equals(t.getAssigneeId(), me))));
        }
        return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public List<TaskVO> saveTask(Long projectId, Long taskId, TaskCmd c) {
        Project p = managedOpen(projectId);
        List<ProjectTask> all = tasks0(projectId);
        ProjectTask t = taskId == null ? new ProjectTask() : inProject(taskId, projectId);
        if (taskId == null && all.size() >= MAX_TASKS) {
            throw BizException.of(ErrorCode.CONFLICT, "一个项目最多 " + MAX_TASKS + " 个任务");
        }
        String type = Records.oneOf(c.taskType() == null ? "TASK" : c.taskType(), TASK_TYPES, "任务类型");
        if (taskId != null && "PHASE".equals(t.getTaskType()) && !"PHASE".equals(type) && all.stream().anyMatch(x -> taskId.equals(x.getParentId()))) {
            throw BizException.of(ErrorCode.CONFLICT, "阶段下还有任务，不能改成别的类型");
        }
        if (taskId != null && !"PHASE".equals(t.getTaskType()) && "PHASE".equals(type)
                && deps(projectId).stream().anyMatch(d -> taskId.equals(d.getPredecessorId()) || taskId.equals(d.getSuccessorId()))) {
            throw BizException.of(ErrorCode.CONFLICT, "任务还有前后置关系，不能改成阶段");
        }
        parent(c.parentId(), taskId, all);
        t.setProjectId(projectId);
        t.setParentId(c.parentId());
        t.setName(Records.text(c.name(), "任务名称", 200, true));
        t.setTaskType(type);
        t.setDescription(Records.text(c.description(), "说明", 2000, false));
        t.setSortOrder(c.sortOrder() != null ? c.sortOrder() : taskId != null ? t.getSortOrder()
                : all.stream().mapToInt(ProjectTask::getSortOrder).max().orElse(0) + 10);
        boolean phase = "PHASE".equals(type);
        LocalDate start = phase ? null : c.planStart();
        LocalDate end = phase ? null : "MILESTONE".equals(type) ? (c.planEnd() == null ? c.planStart() : c.planEnd()) : c.planEnd();
        range(start, end);
        t.setPlanStart("MILESTONE".equals(type) ? end : start);
        t.setPlanEnd(end);
        if (c.planHours() != null && (c.planHours().signum() < 0 || c.planHours().compareTo(new BigDecimal("99999")) > 0)) {
            throw Records.bad("计划工时要在 0 到 99999 之间");
        }
        t.setPlanHours(phase || c.planHours() == null ? BigDecimal.ZERO : c.planHours());
        t.setAssigneeId(phase ? null : c.assigneeId());
        if (t.getStateCode() == null) {
            t.setStateCode("TODO");
            t.setProgress(0);
        }
        try (var scope = auditService.scope()) {
            if (t.getAssigneeId() != null) {
                directory.requireActive(t.getAssigneeId());
                if (members(projectId).stream().noneMatch(m -> m.getUserId().equals(t.getAssigneeId()))) {
                    addMember(projectId, t.getAssigneeId(), null);
                }
            }
            if (taskId == null) {
                Records.insert(taskMapper, t, "任务重复");
            } else {
                Records.update(taskMapper, t, "任务重复");
            }
            auditService.human(taskId == null ? "PROJECT_TASK_CREATE" : "PROJECT_TASK_UPDATE", AclTargets.PROJECT, projectId, p.getProjectNo(),
                    kv("taskId", t.getId(), "name", t.getName()));
        }
        return tasks(projectId);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<TaskVO> deleteTask(Long projectId, Long taskId) {
        Project p = managedOpen(projectId);
        ProjectTask t = inProject(taskId, projectId);
        if (taskMapper.selectCount(Wrappers.<ProjectTask>lambdaQuery().eq(ProjectTask::getParentId, taskId).eq(ProjectTask::getDeletedAt, 0L)) > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "下面还有子任务，请先删除或移走");
        }
        if (timesheetMapper.selectCount(sheets().eq(ProjectTimesheet::getTaskId, taskId)) > 0) {
            throw BizException.of(ErrorCode.CONFLICT, "任务已有工时记录，不能删除，请改为「已取消」");
        }
        if (deliverables0(projectId).stream().anyMatch(d -> taskId.equals(d.getTaskId()))) {
            throw BizException.of(ErrorCode.CONFLICT, "任务还有输出物，请先删除输出物");
        }
        try (var scope = auditService.scope()) {
            Records.delete(taskMapper, taskId);
            depMapper.delete(Wrappers.<ProjectTaskDep>lambdaQuery().eq(ProjectTaskDep::getProjectId, projectId)
                    .and(x -> x.eq(ProjectTaskDep::getPredecessorId, taskId).or().eq(ProjectTaskDep::getSuccessorId, taskId)));
            auditService.human("PROJECT_TASK_DELETE", AclTargets.PROJECT, projectId, p.getProjectNo(), kv("taskId", taskId, "name", t.getName()));
        }
        return tasks(projectId);
    }

    /** Replaces the predecessors of a task. */
    @Transactional(rollbackFor = Exception.class)
    public List<TaskVO> setPredecessors(Long projectId, Long taskId, List<DepVO> wanted) {
        Project p = managedOpen(projectId);
        // Two people adding A→B and B→A at once would both pass the check below; the lock makes the second one wait.
        mapper.selectOne(Wrappers.<Project>lambdaQuery().eq(Project::getId, projectId).last("FOR UPDATE"));
        ProjectTask t = inProject(taskId, projectId);
        if ("PHASE".equals(t.getTaskType())) {
            throw Records.bad("阶段的时间来自下面的任务，不能设前置");
        }
        List<ProjectSchedule.Dep> after = new ArrayList<>();
        deps(projectId).stream().filter(d -> !d.getSuccessorId().equals(taskId))
                .forEach(d -> after.add(new ProjectSchedule.Dep(d.getPredecessorId(), d.getSuccessorId(), d.getLagDays())));
        Set<Long> seen = new HashSet<>();
        for (DepVO d : wanted) {
            ProjectTask before = inProject(d.predecessorId(), projectId);
            if ("PHASE".equals(before.getTaskType()) || !seen.add(before.getId())) {
                throw Records.bad("前置任务不能是阶段，也不能重复：" + before.getName());
            }
            if (d.lagDays() < -365 || d.lagDays() > 365) {
                throw Records.bad("间隔天数要在 -365 到 365 之间");
            }
            after.add(new ProjectSchedule.Dep(before.getId(), taskId, d.lagDays()));
        }
        if (seen.contains(taskId) || ProjectSchedule.order(tasks0(projectId).stream().map(ProjectTask::getId).toList(), after) == null) {
            throw BizException.of(ErrorCode.CONFLICT, "这样设置会让任务互相等待，形成循环");
        }
        try (var scope = auditService.scope()) {
            depMapper.delete(Wrappers.<ProjectTaskDep>lambdaQuery().eq(ProjectTaskDep::getProjectId, projectId)
                    .eq(ProjectTaskDep::getSuccessorId, taskId));
            for (DepVO d : wanted) {
                ProjectTaskDep n = new ProjectTaskDep();
                n.setTenantId(TenantContext.get());
                n.setProjectId(projectId);
                n.setPredecessorId(d.predecessorId());
                n.setSuccessorId(taskId);
                n.setLagDays(d.lagDays());
                n.setCreatedBy(UserContext.get());
                depMapper.insert(n);
            }
            auditService.human("PROJECT_TASK_DEPS", AclTargets.PROJECT, projectId, p.getProjectNo(), kv("taskId", taskId, "predecessors", seen));
        }
        return tasks(projectId);
    }

    /** Moves tasks that start too early behind their predecessors. Finished tasks stay where they are. */
    @Transactional(rollbackFor = Exception.class)
    public List<TaskVO> reschedule(Long projectId) {
        Project p = managedOpen(projectId);
        List<ProjectTask> list = tasks0(projectId);
        Map<Long, ProjectSchedule.Slot> slots = slots(list, deps(projectId));
        int moved = 0;
        try (var scope = auditService.scope()) {
            for (ProjectTask t : list) {
                ProjectSchedule.Slot s = slots.get(t.getId());
                if (s != null && !ENDED.contains(t.getStateCode()) && !s.start().equals(t.getPlanStart())) {
                    t.setPlanStart(s.start());
                    t.setPlanEnd(s.end());
                    Records.update(taskMapper, t, "任务重复");
                    moved++;
                }
            }
            auditService.human("PROJECT_RESCHEDULE", AclTargets.PROJECT, projectId, p.getProjectNo(), kv("moved", moved));
        }
        return tasks(projectId);
    }

    /** Reports on a task. A state of null follows from the progress. */
    @Transactional(rollbackFor = Exception.class)
    public List<TaskVO> report(Long taskId, Integer progress, String state) {
        long me = UserContext.get();
        ProjectTask t = Records.require(taskMapper, taskId, "项目任务");
        Project p = visible(t.getProjectId());
        requireActive(p);
        boolean manage = canManage(p, me);
        if (!manage && !Objects.equals(t.getAssigneeId(), me)) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有任务负责人和项目经理能汇报进度");
        }
        if ("PHASE".equals(t.getTaskType())) {
            throw Records.bad("阶段的进度来自下面的任务，不能直接填");
        }
        int pct = progress == null ? t.getProgress() : progress;
        if (pct < 0 || pct > 100) {
            throw Records.bad("进度要在 0 到 100 之间");
        }
        String to = state != null ? Records.oneOf(state, TASK_STATES, "任务状态") : pct == 100 ? "DONE" : pct > 0 ? "DOING" : "TODO";
        if ("CANCELLED".equals(to) && !manage) {
            throw BizException.of(ErrorCode.ACL_DENIED, "取消任务需要项目经理");
        }
        if ("DONE".equals(to)) {
            pct = 100;
            Set<Long> before = deps(p.getId()).stream().filter(d -> d.getSuccessorId().equals(taskId))
                    .map(ProjectTaskDep::getPredecessorId).collect(Collectors.toSet());
            List<String> open = tasks0(p.getId()).stream().filter(x -> before.contains(x.getId()) && !ENDED.contains(x.getStateCode()))
                    .map(ProjectTask::getName).toList();
            if (!open.isEmpty()) {
                throw BizException.of(ErrorCode.CONFLICT, "前置任务还没完成：" + String.join("、", open));
            }
            List<String> missing = deliverables0(p.getId()).stream().filter(d -> taskId.equals(d.getTaskId())
                    && Boolean.TRUE.equals(d.getRequired()) && !"APPROVED".equals(d.getStateCode())).map(ProjectDeliverable::getName).toList();
            if (!missing.isEmpty()) {
                throw BizException.of(ErrorCode.CONFLICT, "必交输出物还没通过评审：" + String.join("、", missing));
            }
        } else if (pct == 100) {
            pct = 99;
        }
        LocalDate today = LocalDate.now();
        LocalDate started = "TODO".equals(to) ? null : t.getActualStart() == null ? today : t.getActualStart();
        try (var scope = auditService.scope()) {
            Records.changed(taskMapper.update(null, Wrappers.<ProjectTask>lambdaUpdate().set(ProjectTask::getStateCode, to)
                    .set(ProjectTask::getProgress, pct).set(ProjectTask::getActualStart, started)
                    .set(ProjectTask::getActualEnd, ENDED.contains(to) ? today : null).set(ProjectTask::getUpdatedBy, me)
                    .eq(ProjectTask::getId, taskId).eq(ProjectTask::getStateCode, t.getStateCode()).eq(ProjectTask::getDeletedAt, 0L)));
            auditService.human("PROJECT_TASK_REPORT", AclTargets.PROJECT, p.getId(), p.getProjectNo(),
                    kv("taskId", taskId, "state", to, "progress", pct));
        }
        return tasks(p.getId());
    }

    // ------------------------------------------------------------------ deliverables

    public List<DeliverableVO> deliverables(Long projectId) {
        Project p = visible(projectId);
        return deliverableVOs(p, deliverables0(projectId));
    }

    @Transactional(rollbackFor = Exception.class)
    public List<DeliverableVO> saveDeliverable(Long projectId, Long id, String name, Long taskId, boolean required) {
        Project p = managedOpen(projectId);
        ProjectDeliverable d = id == null ? new ProjectDeliverable() : deliverable(id, projectId);
        if (taskId != null && "PHASE".equals(inProject(taskId, projectId).getTaskType())) {
            throw Records.bad("输出物要挂在具体任务上，不能挂在阶段上");
        }
        d.setProjectId(projectId);
        d.setTaskId(taskId);
        d.setName(Records.text(name, "输出物名称", 200, true));
        d.setRequired(required);
        try (var scope = auditService.scope()) {
            if (id == null) {
                d.setStateCode("PENDING");
                Records.insert(deliverableMapper, d, "输出物重复");
            } else {
                Records.update(deliverableMapper, d, "输出物重复");
            }
            auditService.human("DELIVERABLE_SAVE", AclTargets.PROJECT, projectId, p.getProjectNo(), kv("deliverableId", d.getId(), "name", d.getName()));
        }
        return deliverables(projectId);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<DeliverableVO> deleteDeliverable(Long projectId, Long id) {
        Project p = managedOpen(projectId);
        ProjectDeliverable d = deliverable(id, projectId);
        try (var scope = auditService.scope()) {
            Records.delete(deliverableMapper, id);
            auditService.human("DELIVERABLE_DELETE", AclTargets.PROJECT, projectId, p.getProjectNo(), kv("deliverableId", id, "name", d.getName()));
        }
        return deliverables(projectId);
    }

    /** Hands in a document or a part as the deliverable. */
    @Transactional(rollbackFor = Exception.class)
    public List<DeliverableVO> submitDeliverable(Long id, String targetType, Long targetId) {
        long me = UserContext.get();
        ProjectDeliverable d = Records.require(deliverableMapper, id, "输出物");
        Project p = visible(d.getProjectId());
        requireActive(p);
        if (!canManage(p, me) && members(p.getId()).stream().noneMatch(m -> m.getUserId() == me)) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有项目成员能提交输出物");
        }
        Records.oneOf(targetType, Set.of("DOC", "PART"), "输出物对象");
        if (targetId == null) {
            throw Records.bad("请选择要提交的文档或物料");
        }
        aclService.require(me, "DOC".equals(targetType) ? AclTargets.DOC : AclTargets.PART, targetId, PermBits.READ);
        if (target(targetType, targetId) == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, "要提交的对象不存在：" + targetId);
        }
        moveDeliverable(p, d, Set.of("PENDING", "REJECTED"), "SUBMITTED", null, w -> w.set(ProjectDeliverable::getTargetType, targetType)
                .set(ProjectDeliverable::getTargetId, targetId).set(ProjectDeliverable::getSubmittedBy, me)
                .set(ProjectDeliverable::getSubmittedAt, LocalDateTime.now()).set(ProjectDeliverable::getReviewedBy, null)
                .set(ProjectDeliverable::getReviewedAt, null).set(ProjectDeliverable::getReviewComment, null));
        return deliverables(p.getId());
    }

    @Transactional(rollbackFor = Exception.class)
    public List<DeliverableVO> reviewDeliverable(Long id, boolean approve, String comment) {
        long me = UserContext.get();
        ProjectDeliverable d = Records.require(deliverableMapper, id, "输出物");
        Project p = visible(d.getProjectId());
        requireActive(p);
        if (!canManage(p, me)) {
            throw BizException.of(ErrorCode.ACL_DENIED, "评审输出物需要项目经理");
        }
        if (Objects.equals(d.getSubmittedBy(), me)) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "不能评审自己提交的输出物");
        }
        String text = Records.text(comment, "评审意见", 1000, !approve);
        moveDeliverable(p, d, Set.of("SUBMITTED"), approve ? "APPROVED" : "REJECTED", text, w -> w.set(ProjectDeliverable::getReviewedBy, me)
                .set(ProjectDeliverable::getReviewedAt, LocalDateTime.now()).set(ProjectDeliverable::getReviewComment, text));
        return deliverables(p.getId());
    }

    // ------------------------------------------------------------------ time sheets

    /** @param scope MINE = own hours, TODO = submitted hours the reader can approve, PROJECT = all hours of a project */
    public List<TimesheetVO> timesheets(String scope, Long projectId, LocalDate from, LocalDate to) {
        long me = UserContext.get();
        LambdaQueryWrapper<ProjectTimesheet> w = sheets().eq(projectId != null, ProjectTimesheet::getProjectId, projectId)
                .ge(from != null, ProjectTimesheet::getWorkDate, from).le(to != null, ProjectTimesheet::getWorkDate, to);
        switch (scope == null ? "MINE" : scope) {
            case "TODO" -> {
                List<Long> managed = managedProjects(me);
                if (managed.isEmpty()) {
                    return List.of();
                }
                w.eq(ProjectTimesheet::getStateCode, "SUBMITTED").ne(ProjectTimesheet::getUserId, me).in(ProjectTimesheet::getProjectId, managed);
            }
            case "PROJECT" -> {
                if (projectId == null || !canManage(visible(projectId), me)) {
                    throw BizException.of(ErrorCode.ACL_DENIED, "只有项目经理能看全部工时");
                }
            }
            default -> w.eq(ProjectTimesheet::getUserId, me);
        }
        return sheetVOs(timesheetMapper.selectList(w.orderByAsc(ProjectTimesheet::getWorkDate).orderByAsc(ProjectTimesheet::getId).last("LIMIT 2000")));
    }

    /** Books hours of the reader on a task. There is one entry per task and day; booking again replaces it, 0 hours removes it. */
    @Transactional(rollbackFor = Exception.class)
    public void book(Long taskId, LocalDate day, BigDecimal hours, String note) {
        long me = UserContext.get();
        ProjectTask t = Records.require(taskMapper, taskId, "项目任务");
        Project p = visible(t.getProjectId());
        requireActive(p);
        if ("PHASE".equals(t.getTaskType()) || "CANCELLED".equals(t.getStateCode())) {
            throw Records.bad("工时要填在具体任务上，已取消的任务也不能填");
        }
        if (p.getManagerId() != me && members(p.getId()).stream().noneMatch(m -> m.getUserId() == me)) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有项目成员能填工时");
        }
        if (day == null || day.isAfter(LocalDate.now())) {
            throw Records.bad("请选择日期，不能晚于今天");
        }
        if (hours == null || hours.signum() < 0 || hours.scale() > 2 && hours.stripTrailingZeros().scale() > 2) {
            throw Records.bad("工时不能是负数，最多两位小数");
        }
        ProjectTimesheet s = timesheetMapper.selectOne(sheets().eq(ProjectTimesheet::getTaskId, taskId).eq(ProjectTimesheet::getUserId, me)
                .eq(ProjectTimesheet::getWorkDate, day));
        if (s != null && !Set.of("DRAFT", "REJECTED").contains(s.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, day + " 的工时已提交，不能再改");
        }
        BigDecimal other = timesheetMapper.selectList(sheets().eq(ProjectTimesheet::getUserId, me).eq(ProjectTimesheet::getWorkDate, day)
                .ne(ProjectTimesheet::getTaskId, taskId)).stream().map(ProjectTimesheet::getHours).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (other.add(hours).compareTo(new BigDecimal("24")) > 0) {
            throw Records.bad(day + " 合计超过 24 小时（其他任务已填 " + other.stripTrailingZeros().toPlainString() + "）");
        }
        if (hours.signum() == 0) {
            if (s != null) {
                Records.delete(timesheetMapper, s.getId());
            }
            return;
        }
        boolean insert = s == null;
        if (insert) {
            s = new ProjectTimesheet();
            s.setProjectId(p.getId());
            s.setTaskId(taskId);
            s.setUserId(me);
            s.setWorkDate(day);
        }
        s.setHours(hours);
        s.setNote(Records.text(note, "说明", 500, false));
        s.setStateCode("DRAFT");
        if (insert) {
            Records.insert(timesheetMapper, s, day + " 的工时刚刚填过，请刷新");
        } else {
            Records.update(timesheetMapper, s, "工时重复");
        }
    }

    /** Hands in all own drafts of the period. */
    @Transactional(rollbackFor = Exception.class)
    public int submitHours(LocalDate from, LocalDate to) {
        if (from == null || to == null || from.isAfter(to)) {
            throw Records.bad("请选择要提交的起止日期");
        }
        long me = UserContext.get();
        int n = timesheetMapper.update(null, Wrappers.<ProjectTimesheet>lambdaUpdate().set(ProjectTimesheet::getStateCode, "SUBMITTED")
                .set(ProjectTimesheet::getReviewComment, null).set(ProjectTimesheet::getUpdatedBy, me)
                .eq(ProjectTimesheet::getTenantId, TenantContext.get()).eq(ProjectTimesheet::getDeletedAt, 0L)
                .eq(ProjectTimesheet::getUserId, me).in(ProjectTimesheet::getStateCode, "DRAFT", "REJECTED").between(ProjectTimesheet::getWorkDate, from, to));
        if (n == 0) {
            throw BizException.of(ErrorCode.CONFLICT, "这段时间没有可提交的工时");
        }
        return n;
    }

    @Transactional(rollbackFor = Exception.class)
    public int reviewHours(List<Long> ids, boolean approve, String comment) {
        long me = UserContext.get();
        if (ids == null || ids.isEmpty() || ids.size() > 2000) {
            throw Records.bad("请选择要审批的工时");
        }
        String text = Records.text(comment, "审批意见", 500, !approve);
        List<ProjectTimesheet> list = timesheetMapper.selectList(sheets().in(ProjectTimesheet::getId, ids));
        Set<Long> managed = new HashSet<>(managedProjects(me));
        if (list.size() != new HashSet<>(ids).size() || list.stream().anyMatch(s -> !managed.contains(s.getProjectId()))) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有项目经理能审批工时");
        }
        if (list.stream().anyMatch(s -> s.getUserId() == me)) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "不能审批自己的工时");
        }
        try (var scope = auditService.scope()) {
            int n = timesheetMapper.update(null, Wrappers.<ProjectTimesheet>lambdaUpdate()
                    .set(ProjectTimesheet::getStateCode, approve ? "APPROVED" : "REJECTED").set(ProjectTimesheet::getReviewComment, text)
                    .set(ProjectTimesheet::getReviewedBy, me).set(ProjectTimesheet::getReviewedAt, LocalDateTime.now())
                    .set(ProjectTimesheet::getUpdatedBy, me).in(ProjectTimesheet::getId, ids).eq(ProjectTimesheet::getStateCode, "SUBMITTED"));
            if (n != list.size()) {
                throw BizException.of(ErrorCode.CONFLICT, "有工时已被别人处理，请刷新后再试");
            }
            auditService.human(approve ? "TIMESHEET_APPROVE" : "TIMESHEET_REJECT", AclTargets.PROJECT, list.get(0).getProjectId(), null,
                    kv("count", n, "comment", text));
            return n;
        }
    }

    // ------------------------------------------------------------------ workbench

    @Override
    public List<Todo> todos(long userId) {
        List<Todo> out = new ArrayList<>();
        Map<Long, Project> active = new HashMap<>();
        mapper.selectList(Wrappers.<Project>lambdaQuery().eq(Project::getTenantId, TenantContext.get()).eq(Project::getDeletedAt, 0L)
                .eq(Project::getStateCode, "ACTIVE")).forEach(p -> active.put(p.getId(), p));
        if (active.isEmpty()) {
            return out;
        }
        taskMapper.selectList(Wrappers.<ProjectTask>lambdaQuery().in(ProjectTask::getProjectId, active.keySet())
                        .eq(ProjectTask::getDeletedAt, 0L).eq(ProjectTask::getAssigneeId, userId).in(ProjectTask::getStateCode, "TODO", "DOING")
                        .orderByAsc(ProjectTask::getPlanEnd).last("LIMIT 50"))
                .forEach(t -> {
                    Project p = active.get(t.getProjectId());
                    out.add(new Todo(GROUP_TASK, "项目任务", p.getProjectNo(), t.getName(), p.getName() + " · 进度 " + t.getProgress() + "%",
                            t.getPlanEnd(), t.getCreatedAt(), LINK + p.getId()));
                });
        List<Long> managed = managedProjects(userId).stream().filter(active::containsKey).toList();
        if (!managed.isEmpty()) {
            deliverableMapper.selectList(Wrappers.<ProjectDeliverable>lambdaQuery().in(ProjectDeliverable::getProjectId, managed)
                            .eq(ProjectDeliverable::getDeletedAt, 0L).eq(ProjectDeliverable::getStateCode, "SUBMITTED")
                            .ne(ProjectDeliverable::getSubmittedBy, userId).last("LIMIT 50"))
                    .forEach(d -> out.add(new Todo(GROUP_APPROVAL, "输出物评审", active.get(d.getProjectId()).getProjectNo(), d.getName(),
                            active.get(d.getProjectId()).getName(), null, d.getSubmittedAt(), LINK + d.getProjectId() + "&tab=deliverables")));
            Map<Long, List<ProjectTimesheet>> hours = timesheetMapper.selectList(sheets().in(ProjectTimesheet::getProjectId, managed)
                            .eq(ProjectTimesheet::getStateCode, "SUBMITTED").ne(ProjectTimesheet::getUserId, userId))
                    .stream().collect(Collectors.groupingBy(ProjectTimesheet::getProjectId));
            hours.forEach((id, list) -> out.add(new Todo(GROUP_APPROVAL, "工时审批", active.get(id).getProjectNo(), active.get(id).getName(),
                    list.size() + " 条，共 " + list.stream().map(ProjectTimesheet::getHours).reduce(BigDecimal.ZERO, BigDecimal::add)
                            .stripTrailingZeros().toPlainString() + " 小时", null,
                    list.stream().map(ProjectTimesheet::getUpdatedAt).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null),
                    LINK + id + "&tab=hours")));
        }
        return out;
    }

    // ------------------------------------------------------------------ permissions

    private Project visible(Long id) {
        Project p = Records.require(mapper, id, "项目");
        long me = UserContext.get();
        if (p.getManagerId() != me && !aclService.can(me, AclTargets.PROJECT, 0L, PermBits.READ)
                && members(id).stream().noneMatch(m -> m.getUserId() == me)) {
            throw BizException.of(ErrorCode.ACL_DENIED, "你不是项目 " + p.getProjectNo() + " 的成员，也没有项目查看权限");
        }
        return p;
    }

    private boolean canManage(Project p, long user) {
        return p.getManagerId() == user || aclService.can(user, AclTargets.PROJECT, 0L, PermBits.CHANGE_STATE);
    }

    private Project managedOpen(Long id) {
        Project p = visible(id);
        if (!canManage(p, UserContext.get())) {
            throw BizException.of(ErrorCode.ACL_DENIED, "只有项目经理能改项目计划");
        }
        if (Set.of("CLOSED", "CANCELLED").contains(p.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "项目已结束，不能再改");
        }
        return p;
    }

    private static void requireActive(Project p) {
        if (!"ACTIVE".equals(p.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "项目不在「进行中」，请先启动或恢复项目");
        }
    }

    private List<Long> managedProjects(long user) {
        boolean all = aclService.can(user, AclTargets.PROJECT, 0L, PermBits.CHANGE_STATE);
        return mapper.selectList(Wrappers.<Project>lambdaQuery().select(Project::getId).eq(Project::getTenantId, TenantContext.get())
                .eq(Project::getDeletedAt, 0L).eq(!all, Project::getManagerId, user)).stream().map(Project::getId).toList();
    }

    // ------------------------------------------------------------------ helpers

    private static void range(LocalDate start, LocalDate end) {
        if (start != null && end != null && end.isBefore(start)) {
            throw Records.bad("计划结束不能早于计划开始");
        }
        for (LocalDate d : new LocalDate[]{start, end}) {
            if (d != null && (d.getYear() < 2000 || d.getYear() > 2100)) {
                throw Records.bad("日期不合理：" + d);
            }
        }
    }

    /** The new parent has to be a phase of the project and must not lie below the task itself. */
    private static void parent(Long parentId, Long taskId, List<ProjectTask> all) {
        Map<Long, ProjectTask> byId = all.stream().collect(Collectors.toMap(ProjectTask::getId, x -> x));
        ProjectTask direct = byId.get(parentId);
        if (parentId != null && (direct == null || !"PHASE".equals(direct.getTaskType()))) {
            throw Records.bad("上级必须是本项目里的阶段");
        }
        int depth = 0;
        for (Long id = parentId; id != null; id = byId.get(id) == null ? null : byId.get(id).getParentId()) {
            if (id.equals(taskId)) {
                throw Records.bad("不能把阶段移到它自己的下级里");
            }
            if (++depth > 8) {
                throw Records.bad("工作分解最多 8 层");
            }
        }
    }

    private void addMember(Long projectId, Long userId, String role) {
        ProjectMember m = new ProjectMember();
        m.setProjectId(projectId);
        m.setUserId(userId);
        m.setMemberRole(role);
        Records.insert(memberMapper, m, "成员已在项目里");
    }

    private List<ProjectMember> members(Long projectId) {
        return memberMapper.selectList(Wrappers.<ProjectMember>lambdaQuery().eq(ProjectMember::getProjectId, projectId)
                .eq(ProjectMember::getDeletedAt, 0L).orderByAsc(ProjectMember::getId));
    }

    private List<ProjectTask> tasks0(Long projectId) {
        return taskMapper.selectList(Wrappers.<ProjectTask>lambdaQuery().eq(ProjectTask::getProjectId, projectId)
                .eq(ProjectTask::getDeletedAt, 0L).orderByAsc(ProjectTask::getSortOrder).orderByAsc(ProjectTask::getId));
    }

    private List<ProjectTaskDep> deps(Long projectId) {
        return depMapper.selectList(Wrappers.<ProjectTaskDep>lambdaQuery().eq(ProjectTaskDep::getProjectId, projectId)
                .orderByAsc(ProjectTaskDep::getId));
    }

    private List<ProjectDeliverable> deliverables0(Long projectId) {
        return deliverableMapper.selectList(Wrappers.<ProjectDeliverable>lambdaQuery().eq(ProjectDeliverable::getProjectId, projectId)
                .eq(ProjectDeliverable::getDeletedAt, 0L).orderByAsc(ProjectDeliverable::getId));
    }

    private static LambdaQueryWrapper<ProjectTimesheet> sheets() {
        return Wrappers.<ProjectTimesheet>lambdaQuery().eq(ProjectTimesheet::getTenantId, TenantContext.get()).eq(ProjectTimesheet::getDeletedAt, 0L);
    }

    private ProjectTask inProject(Long taskId, Long projectId) {
        ProjectTask t = Records.require(taskMapper, taskId, "项目任务");
        if (!t.getProjectId().equals(projectId)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "任务不属于这个项目：" + taskId);
        }
        return t;
    }

    private ProjectDeliverable deliverable(Long id, Long projectId) {
        ProjectDeliverable d = Records.require(deliverableMapper, id, "输出物");
        if (!d.getProjectId().equals(projectId)) {
            throw BizException.of(ErrorCode.NOT_FOUND, "输出物不属于这个项目：" + id);
        }
        if ("APPROVED".equals(d.getStateCode()) || "SUBMITTED".equals(d.getStateCode())) {
            throw BizException.of(ErrorCode.CONFLICT, "输出物已提交或已通过，不能再改");
        }
        return d;
    }

    private void moveDeliverable(Project p, ProjectDeliverable d, Set<String> from, String to, String comment,
                                 java.util.function.Consumer<LambdaUpdateWrapper<ProjectDeliverable>> more) {
        LambdaUpdateWrapper<ProjectDeliverable> w = Wrappers.<ProjectDeliverable>lambdaUpdate().set(ProjectDeliverable::getStateCode, to)
                .set(ProjectDeliverable::getUpdatedBy, UserContext.get());
        more.accept(w);
        try (var scope = auditService.scope()) {
            Records.changed(deliverableMapper.update(null, w.eq(ProjectDeliverable::getId, d.getId()).in(ProjectDeliverable::getStateCode, from)));
            auditService.human("DELIVERABLE_" + to, AclTargets.PROJECT, p.getId(), p.getProjectNo(),
                    kv("deliverableId", d.getId(), "name", d.getName(), "comment", comment));
        }
    }

    private static Map<Long, ProjectSchedule.Slot> slots(List<ProjectTask> tasks, List<ProjectTaskDep> deps) {
        return ProjectSchedule.compute(tasks.stream().filter(t -> !"PHASE".equals(t.getTaskType()) && !"CANCELLED".equals(t.getStateCode()))
                        .map(t -> new ProjectSchedule.Task(t.getId(), t.getPlanStart(), t.getPlanEnd())).toList(),
                deps.stream().map(d -> new ProjectSchedule.Dep(d.getPredecessorId(), d.getSuccessorId(), d.getLagDays())).toList());
    }

    private static BigDecimal weight(ProjectTask t) {
        return t.getPlanHours() != null && t.getPlanHours().signum() > 0 ? t.getPlanHours() : BigDecimal.ONE;
    }

    /** Progress of a set of tasks, weighted by planned hours. Cancelled tasks do not count. */
    static int progress(Collection<ProjectTask> tasks) {
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal done = BigDecimal.ZERO;
        for (ProjectTask t : tasks) {
            if (!"PHASE".equals(t.getTaskType()) && !"CANCELLED".equals(t.getStateCode())) {
                total = total.add(weight(t));
                done = done.add(weight(t).multiply(BigDecimal.valueOf(t.getProgress())));
            }
        }
        // Rounded down, so that 100 % means that everything is finished
        return total.signum() == 0 ? 0 : done.divide(total, 0, RoundingMode.DOWN).intValue();
    }

    private static void rollUp(List<ProjectTask> list) {
        Map<Long, List<ProjectTask>> children = list.stream().filter(t -> t.getParentId() != null).collect(Collectors.groupingBy(ProjectTask::getParentId));
        for (ProjectTask t : list) {
            if (!"PHASE".equals(t.getTaskType())) {
                continue;
            }
            List<ProjectTask> leaves = new ArrayList<>();
            leaves(t.getId(), children, leaves);
            List<ProjectTask> counted = leaves.stream().filter(x -> !"CANCELLED".equals(x.getStateCode())).toList();
            t.setProgress(progress(counted));
            t.setPlanHours(counted.stream().map(ProjectTask::getPlanHours).reduce(BigDecimal.ZERO, BigDecimal::add));
            t.setPlanStart(counted.stream().map(ProjectTask::getPlanStart).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null));
            t.setPlanEnd(counted.stream().map(ProjectTask::getPlanEnd).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
            t.setActualStart(counted.stream().map(ProjectTask::getActualStart).filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null));
            boolean done = !counted.isEmpty() && counted.stream().allMatch(x -> "DONE".equals(x.getStateCode()));
            t.setActualEnd(!done ? null : counted.stream().map(ProjectTask::getActualEnd).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
            t.setStateCode(done ? "DONE" : counted.stream().allMatch(x -> "TODO".equals(x.getStateCode())) ? "TODO" : "DOING");
        }
    }

    private static void leaves(Long id, Map<Long, List<ProjectTask>> children, List<ProjectTask> out) {
        for (ProjectTask c : children.getOrDefault(id, List.of())) {
            if ("PHASE".equals(c.getTaskType())) {
                leaves(c.getId(), children, out);
            } else {
                out.add(c);
            }
        }
    }

    private static boolean overdue(ProjectTask t, LocalDate today) {
        return !ENDED.contains(t.getStateCode()) && t.getPlanEnd() != null && t.getPlanEnd().isBefore(today);
    }

    /** Light and reason of a running project. */
    static String[] light(LocalDate planEnd, List<ProjectTask> tasks, Map<Long, ProjectSchedule.Slot> slots, LocalDate today) {
        if (planEnd != null && planEnd.isBefore(today)) {
            return new String[]{"RED", "已超过计划结束日期"};
        }
        List<ProjectTask> late = tasks.stream().filter(t -> !"PHASE".equals(t.getTaskType()) && overdue(t, today)).toList();
        for (ProjectTask t : late) {
            ProjectSchedule.Slot s = slots.get(t.getId());
            if ("MILESTONE".equals(t.getTaskType())) {
                return new String[]{"RED", "里程碑「" + t.getName() + "」逾期"};
            }
            if (s != null && s.critical()) {
                return new String[]{"RED", "关键任务「" + t.getName() + "」逾期"};
            }
        }
        LocalDate finish = slots.values().stream().map(ProjectSchedule.Slot::end).max(Comparator.naturalOrder()).orElse(null);
        if (planEnd != null && finish != null && finish.isAfter(planEnd)) {
            return new String[]{"YELLOW", "按任务推算要到 " + finish + " 才能完成"};
        }
        if (!late.isEmpty()) {
            return new String[]{"YELLOW", late.size() + " 个任务逾期"};
        }
        long soon = tasks.stream().filter(t -> !"PHASE".equals(t.getTaskType()) && !ENDED.contains(t.getStateCode()) && t.getPlanEnd() != null
                && !t.getPlanEnd().isAfter(today.plusDays(3)) && t.getProgress() < 80).count();
        return soon > 0 ? new String[]{"YELLOW", soon + " 个任务三天内到期，进度不到 80%"} : new String[]{"GREEN", "按计划进行"};
    }

    private List<ProjectVO> toVOs(List<Project> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<Long> ids = list.stream().map(Project::getId).toList();
        Map<Long, List<ProjectTask>> tasks = taskMapper.selectList(Wrappers.<ProjectTask>lambdaQuery().in(ProjectTask::getProjectId, ids)
                .eq(ProjectTask::getDeletedAt, 0L)).stream().collect(Collectors.groupingBy(ProjectTask::getProjectId));
        Map<Long, List<ProjectTaskDep>> deps = depMapper.selectList(Wrappers.<ProjectTaskDep>lambdaQuery().in(ProjectTaskDep::getProjectId, ids))
                .stream().collect(Collectors.groupingBy(ProjectTaskDep::getProjectId));
        Map<Long, BigDecimal> hours = new HashMap<>();
        timesheetMapper.selectList(sheets().in(ProjectTimesheet::getProjectId, ids).eq(ProjectTimesheet::getStateCode, "APPROVED"))
                .forEach(s -> hours.merge(s.getProjectId(), s.getHours(), BigDecimal::add));
        Map<Long, String> names = directory.names(list.stream().map(Project::getManagerId).toList());
        Map<Long, Part> parts = new HashMap<>();
        List<Long> partIds = list.stream().map(Project::getRootPartId).filter(Objects::nonNull).toList();
        if (!partIds.isEmpty()) {
            partMapper.selectBatchIds(partIds).forEach(x -> parts.put(x.getId(), x));
        }
        LocalDate today = LocalDate.now();
        return list.stream().map(p -> {
            List<ProjectTask> ts = tasks.getOrDefault(p.getId(), List.of());
            List<ProjectTask> work = ts.stream().filter(t -> !"PHASE".equals(t.getTaskType()) && !"CANCELLED".equals(t.getStateCode())).toList();
            String[] light = "ACTIVE".equals(p.getStateCode())
                    ? light(p.getPlanEnd(), ts, slots(ts, deps.getOrDefault(p.getId(), List.of())), today) : new String[2];
            Part part = parts.get(p.getRootPartId());
            return new ProjectVO(p.getId(), p.getProjectNo(), p.getName(), p.getCategory(), p.getStateCode(), p.getManagerId(),
                    names.get(p.getManagerId()), p.getRootPartId(), part == null ? null : part.getPartNumber(), part == null ? null : part.getName(),
                    p.getPlanStart(), p.getPlanEnd(), p.getActualStart(), p.getActualEnd(), p.getDescription(), progress(work), work.size(),
                    (int) work.stream().filter(t -> overdue(t, today)).count(),
                    work.stream().map(ProjectTask::getPlanHours).reduce(BigDecimal.ZERO, BigDecimal::add),
                    hours.getOrDefault(p.getId(), BigDecimal.ZERO), light[0], light[1]);
        }).toList();
    }

    /** Code, name and state of a document or part, or null if it does not exist. */
    private String[] target(String type, Long id) {
        if ("DOC".equals(type)) {
            Doc d = docMapper.selectById(id);
            return d == null || !Objects.equals(d.getTenantId(), TenantContext.get()) || !Objects.equals(d.getDeletedAt(), 0L)
                    ? null : new String[]{d.getDocNumber(), d.getName()};
        }
        Part p = partMapper.selectById(id);
        return p == null || !Objects.equals(p.getTenantId(), TenantContext.get()) || !Objects.equals(p.getDeletedAt(), 0L)
                ? null : new String[]{p.getPartNumber(), p.getName()};
    }

    private List<DeliverableVO> deliverableVOs(Project p, List<ProjectDeliverable> list) {
        long me = UserContext.get();
        boolean manage = canManage(p, me);
        boolean active = "ACTIVE".equals(p.getStateCode());
        boolean member = manage || members(p.getId()).stream().anyMatch(m -> m.getUserId() == me);
        Map<Long, String> taskNames = new HashMap<>();
        tasks0(p.getId()).forEach(t -> taskNames.put(t.getId(), t.getName()));
        List<Long> people = new ArrayList<>();
        list.forEach(d -> {
            people.add(d.getSubmittedBy());
            people.add(d.getReviewedBy());
        });
        Map<Long, String> names = directory.names(people);
        return list.stream().map(d -> {
            String[] t = null;
            boolean hidden = false;
            if (d.getTargetId() != null) {
                hidden = !aclService.can(me, "DOC".equals(d.getTargetType()) ? AclTargets.DOC : AclTargets.PART, d.getTargetId(), PermBits.READ);
                t = hidden ? null : target(d.getTargetType(), d.getTargetId());
            }
            String targetState = d.getTargetId() == null ? null : hidden ? "HIDDEN" : t == null ? "DELETED" : null;
            return new DeliverableVO(d.getId(), d.getTaskId(), taskNames.get(d.getTaskId()), d.getName(), Boolean.TRUE.equals(d.getRequired()),
                    d.getTargetType(), d.getTargetId(), t == null ? null : t[0], t == null ? null : t[1], targetState, d.getStateCode(),
                    names.get(d.getSubmittedBy()), d.getSubmittedAt(), names.get(d.getReviewedBy()), d.getReviewedAt(), d.getReviewComment(),
                    active && member && Set.of("PENDING", "REJECTED").contains(d.getStateCode()),
                    active && manage && "SUBMITTED".equals(d.getStateCode()) && !Objects.equals(d.getSubmittedBy(), me));
        }).toList();
    }

    private List<TimesheetVO> sheetVOs(List<ProjectTimesheet> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Project> projects = new HashMap<>();
        mapper.selectBatchIds(list.stream().map(ProjectTimesheet::getProjectId).distinct().toList()).forEach(p -> projects.put(p.getId(), p));
        Map<Long, String> tasks = new HashMap<>();
        taskMapper.selectBatchIds(list.stream().map(ProjectTimesheet::getTaskId).distinct().toList()).forEach(t -> tasks.put(t.getId(), t.getName()));
        List<Long> people = new ArrayList<>();
        list.forEach(s -> {
            people.add(s.getUserId());
            people.add(s.getReviewedBy());
        });
        Map<Long, String> names = directory.names(people);
        return list.stream().map(s -> {
            Project p = projects.get(s.getProjectId());
            return new TimesheetVO(s.getId(), s.getProjectId(), p == null ? null : p.getProjectNo(), p == null ? null : p.getName(), s.getTaskId(),
                    tasks.get(s.getTaskId()), s.getUserId(), names.get(s.getUserId()), s.getWorkDate(), s.getHours(), s.getNote(), s.getStateCode(),
                    names.get(s.getReviewedBy()), s.getReviewComment());
        }).toList();
    }
}
