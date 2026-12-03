package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.SystemAdminService;
import com.aiplm.plm.core.service.SystemAdminService.AuditQuery;
import com.aiplm.plm.core.service.SystemAdminService.AuditVO;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 问答式追溯（docs/21 §3.4「审计日志」）："上周谁改过 DEMO-1000 / 张工昨天做了什么 / AI 最近执行了哪些操作"。
 *
 * <p>与审计页同一入口 {@link SystemAdminService#pageAudit}：只有系统管理员（SYS 域 MANAGE_PERM）能查。
 * 注册表按 {@link #requiredPerm()} 裁剪 tools/list —— 非管理员的模型<b>根本看不到</b>这个工具。
 *
 * <p>只回操作摘要（谁 / 何时 / 动作 / 对象 / 结果），不回 before / after 全文：
 * 那是逐字段的数据快照，量大且可能含敏感内容，要看细节去审计页。
 * 对象编码按 targetType 放进 partNumber / docNumber / changeNo，引用校验才认得（见 GetChangeTool 类注释）。
 */
@Component
public class QueryAuditTool implements AiTool {

    private static final int MAX_LIMIT = 50;
    private static final int MAX_DAYS = 90;

    private final SystemAdminService adminService;

    public QueryAuditTool(SystemAdminService adminService) {
        this.adminService = adminService;
    }

    @Override
    public String name() {
        return "query_audit";
    }

    @Override
    public String description() {
        return "查操作记录（审计日志）：谁在什么时候对什么对象做了什么、是人还是 AI 做的、结果如何。"
                + "用户问「谁改过 X / 某人最近做了什么 / AI 执行过哪些操作」时用它。"
                + "按对象查时把编码填进 keyword（对象名称匹配）；按人查填 username；默认查最近 7 天，最多 90 天。"
                + "只返回摘要，不含字段级前后值。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("keyword", prop("string", "对象编码或名称片段（如 DEMO-1000、D000001）")),
                Map.entry("username", prop("string", "操作人登录名（如 admin、engineer）")),
                Map.entry("targetType", prop("string", "对象类型：PART / BOM / DOC / CHANGE / SYS")),
                Map.entry("actorType", prop("string", "HUMAN（人）/ AI / SYSTEM")),
                Map.entry("action", prop("string", "动作码，如 CREATE / CHECKIN / STATE_CHANGE；不确定就不填")),
                Map.entry("days", prop("integer", "往前查几天，默认 7，最大 90")),
                Map.entry("limit", prop("integer", "最多返回条数，默认 20，最大 50"))
        ), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.SYS;
    }

    @Override
    public long requiredPerm() {
        return PermBits.MANAGE_PERM;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        int limit = intArg(args, "limit", 20, 1, MAX_LIMIT);
        int days = intArg(args, "days", 7, 1, MAX_DAYS);
        PageResult<AuditVO> page = adminService.pageAudit(new AuditQuery(1, limit,
                upper(str(args, "actorType")), upper(str(args, "targetType")), upper(str(args, "action")),
                blankToNull(str(args, "username")), LocalDateTime.now().minusDays(days), null,
                blankToNull(str(args, "keyword"))));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (AuditVO a : page.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", a.createdAt() == null ? null : a.createdAt().toString());
            m.put("operator", a.operatorName());
            m.put("actorType", a.actorType());
            m.put("aiMode", a.aiMode());
            m.put("confirmedBy", a.confirmedByName());
            m.put("action", a.action());
            m.put("targetType", a.targetType());
            String code = a.targetName();
            switch (a.targetType() == null ? "" : a.targetType()) {
                case "PART" -> m.put("partNumber", code);
                case "DOC" -> m.put("docNumber", code);
                case "CHANGE" -> m.put("changeNo", code);
                default -> m.put("target", code);
            }
            m.put("result", a.result());
            if (a.errorMessage() != null) {
                m.put("error", a.errorMessage());
            }
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", days);
        out.put("total", page.getTotal());
        out.put("records", rows);
        return ToolResult.ok(out, "最近 " + days + " 天共 " + page.getTotal() + " 条匹配的操作记录"
                + (page.getTotal() > rows.size() ? "，返回最新 " + rows.size() + " 条" : "") + "。");
    }

    private static String upper(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
