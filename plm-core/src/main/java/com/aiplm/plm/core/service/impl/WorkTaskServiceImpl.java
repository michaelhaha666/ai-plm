package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.SysOrg;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.WorkTask;
import com.aiplm.plm.core.domain.WorkTaskLog;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.MdDictMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.SysOrgMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.mapper.WorkTaskLogMapper;
import com.aiplm.plm.core.mapper.WorkTaskMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.service.WorkTaskService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.aiplm.plm.core.service.AuditService.kv;

/** Tasks that can be linked to PLM objects, with a log of every transition. */
@Service
public class WorkTaskServiceImpl implements WorkTaskService {

    static final String TARGET = "TASK";
    static final int DUE_SOON_DAYS = 3;
    static final Set<String> REF_TYPES = Set.of("PART", "DOC", "CHANGE");
    static final Set<String> TERMINAL = Set.of(S_DONE, S_CANCELLED);
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final WorkTaskMapper taskMapper;
    private final WorkTaskLogMapper logMapper;
    private final SysUserMapper userMapper;
    private final SysOrgMapper orgMapper;
    private final PartMapper partMapper;
    private final DocMapper docMapper;
    private final ChangeItemMapper changeMapper;
    private final MdDictMapper dictMapper;
    private final NumberGeneratorService numberGenerator;
    private final AclService aclService;
    private final AuditService auditService;

    public WorkTaskServiceImpl(WorkTaskMapper taskMapper, WorkTaskLogMapper logMapper, SysUserMapper userMapper,
                               SysOrgMapper orgMapper, PartMapper partMapper, DocMapper docMapper, ChangeItemMapper changeMapper,
                               MdDictMapper dictMapper, NumberGeneratorService numberGenerator,
                               AclService aclService, AuditService auditService) {
        this.taskMapper = taskMapper;
        this.logMapper = logMapper;
        this.userMapper = userMapper;
        this.orgMapper = orgMapper;
        this.partMapper = partMapper;
        this.docMapper = docMapper;
        this.changeMapper = changeMapper;
        this.dictMapper = dictMapper;
        this.numberGenerator = numberGenerator;
        this.aclService = aclService;
        this.auditService = auditService;
    }

    // ===================================================================== 查询

