package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ChangeNoticeVO;
import com.aiplm.plm.core.dto.NotifyGroupAdminVO;
import com.aiplm.plm.core.dto.NotifyGroupVO;
import com.aiplm.plm.core.dto.SaveNoticeCmd;
import com.aiplm.plm.core.dto.SaveNotifyGroupCmd;
import com.aiplm.plm.core.service.ChangeNoticeService;
import com.aiplm.plm.core.service.NotifyGroupService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 变更通知单（UC-CHG-06）与通知组。
 *
 * <p>★ body 里的 id 一律按<b>文本</b>解析（前端雪花 ID 恒为字符串，docs/20 坑 11）。
 *
 * <p>★ 签收 / 阅读挂在<b>回执</b>上（{@code /recipients/{rid}/ack}），不挂在通知单上：
 * 一张单有多个收件人，"签收这张单"说不清是谁签的。
 * 是不是你的回执由服务端判 —— 前端不显示按钮不算防护。
 */
@RestController
public class ChangeNoticeController {

    private final ChangeNoticeService service;
    private final NotifyGroupService groupService;

    public ChangeNoticeController(ChangeNoticeService service, NotifyGroupService groupService) {
        this.service = service;
        this.groupService = groupService;
    }

    /** 某张 ECO 的全部通知单 */
    @GetMapping("/api/changes/{changeId}/notices")
    public R<List<ChangeNoticeVO>> ofChange(@PathVariable Long changeId) {
        return R.ok(service.ofChange(changeId));
    }

    /** 建通知单（草稿）。收件人 = 点名的 recipients + 通知组 groupIds 实时解析 */
    @PostMapping("/api/changes/{changeId}/notices")
    public R<ChangeNoticeVO> create(@PathVariable Long changeId, @RequestBody JsonNode b) {
        List<SaveNoticeCmd.Recipient> recipients = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get("recipients");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                recipients.add(new SaveNoticeCmd.Recipient(text(n, "recipientType"), text(n, "recipientId"),
                        text(n, "recipientName")));
            }
        }
        return R.ok(service.create(new SaveNoticeCmd(String.valueOf(changeId), text(b, "noticeType"),
                text(b, "title"), text(b, "content"), json(b, "effectivityJson"), texts(b, "groupIds"),
                recipients, text(b, "channelCode"), json(b, "attachmentJson"))));
    }

    /** 我收到的通知（不含草稿） */
    @GetMapping("/api/change-notices/mine")
    public R<List<ChangeNoticeVO>> mine() {
        return R.ok(service.mine());
    }

    @GetMapping("/api/change-notices/{id}")
    public R<ChangeNoticeVO> get(@PathVariable Long id) {
        return R.ok(service.get(id));
    }

    /** 发布：PENDING → SENT（逐个收件人各自成败） */
    @PostMapping("/api/change-notices/{id}/issue")
    public R<ChangeNoticeVO> issue(@PathVariable Long id) {
        return R.ok(service.issue(id));
    }

    /** 未签收清单（AC-5 导出用） */
    @GetMapping("/api/change-notices/{id}/unacked")
    public R<List<ChangeNoticeVO.RecipientVO>> unacked(@PathVariable Long id) {
        return R.ok(service.unacked(id));
    }

    @PostMapping("/api/change-notices/recipients/{rid}/read")
    public R<ChangeNoticeVO> read(@PathVariable Long rid) {
        return R.ok(service.read(rid));
    }

    @PostMapping("/api/change-notices/recipients/{rid}/ack")
    public R<ChangeNoticeVO> ack(@PathVariable Long rid) {
        return R.ok(service.ack(rid));
    }

    /** 启用的通知组；带 changeId 时一并给出针对该单的解析结果（"会通知到谁、为什么"） */
    @GetMapping("/api/notify-groups")
    public R<List<NotifyGroupVO>> groups(@RequestParam(required = false) Long changeId) {
        return R.ok(groupService.list(changeId));
    }

    // ---------------- 通知组维护（P3 通知组维护页） ----------------

    /**
     * 维护端清单：<b>含已停用</b>，带静态成员明细。
     *
     * <p>与上面的 {@code GET /api/notify-groups} 刻意分成两个端点：
     * 那个是"签发时能选哪些组"（只有启用的、只要解析结果），
     * 这个是"这些组怎么配的"（全部、要原始成员行）。
     * 合成一个端点就要靠参数区分两种语义，迟早有人用错一次 ——
     * 而用错的后果是编辑页把"解析结果"当成"配置"回存，规则就被固化成名单了。
     */
    @GetMapping("/api/notify-groups/admin")
    public R<List<NotifyGroupAdminVO>> adminGroups(@RequestParam(required = false) Long previewChangeId) {
        return R.ok(groupService.adminList(previewChangeId));
    }

    /** 新建（无 id）/ 修改（有 id）。成员整份替换 */
    @PostMapping("/api/notify-groups")
    public R<NotifyGroupAdminVO> saveGroup(@RequestBody JsonNode b) {
        List<SaveNotifyGroupCmd.Member> members = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get("members");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                members.add(new SaveNotifyGroupCmd.Member(text(n, "memberType"), text(n, "memberId"),
                        text(n, "channelCode")));
            }
        }
        JsonNode en = b == null ? null : b.get("enabled");
        Boolean enabled = en == null || en.isNull() ? null : en.asBoolean(true);
        return R.ok(groupService.save(new SaveNotifyGroupCmd(text(b, "id"), text(b, "groupCode"),
                text(b, "name"), text(b, "groupType"), json(b, "ruleJson"), text(b, "channelCode"),
                text(b, "description"), enabled, members)));
    }

    /** 启停。停用后这个组不能再用于签发（服务端会拒），所以这是个有后果的开关 */
    @PutMapping("/api/notify-groups/{id}/enabled")
    public R<NotifyGroupAdminVO> setGroupEnabled(@PathVariable Long id, @RequestParam boolean value) {
        return R.ok(groupService.setEnabled(id, value));
    }

    /** 删除（软删）。已发出的通知单回执不受影响 */
    @DeleteMapping("/api/notify-groups/{id}")
    public R<Void> deleteGroup(@PathVariable Long id) {
        groupService.delete(id);
        return R.ok();
    }

    // ---------------- JSON 取值 ----------------

    private static String text(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    /** JSON 列既接受字符串（已序列化）也接受对象 —— 前端两种写法都常见 */
    private static String json(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        if (v == null || v.isNull()) {
            return null;
        }
        return v.isTextual() ? v.asText() : v.toString();
    }

    private static List<String> texts(JsonNode b, String f) {
        List<String> out = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get(f);
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                if (!n.isNull() && !n.asText().isBlank()) {
                    out.add(n.asText().trim());
                }
            }
        }
        return out;
    }
}
