package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.AddAffectedCmd;
import com.aiplm.plm.core.dto.AffectedItemVO;
import com.aiplm.plm.core.dto.AffectedSuggestVO;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.dto.ChangeExecResultVO;
import com.aiplm.plm.core.dto.ChangeIssueVO;
import com.aiplm.plm.core.dto.ChangeLockVO;
import com.aiplm.plm.core.dto.ChangeLogVO;
import com.aiplm.plm.core.dto.ChangeTransitionCmd;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.dto.AttachmentVO;
import com.aiplm.plm.core.dto.CreateEcrCmd;
import com.aiplm.plm.core.dto.CountersignCmd;
import com.aiplm.plm.core.dto.CreateIssueCmd;
import com.aiplm.plm.core.dto.EmergencyCmd;
import com.aiplm.plm.core.dto.ReplacementVO;
import com.aiplm.plm.core.dto.VerifyChangeCmd;
import com.aiplm.plm.core.service.AttachmentService;
import com.aiplm.plm.core.service.ChangeService;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.http.HttpHeaders;
import com.aiplm.plm.core.service.ChangeImpactService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 变更域（UC-CHG-01 问题 / UC-CHG-02 变更申请与影响评估）。
 *
 * <p>★ body 里的 id 一律按<b>文本</b>解析（前端雪花 ID 恒为字符串，docs/20 坑 11）。
 *
 * <p>★ 审批动作走统一的 {@code /transition} 而不是每个动作一个端点：
 * 加一级会签时若每个动作一个端点，就得同时改前端、改控制器、改权限；
 * 统一端点之后只是多传一个 {@code action} 字符串，而它的取值来自后端
 * {@code GET /actions}（字典驱动），全链路不用改。
 */
@RestController
@RequestMapping("/api/changes")
public class ChangeController {

    private final ChangeService service;
    private final ChangeImpactService impactService;
    private final AttachmentService attachmentService;

    public ChangeController(ChangeService service, ChangeImpactService impactService,
                            AttachmentService attachmentService) {
        this.service = service;
        this.impactService = impactService;
        this.attachmentService = attachmentService;
    }

    // ---------------- UC-CHG-01 问题 ----------------

    @GetMapping("/issues")
    public R<PageResult<ChangeIssueVO>> issues(@RequestParam(defaultValue = "1") long current,
                                               @RequestParam(defaultValue = "20") long size,
                                               @RequestParam(required = false) String keyword,
                                               @RequestParam(required = false) String stateCode) {
        return R.ok(service.pageIssues(current, size, keyword, stateCode));
    }

    /**
     * 提交变更问题（UC-CHG-01）。
     *
     * <p>{@code fileIds} 是 AC-2 的证据附件：先 {@code POST /api/files/upload} 拿 id，
     * 再在这里带上 —— 上传与建单分开，是为了让"上传成功但建单失败"有一个明确的归属
     * （那份文件就是一份没人认领的文件，清理任务可以按孤儿处理，而不是藏在半个业务对象里）。
     */
    @PostMapping("/issues")
    public R<ChangeIssueVO> createIssue(@RequestBody JsonNode b) {
        return R.ok(service.createIssue(new CreateIssueCmd(text(b, "title"), text(b, "description"),
                text(b, "sourceType"), text(b, "sourceRef"), text(b, "initiator"), text(b, "severity"),
                ids(b, "fileIds"), text(b, "evidencePurpose"))));
    }

    // ---------------- UC-CHG-01 AC-2 证据附件 ----------------

    @GetMapping("/issues/{issueId}/attachments")
    public R<List<AttachmentVO>> issueAttachments(@PathVariable Long issueId) {
        return R.ok(attachmentService.list(AttachmentService.OWNER_CHANGE_ISSUE, issueId));
    }

    @PostMapping("/issues/{issueId}/attachments")
    public R<AttachmentVO> addIssueAttachment(@PathVariable Long issueId, @RequestBody JsonNode b) {
        return R.ok(attachmentService.attach(AttachmentService.OWNER_CHANGE_ISSUE, issueId,
                b.path("fileId").isNumber() ? b.path("fileId").asLong() : null,
                text(b, "purpose")));
    }

    @DeleteMapping("/issues/{issueId}/attachments/{attachmentId}")
    public R<Void> removeIssueAttachment(@PathVariable Long issueId, @PathVariable Long attachmentId) {
        attachmentService.detach(AttachmentService.OWNER_CHANGE_ISSUE, issueId, attachmentId);
        return R.ok(null);
    }

