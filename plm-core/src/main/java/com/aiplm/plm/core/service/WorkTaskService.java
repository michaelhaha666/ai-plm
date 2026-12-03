package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;

import java.time.LocalDate;
import java.util.List;

/**
 * 临时任务（registry task-temp）。
 *
 * <p>状态：OPEN 待开始 → IN_PROGRESS 进行中 → DONE 已完成；任一未结束状态可 CANCELLED；
 * DONE / CANCELLED 可由创建人重开回 OPEN。
 *
 * <p>谁能做什么：
 * <ul>
 *   <li>看：创建人、当前执行人、经手过的人（流转记录里出现过）、系统管理员；没有执行人的任务（任务池）所有人可见；</li>
 *   <li>认领：任务池里的任务，任何人；开始 / 完成：当前执行人（完成必须写结果）；</li>
 *   <li>转派：当前执行人、创建人、系统管理员（必须写原因）；</li>
 *   <li>改内容 / 取消 / 重开：创建人、系统管理员（取消与重开必须写原因）。</li>
 * </ul>
 * 每一步都落 {@code work_task_log}（时间线）并写全局审计。
 */
public interface WorkTaskService {

    String S_OPEN = "OPEN";
    String S_IN_PROGRESS = "IN_PROGRESS";
    String S_DONE = "DONE";
    String S_CANCELLED = "CANCELLED";

    /** scope：ASSIGNED 派给我 / CREATED 我创建的 / POOL 待认领 / ALL 全部（仅系统管理员） */
    PageResult<TaskVO> page(String scope, String state, String keyword, boolean overdueOnly, int current, int size);

    TaskDetailVO detail(Long id);

    /** 任务中心计数：派给我的未结束 / 其中超期 / 我创建的未结束 / 任务池 */
    Summary summary();

    /** 可选执行人（启用的用户，按姓名 / 账号模糊查，最多 50 个）。任务的读者多半不是管理员，不能复用 /admin/users */
    List<Assignee> assignees(String keyword);

    TaskDetailVO create(SaveCmd cmd);

    TaskDetailVO update(Long id, SaveCmd cmd);

    TaskDetailVO claim(Long id);

    TaskDetailVO start(Long id);

    TaskDetailVO transfer(Long id, Long toUserId, String comment);

    TaskDetailVO done(Long id, String resultNote);

    TaskDetailVO cancel(Long id, String comment);

    TaskDetailVO reopen(Long id, String comment);

    /** 派给某人的未结束任务（工作台简报用；不做可见性判断 —— 调用方只会传当前用户） */
    List<TaskVO> openAssignedTo(long userId, int limit);

    record SaveCmd(String title, String description, String category, String priority, Long assigneeId,
                   LocalDate dueDate, String refType, Long refId) {
    }

    /**
     * overdueDays / dueInDays：只对未结束的任务给；int 不用 long（装箱 Long 会被序列化成字符串）。
     * refCode / refName：关联对象的编码与名称（对象已删时为 null，前端显示"已删除"）。
     */
    record TaskVO(String id, String taskNo, String title, String category, String categoryLabel, String priority,
                  String priorityLabel, String stateCode, String assigneeId, String assigneeName, String createdBy,
                  String creatorName, String dueDate, Integer overdueDays, Integer dueInDays, String refType,
                  String refId, String refCode, String refName, String createdAt, String doneAt) {
    }

    /** actions：当前用户此刻能点的动作（前端按钮显隐的唯一依据，不在前端重算权限） */
    record TaskDetailVO(TaskVO task, String description, String resultNote, String startedAt,
                        List<String> actions, List<LogVO> logs) {
    }

    record LogVO(String action, String fromState, String toState, String fromAssigneeName, String toAssigneeName,
                 String comment, String operatorName, String createdAt) {
    }

    /** admin：当前用户能否看「全部」（系统管理员） */
    record Summary(int assignedOpen, int assignedOverdue, int assignedDueSoon, int createdOpen, int pool, boolean admin) {
    }

    record Assignee(String id, String name, String username, String orgName) {
    }
}