    @Override
    public PageResult<TaskVO> page(String scope, String state, String keyword, boolean overdueOnly, int current, int size) {
        long me = UserContext.get();
        String sc = scope == null || scope.isBlank() ? "ASSIGNED" : scope.trim().toUpperCase();
        LambdaQueryWrapper<WorkTask> w = alive();
        switch (sc) {
            case "ASSIGNED" -> w.eq(WorkTask::getAssigneeId, me);
            case "CREATED" -> w.eq(WorkTask::getCreatedBy, me);
            case "POOL" -> w.isNull(WorkTask::getAssigneeId).eq(WorkTask::getStateCode, S_OPEN);
            case "ALL" -> {
                if (!isAdmin(me)) {
                    throw new BizException(ErrorCode.FORBIDDEN, "只有系统管理员能看全部任务");
                }
            }
            default -> throw new BizException(ErrorCode.PARAM_INVALID, "scope 只能是 ASSIGNED / CREATED / POOL / ALL");
        }
        if (StringUtils.hasText(state)) {
            if ("OPEN_ALL".equalsIgnoreCase(state)) {
                w.notIn(WorkTask::getStateCode, TERMINAL);
            } else {
                w.eq(WorkTask::getStateCode, state.trim().toUpperCase());
            }
        }
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(WorkTask::getTitle, k).or().like(WorkTask::getTaskNo, k));
        }
        if (overdueOnly) {
            w.notIn(WorkTask::getStateCode, TERMINAL).lt(WorkTask::getDueDate, LocalDate.now());
        }
        // 未结束的在前，再按截止日（空的最后）、再按创建时间倒序
        w.last("ORDER BY state_code IN ('DONE','CANCELLED'), due_date IS NULL, due_date, created_at DESC");
        Page<WorkTask> p = taskMapper.selectPage(Page.of(Math.max(current, 1), Math.min(Math.max(size, 1), 100)), w);
        return new PageResult<>(p.getTotal(), p.getPages(), p.getCurrent(), p.getSize(), toVOs(p.getRecords()));
    }

    @Override
    public TaskDetailVO detail(Long id) {
        WorkTask t = load(id);
        requireVisible(t, UserContext.get());
        return detailOf(t);
    }

    @Override
    public Summary summary() {
        long me = UserContext.get();
        LocalDate today = LocalDate.now();
        long assignedOpen = taskMapper.selectCount(alive().eq(WorkTask::getAssigneeId, me).notIn(WorkTask::getStateCode, TERMINAL));
        long overdue = taskMapper.selectCount(alive().eq(WorkTask::getAssigneeId, me).notIn(WorkTask::getStateCode, TERMINAL)
                .lt(WorkTask::getDueDate, today));
        long dueSoon = taskMapper.selectCount(alive().eq(WorkTask::getAssigneeId, me).notIn(WorkTask::getStateCode, TERMINAL)
                .between(WorkTask::getDueDate, today, today.plusDays(DUE_SOON_DAYS)));
        long createdOpen = taskMapper.selectCount(alive().eq(WorkTask::getCreatedBy, me).notIn(WorkTask::getStateCode, TERMINAL));
        long pool = taskMapper.selectCount(alive().isNull(WorkTask::getAssigneeId).eq(WorkTask::getStateCode, S_OPEN));
        return new Summary((int) assignedOpen, (int) overdue, (int) dueSoon, (int) createdOpen, (int) pool, isAdmin(me));
    }

    @Override
    public List<Assignee> assignees(String keyword) {
        LambdaQueryWrapper<SysUser> w = Wrappers.<SysUser>lambdaQuery().eq(SysUser::getTenantId, TenantContext.get())
                .eq(SysUser::getDeletedAt, 0L).eq(SysUser::getEnabled, true);
        if (StringUtils.hasText(keyword)) {
            String k = keyword.trim();
            w.and(x -> x.like(SysUser::getDisplayName, k).or().like(SysUser::getUsername, k));
        }
        List<SysUser> users = userMapper.selectList(w.orderByAsc(SysUser::getDisplayName).last("LIMIT 50"));
        Set<Long> orgIds = users.stream().map(SysUser::getOrgId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> orgs = orgIds.isEmpty() ? Map.of() : orgMapper.selectBatchIds(orgIds).stream()
                .collect(Collectors.toMap(SysOrg::getId, SysOrg::getName, (a, b) -> a));
        return users.stream().map(u -> new Assignee(String.valueOf(u.getId()),
                StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername(), u.getUsername(),
                orgs.get(u.getOrgId()))).toList();
    }

    @Override
    public List<TaskVO> openAssignedTo(long userId, int limit) {
        List<WorkTask> list = taskMapper.selectList(alive().eq(WorkTask::getAssigneeId, userId)
                .notIn(WorkTask::getStateCode, TERMINAL)
                .last("ORDER BY due_date IS NULL, due_date, created_at LIMIT " + Math.max(1, limit)));
        return toVOs(list);
    }

    // ===================================================================== 写

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO create(SaveCmd cmd) {
        long me = UserContext.get();
        WorkTask t = new WorkTask();
        t.setTenantId(TenantContext.get());
        t.setDeletedAt(0L);
        apply(t, cmd, true);
        if (cmd.dueDate() != null && cmd.dueDate().isBefore(LocalDate.now())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "截止日不能早于今天");
        }
        t.setTaskNo(numberGenerator.generate("TASK_NUMBER"));
        t.setStateCode(S_OPEN);
        t.setCreatedBy(me);
        t.setUpdatedBy(me);
        try (var scope = auditService.scope()) {
            taskMapper.insert(t);
            log(t.getId(), "CREATE", null, S_OPEN, null, t.getAssigneeId(), null, me);
            auditService.human("TASK_CREATE", TARGET, t.getId(), t.getTaskNo(),
                    kv("title", t.getTitle(), "assigneeId", t.getAssigneeId(), "dueDate", t.getDueDate()));
        }
        return detailOf(load(t.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO update(Long id, SaveCmd cmd) {
        long me = UserContext.get();
        WorkTask t = load(id);
        requireOwnerOrAdmin(t, me, "修改");
        requireNotTerminal(t);
        Long assigneeBefore = t.getAssigneeId();
        apply(t, cmd, false);
        if (!Objects.equals(assigneeBefore, t.getAssigneeId())) {
            // 换人走"转派"：要写原因、进时间线；改内容时偷偷换人等于绕过留痕
            throw new BizException(ErrorCode.PARAM_INVALID, "更换执行人请用「转派」并写明原因");
        }
        t.setUpdatedBy(me);
        try (var scope = auditService.scope()) {
            int n = taskMapper.update(null, Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getTitle, t.getTitle())
                    .set(WorkTask::getDescription, t.getDescription())
                    .set(WorkTask::getCategory, t.getCategory())
                    .set(WorkTask::getPriority, t.getPriority())
                    // 显式 SET：清空截止日 / 关联对象也要能落库（updateById 会跳过 null 字段）
                    .set(WorkTask::getDueDate, t.getDueDate())
                    .set(WorkTask::getRefType, t.getRefType())
                    .set(WorkTask::getRefId, t.getRefId())
                    .set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).eq(WorkTask::getStateCode, t.getStateCode()));
            guard(n);
            auditService.human("TASK_UPDATE", TARGET, id, t.getTaskNo(),
                    kv("title", t.getTitle(), "dueDate", t.getDueDate(), "priority", t.getPriority()));
        }
        return detailOf(load(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO claim(Long id) {
        long me = UserContext.get();
        WorkTask t = load(id);
        if (t.getAssigneeId() != null || !S_OPEN.equals(t.getStateCode())) {
            throw new BizException(ErrorCode.CONFLICT, "只能认领任务池里待开始的任务");
        }
        try (var scope = auditService.scope()) {
            // 条件更新：两个人同时点认领，只有一个成功
            int n = taskMapper.update(null, Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getAssigneeId, me).set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).isNull(WorkTask::getAssigneeId).eq(WorkTask::getStateCode, S_OPEN));
            guard(n);
            log(id, "TRANSFER", S_OPEN, S_OPEN, null, me, "认领", me);
            auditService.human("TASK_CLAIM", TARGET, id, t.getTaskNo(), null);
        }
        return detailOf(load(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO start(Long id) {
        long me = UserContext.get();
        WorkTask t = load(id);
        requireAssignee(t, me, "开始");
        if (!S_OPEN.equals(t.getStateCode())) {
            throw new BizException(ErrorCode.CONFLICT, "只有待开始的任务能开始");
        }
        try (var scope = auditService.scope()) {
            int n = taskMapper.update(null, Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getStateCode, S_IN_PROGRESS).set(WorkTask::getStartedAt, LocalDateTime.now())
                    .set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).eq(WorkTask::getStateCode, S_OPEN).eq(WorkTask::getAssigneeId, me));
            guard(n);
            log(id, "START", S_OPEN, S_IN_PROGRESS, null, null, null, me);
            auditService.human("TASK_START", TARGET, id, t.getTaskNo(), null);
        }
        return detailOf(load(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO transfer(Long id, Long toUserId, String comment) {
        long me = UserContext.get();
        WorkTask t = load(id);
        requireNotTerminal(t);
        boolean allowed = Objects.equals(t.getAssigneeId(), me) || Objects.equals(t.getCreatedBy(), me) || isAdmin(me);
        if (!allowed) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有执行人、创建人或系统管理员能转派");
        }
        String c = requireText(comment, "转派必须写明原因");
        if (toUserId == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "请选择转派给谁");
        }
        requireUser(toUserId);
        if (Objects.equals(toUserId, t.getAssigneeId())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "已经是这个人在做了");
        }
        try (var scope = auditService.scope()) {
            // 转给别人后回到"待开始"：新执行人还没开始，不能沿用上一个人的进行中
            var u = Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getAssigneeId, toUserId).set(WorkTask::getStateCode, S_OPEN)
                    .set(WorkTask::getStartedAt, null).set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).eq(WorkTask::getStateCode, t.getStateCode());
            if (t.getAssigneeId() == null) {
                u.isNull(WorkTask::getAssigneeId);
            } else {
                u.eq(WorkTask::getAssigneeId, t.getAssigneeId());
            }
            guard(taskMapper.update(null, u));
            log(id, "TRANSFER", t.getStateCode(), S_OPEN, t.getAssigneeId(), toUserId, c, me);
            auditService.human("TASK_TRANSFER", TARGET, id, t.getTaskNo(),
                    kv("from", t.getAssigneeId(), "to", toUserId, "comment", c));
        }
        return detailOf(load(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO done(Long id, String resultNote) {
        long me = UserContext.get();
        WorkTask t = load(id);
        requireAssignee(t, me, "完成");
        requireNotTerminal(t);
        String note = requireText(resultNote, "完成时必须写明结果（做了什么、结论是什么）");
        try (var scope = auditService.scope()) {
            int n = taskMapper.update(null, Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getStateCode, S_DONE).set(WorkTask::getResultNote, note)
                    .set(WorkTask::getDoneAt, LocalDateTime.now()).set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).eq(WorkTask::getStateCode, t.getStateCode()).eq(WorkTask::getAssigneeId, me));
            guard(n);
            log(id, "DONE", t.getStateCode(), S_DONE, null, null, note, me);
            auditService.human("TASK_DONE", TARGET, id, t.getTaskNo(), kv("resultNote", note));
        }
        return detailOf(load(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO cancel(Long id, String comment) {
        long me = UserContext.get();
        WorkTask t = load(id);
        requireOwnerOrAdmin(t, me, "取消");
        requireNotTerminal(t);
        String c = requireText(comment, "取消必须写明原因");
        try (var scope = auditService.scope()) {
            int n = taskMapper.update(null, Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getStateCode, S_CANCELLED).set(WorkTask::getDoneAt, LocalDateTime.now())
                    .set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).eq(WorkTask::getStateCode, t.getStateCode()));
            guard(n);
            log(id, "CANCEL", t.getStateCode(), S_CANCELLED, null, null, c, me);
            auditService.human("TASK_CANCEL", TARGET, id, t.getTaskNo(), kv("comment", c));
        }
        return detailOf(load(id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskDetailVO reopen(Long id, String comment) {
        long me = UserContext.get();
        WorkTask t = load(id);
        requireOwnerOrAdmin(t, me, "重开");
        if (!TERMINAL.contains(t.getStateCode())) {
            throw new BizException(ErrorCode.CONFLICT, "只有已完成或已取消的任务能重开");
        }
        String c = requireText(comment, "重开必须写明原因");
        try (var scope = auditService.scope()) {
            // 结果说明保留：重开不抹掉上一次的结论，时间线里能看到"做过一次、为什么又打开"
            int n = taskMapper.update(null, Wrappers.<WorkTask>lambdaUpdate()
                    .set(WorkTask::getStateCode, S_OPEN).set(WorkTask::getDoneAt, null).set(WorkTask::getStartedAt, null)
                    .set(WorkTask::getUpdatedBy, me)
                    .eq(WorkTask::getId, id).eq(WorkTask::getStateCode, t.getStateCode()));
            guard(n);
            log(id, "REOPEN", t.getStateCode(), S_OPEN, null, null, c, me);
            auditService.human("TASK_REOPEN", TARGET, id, t.getTaskNo(), kv("comment", c));
        }
        return detailOf(load(id));
    }

    // ===================================================================== 内部

    /** Copies and validates the fields of a task. */
    private void apply(WorkTask t, SaveCmd cmd, boolean creating) {
        if (cmd == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "缺少任务内容");
        }
        String title = requireText(cmd.title(), "任务标题必填");
        if (title.length() > 200) {
            throw new BizException(ErrorCode.PARAM_INVALID, "任务标题不能超过 200 字");
        }
        t.setTitle(title);
        t.setDescription(StringUtils.hasText(cmd.description()) ? cmd.description().trim() : null);
        String cat = requireText(cmd.category(), "请选择任务类别");
        requireDict("TASK_CATEGORY", cat, "任务类别");
        t.setCategory(cat);
        String pri = StringUtils.hasText(cmd.priority()) ? cmd.priority().trim() : "MEDIUM";
        requireDict("CHANGE_PRIORITY", pri, "优先级");
        t.setPriority(pri);
        if (creating) {
            if (cmd.assigneeId() != null) {
                requireUser(cmd.assigneeId());
            }
            t.setAssigneeId(cmd.assigneeId());
        } else if (cmd.assigneeId() != null) {
            t.setAssigneeId(cmd.assigneeId());
        }
        t.setDueDate(cmd.dueDate());
        if (StringUtils.hasText(cmd.refType()) || cmd.refId() != null) {
            String rt = cmd.refType() == null ? "" : cmd.refType().trim().toUpperCase();
            if (!REF_TYPES.contains(rt) || cmd.refId() == null) {
                throw new BizException(ErrorCode.PARAM_INVALID, "关联对象要同时给类型（PART / DOC / CHANGE）和 id");
            }
            if (refInfo(rt, List.of(cmd.refId())).get(cmd.refId()) == null) {
                throw new BizException(ErrorCode.NOT_FOUND, "关联的对象不存在或已删除");
            }
            t.setRefType(rt);
            t.setRefId(cmd.refId());
        } else {
            t.setRefType(null);
            t.setRefId(null);
        }
    }

    private void log(Long taskId, String action, String from, String to, Long fromAssignee, Long toAssignee,
                     String comment, long operator) {
        WorkTaskLog l = new WorkTaskLog();
        l.setTenantId(TenantContext.get());
        l.setTaskId(taskId);
        l.setAction(action);
        l.setFromState(from);
        l.setToState(to);
        l.setFromAssignee(fromAssignee);
        l.setToAssignee(toAssignee);
        l.setComment(comment);
        l.setCreatedBy(operator);
        logMapper.insert(l);
    }

    /** Task detail with its log and the actions open to the current user. */
    private TaskDetailVO detailOf(WorkTask t) {
        long me = UserContext.get();
        List<WorkTaskLog> logs = logMapper.selectList(Wrappers.<WorkTaskLog>lambdaQuery()
                .eq(WorkTaskLog::getTaskId, t.getId()).orderByAsc(WorkTaskLog::getCreatedAt).orderByAsc(WorkTaskLog::getId));
        Set<Long> uids = new HashSet<>();
        logs.forEach(l -> {
            uids.add(l.getCreatedBy());
            uids.add(l.getFromAssignee());
            uids.add(l.getToAssignee());
        });
        Map<Long, String> names = userNames(uids);
        List<LogVO> lv = logs.stream().map(l -> new LogVO(l.getAction(), l.getFromState(), l.getToState(),
                names.get(l.getFromAssignee()), names.get(l.getToAssignee()), l.getComment(), names.get(l.getCreatedBy()),
                fmt(l.getCreatedAt()))).toList();
        return new TaskDetailVO(toVOs(List.of(t)).get(0), t.getDescription(), t.getResultNote(), fmt(t.getStartedAt()),
                actions(t, me), lv);
    }

    /** 当前用户此刻能点的动作 —— 与各写方法里的校验同一套规则 */
    private List<String> actions(WorkTask t, long me) {
        List<String> a = new ArrayList<>();
        boolean admin = isAdmin(me);
        boolean owner = Objects.equals(t.getCreatedBy(), me) || admin;
        boolean assignee = Objects.equals(t.getAssigneeId(), me);
        boolean terminal = TERMINAL.contains(t.getStateCode());
        if (!terminal) {
            if (t.getAssigneeId() == null && S_OPEN.equals(t.getStateCode())) {
                a.add("CLAIM");
            }
            if (assignee && S_OPEN.equals(t.getStateCode())) {
                a.add("START");
            }
            if (assignee) {
                a.add("DONE");
            }
            if (assignee || owner) {
                a.add("TRANSFER");
            }
            if (owner) {
                a.add("EDIT");
                a.add("CANCEL");
            }
        } else if (owner) {
            a.add("REOPEN");
        }
        return a;
    }

    /** Converts tasks with batch lookups of users and linked objects. */
    private List<TaskVO> toVOs(List<WorkTask> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        LocalDate today = LocalDate.now();
        Set<Long> uids = new HashSet<>();
        Map<String, List<Long>> refs = new HashMap<>();
        for (WorkTask t : list) {
            uids.add(t.getAssigneeId());
            uids.add(t.getCreatedBy());
            if (t.getRefType() != null) {
                refs.computeIfAbsent(t.getRefType(), k -> new ArrayList<>()).add(t.getRefId());
            }
        }
        Map<Long, String> names = userNames(uids);
        Map<String, Map<Long, String[]>> refInfo = new HashMap<>();
        refs.forEach((type, ids) -> refInfo.put(type, refInfo(type, ids)));
        Map<String, String> cats = dict("TASK_CATEGORY");
        Map<String, String> pris = dict("CHANGE_PRIORITY");
        List<TaskVO> out = new ArrayList<>();
        for (WorkTask t : list) {
            Integer overdue = null;
            Integer dueIn = null;
            if (t.getDueDate() != null && !TERMINAL.contains(t.getStateCode())) {
                int d = (int) ChronoUnit.DAYS.between(today, t.getDueDate());
                if (d < 0) {
                    overdue = -d;
                } else {
                    dueIn = d;
                }
            }
            String[] ref = t.getRefType() == null ? null : refInfo.get(t.getRefType()).get(t.getRefId());
            out.add(new TaskVO(String.valueOf(t.getId()), t.getTaskNo(), t.getTitle(), t.getCategory(),
                    cats.getOrDefault(t.getCategory(), t.getCategory()), t.getPriority(),
                    pris.getOrDefault(t.getPriority(), t.getPriority()), t.getStateCode(),
                    str(t.getAssigneeId()), names.get(t.getAssigneeId()), str(t.getCreatedBy()), names.get(t.getCreatedBy()),
                    t.getDueDate() == null ? null : t.getDueDate().toString(), overdue, dueIn,
                    t.getRefType(), str(t.getRefId()), ref == null ? null : ref[0], ref == null ? null : ref[1],
                    fmt(t.getCreatedAt()), fmt(t.getDoneAt())));
        }
        return out;
    }

    /** 关联对象 id → [编码, 名称]；已删的对象不在结果里 */
    private Map<Long, String[]> refInfo(String type, Collection<Long> ids) {
        Map<Long, String[]> m = new HashMap<>();
        if (ids.isEmpty()) {
            return m;
        }
        long tenant = TenantContext.get();
        switch (type) {
            case "PART" -> partMapper.selectList(Wrappers.<Part>lambdaQuery().in(Part::getId, ids)
                            .eq(Part::getTenantId, tenant).eq(Part::getDeletedAt, 0L))
                    .forEach(p -> m.put(p.getId(), new String[]{p.getPartNumber(), p.getName()}));
            case "DOC" -> docMapper.selectList(Wrappers.<Doc>lambdaQuery().in(Doc::getId, ids)
                            .eq(Doc::getTenantId, tenant).eq(Doc::getDeletedAt, 0L))
                    .forEach(d -> m.put(d.getId(), new String[]{d.getDocNumber(), d.getName()}));
            case "CHANGE" -> changeMapper.selectList(Wrappers.<ChangeItem>lambdaQuery().in(ChangeItem::getId, ids)
                            .eq(ChangeItem::getTenantId, tenant).eq(ChangeItem::getDeletedAt, 0L))
                    .forEach(c -> m.put(c.getId(), new String[]{c.getChangeNo(), c.getName()}));
            default -> {
            }
        }
        return m;
    }

    private Map<Long, String> userNames(Set<Long> ids) {
        ids.remove(null);
        if (ids.isEmpty()) {
            return Map.of();
        }
        return userMapper.selectList(Wrappers.<SysUser>lambdaQuery().in(SysUser::getId, ids)).stream()
                .collect(Collectors.toMap(SysUser::getId,
                        u -> StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername()));
    }

    private Map<String, String> dict(String type) {
        return dictMapper.selectList(Wrappers.<MdDict>lambdaQuery().eq(MdDict::getTenantId, TenantContext.get())
                        .eq(MdDict::getDictType, type).eq(MdDict::getDeletedAt, 0L)).stream()
                .collect(Collectors.toMap(MdDict::getDictCode, MdDict::getDictLabel, (a, b) -> a));
    }

    private void requireDict(String type, String code, String what) {
        if (!dict(type).containsKey(code)) {
            throw new BizException(ErrorCode.PARAM_INVALID, what + "不在字典 " + type + " 里：" + code);
        }
    }

    private void requireUser(Long uid) {
        SysUser u = userMapper.selectById(uid);
        if (u == null || !Objects.equals(u.getTenantId(), TenantContext.get()) || u.getDeletedAt() == null
                || u.getDeletedAt() != 0L || Boolean.FALSE.equals(u.getEnabled())) {
            throw new BizException(ErrorCode.NOT_FOUND, "执行人不存在或已停用");
        }
    }

    private WorkTask load(Long id) {
        WorkTask t = id == null ? null : taskMapper.selectById(id);
        if (t == null || !Objects.equals(t.getTenantId(), TenantContext.get()) || t.getDeletedAt() != 0L) {
            throw new BizException(ErrorCode.NOT_FOUND, "任务不存在");
        }
        return t;
    }

    /** 可见：创建人 / 执行人 / 经手过的人 / 任务池 / 系统管理员 */
    private void requireVisible(WorkTask t, long me) {
        if (Objects.equals(t.getCreatedBy(), me) || Objects.equals(t.getAssigneeId(), me)
                || (t.getAssigneeId() == null && S_OPEN.equals(t.getStateCode())) || isAdmin(me)) {
            return;
        }
        boolean handled = logMapper.selectCount(Wrappers.<WorkTaskLog>lambdaQuery().eq(WorkTaskLog::getTaskId, t.getId())
                .and(x -> x.eq(WorkTaskLog::getFromAssignee, me).or().eq(WorkTaskLog::getToAssignee, me))) > 0;
        if (!handled) {
            // 不区分"不存在"与"看不见"：否则能用 id 探测别人的任务是否存在
            throw new BizException(ErrorCode.NOT_FOUND, "任务不存在");
        }
    }

    private void requireOwnerOrAdmin(WorkTask t, long me, String what) {
        if (!Objects.equals(t.getCreatedBy(), me) && !isAdmin(me)) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有创建人或系统管理员能" + what + "任务");
        }
    }

    private static void requireAssignee(WorkTask t, long me, String what) {
        if (!Objects.equals(t.getAssigneeId(), me)) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有执行人能" + what + "任务" + (t.getAssigneeId() == null ? "（请先认领）" : ""));
        }
    }

    private static void requireNotTerminal(WorkTask t) {
        if (TERMINAL.contains(t.getStateCode())) {
            throw new BizException(ErrorCode.CONFLICT, "任务已结束（" + t.getStateCode() + "），请先重开");
        }
    }

    private static String requireText(String s, String msg) {
        if (!StringUtils.hasText(s)) {
            throw new BizException(ErrorCode.PARAM_INVALID, msg);
        }
        return s.trim();
    }

    private static void guard(int n) {
        if (n == 0) {
            throw new BizException(ErrorCode.CONFLICT, "任务状态已被别人改变，请刷新后重试");
        }
    }

    private boolean isAdmin(long uid) {
        return aclService.can(uid, AclTargets.SYS, 0L, PermBits.MANAGE_PERM);
    }

    private LambdaQueryWrapper<WorkTask> alive() {
        return Wrappers.<WorkTask>lambdaQuery().eq(WorkTask::getTenantId, TenantContext.get()).eq(WorkTask::getDeletedAt, 0L);
    }

    private static String str(Long v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String fmt(LocalDateTime t) {
        return t == null ? null : t.format(TS);
    }
}