    // ---------------- UC-CHG-02 变更申请 ----------------

    @GetMapping
    public R<PageResult<ChangeVO>> page(@RequestParam(defaultValue = "1") long current,
                                        @RequestParam(defaultValue = "20") long size,
                                        @RequestParam(required = false) String changeType,
                                        @RequestParam(required = false) String keyword,
                                        @RequestParam(required = false) String stateCode) {
        return R.ok(service.pageChanges(current, size, changeType, keyword, stateCode));
    }

    @PostMapping("/ecr")
    public R<ChangeVO> createEcr(@RequestBody JsonNode b) {
        return R.ok(service.createEcr(new CreateEcrCmd(text(b, "name"), text(b, "description"),
                text(b, "category"), text(b, "priority"), ids(b, "issueIds"),
                text(b, "milestoneCode"), date(b, "targetDate"), ids(b, "seedPartIds"))));
    }

    @GetMapping("/{id}")
    public R<ChangeDetailVO> detail(@PathVariable Long id) {
        return R.ok(service.detail(id));
    }

    /**
     * 这张单的完整操作链（UC-CHG-04 AC-5），时间正序。
     *
     * <p>不分页：一张单的日志条数由它走过的审批步数决定（十几到几十条），
     * 分页反而让"它到底经历了什么"这个一次性阅读的问题变成翻页。
     * 跨单的检索走 {@code /api/change-logs}。
     */
    @GetMapping("/{id}/logs")
    public R<List<ChangeLogVO>> logs(@PathVariable Long id) {
        return R.ok(service.logs(id));
    }

    /** 反查影响项候选（不落库）。给前端勾选，勾中的再 POST /affected */
    @PostMapping("/{id}/affected/suggest")
    public R<List<AffectedSuggestVO>> suggest(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(service.suggestAffected(id, ids(b, "seedPartIds")));
    }

    /**
     * 影响分析（代码算，不依赖 AI 开关）：已评估与未评估候选分组给出，每项带反查路径与风险标记。
     * {@code seedPartIds} 逗号分隔的物料 id（字符串）；不传 = 取本单已有的物料类影响项
     */
    @GetMapping("/{id}/impact")
    public R<ChangeImpactService.Analysis> impact(@PathVariable Long id,
                                                  @RequestParam(required = false) List<Long> seedPartIds) {
        return R.ok(impactService.analyze(id, seedPartIds));
    }

    /** 影响分析导出 xlsx：已评估 / 未评估候选两个 sheet，首行写口径与反查种子 */
    @GetMapping("/{id}/impact/export")
    public ResponseEntity<byte[]> impactExport(@PathVariable Long id,
                                               @RequestParam(required = false) List<Long> seedPartIds) {
        byte[] xlsx = impactService.export(id, seedPartIds);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"impact-" + id + ".xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(xlsx);
    }

    @PostMapping("/{id}/affected")
    public R<List<AffectedItemVO>> addAffected(@PathVariable Long id, @RequestBody JsonNode b) {
        List<AddAffectedCmd> items = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get("items");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                items.add(new AddAffectedCmd(text(n, "targetType"), id(n, "targetId"),
                        text(n, "impactType"), text(n, "impactReason"), text(n, "source")));
            }
        } else if (b != null && b.has("targetId")) {
            items.add(new AddAffectedCmd(text(b, "targetType"), id(b, "targetId"),
                    text(b, "impactType"), text(b, "impactReason"), text(b, "source")));
        }
        return R.ok(service.addAffected(id, items));
    }

    /**
     * 标记该影响项"内容已改完"（执行前的门槛）。
     *
     * <p>与 {@code /execute} 分开：这里只是"改完了"，把 A 变成 B 是 execute 的事。
     */
    @PostMapping("/{id}/affected/{itemId}/done")
    public R<AffectedItemVO> markDone(@PathVariable Long id, @PathVariable Long itemId) {
        return R.ok(service.markAffectedDone(id, itemId));
    }

    @DeleteMapping("/{id}/affected/{itemId}")
    public R<Void> removeAffected(@PathVariable Long id, @PathVariable Long itemId) {
        service.removeAffected(id, itemId);
        return R.ok();
    }

    /** 走一步审批链。动作取值来自 {@code GET /actions}，不是前端写死的按钮 */
    @PostMapping("/{id}/transition")
    public R<ChangeDetailVO> transition(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.transition(id, new ChangeTransitionCmd(text(b, "action"), text(b, "comment"))));
    }

    /** 当前登录人在该状态下能点哪些动作（前端按钮显隐的唯一依据） */
    @GetMapping("/actions")
    public R<List<String>> actions(@RequestParam(required = false) String stateCode) {
        return R.ok(service.allowedActions(stateCode));
    }

    /**
     * 处置策略清单（策略配置页）：字典里的码 + 代码里谁实现了它 + 缺口。
     *
     * <p>★ 这两份清单不一致时<b>系统不会报错</b>，要等执行到那一项才抛"未注册的策略"。
     * 所以它们必须能在界面上并排看到，而不是各看各的。
     */
    @GetMapping("/strategies")
    public R<List<ChangeService.StrategyView>> strategies() {
        return R.ok(service.strategies());
    }

    // ==================== UC-CHG-03 业务锁 ====================

    /** 给全部影响项上业务锁。锁住后任何人（含 ADMIN）都不能检出这些对象 */
    @PostMapping("/{id}/lock")
    public R<Integer> lock(@PathVariable Long id) {
        return R.ok(service.lockAffected(id));
    }

    @PostMapping("/{id}/unlock")
    public R<Integer> unlock(@PathVariable Long id) {
        return R.ok(service.unlockAffected(id));
    }

    /** 这个对象正被哪些未关闭的变更单动（"正在 ECO-xxx 变更中"） */
    @GetMapping("/locks")
    public R<List<ChangeLockVO>> locks(@RequestParam String targetType, @RequestParam Long targetId) {
        return R.ok(service.locksOf(targetType, targetId));
    }

    // ==================== UC-CHG-04 执行 / UC-CHG-05 验证 ====================

    /** 批量执行：一个事务内逐项处置 → 反查父件连带升版 → 转 VERIFYING */
    @PostMapping("/{id}/execute")
    public R<ChangeExecResultVO> execute(@PathVariable Long id) {
        return R.ok(service.execute(id));
    }

    /** 验证通过 → CLOSED 并解锁；不通过 → 退回 IMPLEMENTING（必填原因） */
    @PostMapping("/{id}/verify")
    public R<ChangeDetailVO> verify(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(service.verify(id, new VerifyChangeCmd(
                b != null && b.get("pass") != null && b.get("pass").asBoolean(false),
                text(b, "comment"))));
    }

    /** 这个对象被变号替代成了什么（查旧件时给"已被 XXXX 替代"） */
    @GetMapping("/replacement")
    public R<ReplacementVO> replacement(@RequestParam String targetType, @RequestParam Long targetId) {
        return R.ok(service.replacementOf(targetType, targetId));
    }

    // ==================== UC-CHG-05 AC-5 紧急快车道 ====================

    /**
     * 把评估中的 ECR 切到快车道：跳过评审直接生成可执行的 ECO，并在 ECO 上记补签欠账。
     * 能力 {@code CHANGE_EMERGENCY} 默认关闭，关着时明确拒绝（50030）。
     */
    @PostMapping("/{id}/emergency")
    public R<ChangeDetailVO> emergency(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        return R.ok(service.emergency(id, new EmergencyCmd(text(b, "reason"))));
    }

    /** 事后补签（不改状态）。{@code pass=false} 是否决：记下来，但执行已经发生、撤销不了 */
    @PostMapping("/{id}/countersign")
    public R<ChangeDetailVO> countersign(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        Boolean pass = b == null || b.get("pass") == null || b.get("pass").isNull() ? null : b.get("pass").asBoolean();
        return R.ok(service.countersign(id, new CountersignCmd(pass, text(b, "comment"))));
    }

    /** 待补签清单 —— "先斩后奏还没补票"的 ECO */
    @GetMapping("/countersign/pending")
    public R<List<ChangeVO>> pendingCountersign() {
        return R.ok(service.pendingCountersign());
    }

    // ---------------- JSON 取值 ----------------

    private static String text(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static Long id(JsonNode b, String f) {
        String s = text(b, f);
        return s == null || s.isBlank() ? null : Long.valueOf(s.trim());
    }

    private static LocalDate date(JsonNode b, String f) {
        String s = text(b, f);
        return s == null || s.isBlank() ? null : LocalDate.parse(s.trim());
    }

    private static List<Long> ids(JsonNode b, String f) {
        List<Long> out = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get(f);
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                String s = n.isNull() ? null : n.asText();
                if (s != null && !s.isBlank()) {
                    out.add(Long.valueOf(s.trim()));
                }
            }
        }
        return out;
    }
}
