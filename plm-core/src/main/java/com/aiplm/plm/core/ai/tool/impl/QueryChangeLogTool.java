package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.mapper.ChangeLogQueryMapper;
import com.aiplm.plm.core.security.AclTargets;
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
 * 变更执行日志问答（docs/21 §3.4「变更通知单 / 执行日志：执行日志可问答」）：
 * "上周 ECO000012 改了哪些件、谁执行的 / DEMO-1110 经历过哪些变更动作 / 最近谁批准过变更"。
 *
 * <p>只读、变更域 READ 权限即可（与变更单详情页的审批链时间轴同一权限）。
 * 每条记录把变更单号放进 {@code changeNo}、物料 / 文档编码放进 {@code partNumber} / {@code docNumber}，
 * 回答里点名的编码才能过引用校验（同 {@code QueryAuditTool} 的做法）。
 */
@Component
public class QueryChangeLogTool implements AiTool {

    private static final int MAX_LIMIT = 50;
    private static final int MAX_DAYS = 365;

    private final ChangeLogQueryMapper mapper;

    public QueryChangeLogTool(ChangeLogQueryMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public String name() {
        return "query_change_log";
    }

    @Override
    public String description() {
        return "查变更单的执行日志：每一步动作（建单 / 提交 / 批准 / 执行 / 标记改完 / 验证 / 关闭 / 取消 …）、谁做的、什么时候、"
                + "从什么状态到什么状态、执行时动到了哪个物料或文档的哪个版本。"
                + "用户问「某变更单改了哪些件、谁执行 / 批准的」「某个件经历过哪些变更」时用它。"
                + "按单查填 changeNo；按件查填 partNumber（会把影响项里有这个件的变更单都找出来）；默认最近 30 天，最多 365 天。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("changeNo", prop("string", "变更单号，如 ECO000012 / ECR000034")),
                Map.entry("partNumber", prop("string", "物料编码")),
                Map.entry("action", prop("string", "动作码：CREATE / SUBMIT / APPROVE / REJECT / IMPLEMENT / EXECUTE / "
                        + "CONTENT_DONE / VERIFY / CLOSE / CANCEL / EMERGENCY / COUNTERSIGN；不确定就不填")),
                Map.entry("days", prop("integer", "往前查几天，默认 30，最大 365")),
                Map.entry("limit", prop("integer", "最多返回条数，默认 30，最大 50"))
        ), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.CHANGE;
    }

    @Override
    public long requiredPerm() {
        return PermBits.READ;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        int limit = intArg(args, "limit", 30, 1, MAX_LIMIT);
        int days = intArg(args, "days", 30, 1, MAX_DAYS);
        String changeNo = blank(str(args, "changeNo"));
        String partNumber = blank(str(args, "partNumber"));
        String action = blank(str(args, "action"));
        List<Map<String, Object>> rows = mapper.query(TenantContext.get(), LocalDateTime.now().minusDays(days),
                changeNo == null ? null : changeNo.toUpperCase(Locale.ROOT), partNumber,
                action == null ? null : action.toUpperCase(Locale.ROOT), limit);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", r.get("at") == null ? null : String.valueOf(r.get("at")));
            m.put("changeNo", r.get("changeNo"));
            m.put("changeName", r.get("changeName"));
            m.put("action", r.get("action"));
            if (r.get("fromState") != null || r.get("toState") != null) {
                m.put("state", r.get("fromState") + " → " + r.get("toState"));
            }
            if (r.get("partNumber") != null) {
                m.put("partNumber", r.get("partNumber"));
                m.put("revision", r.get("partRevision"));
            }
            if (r.get("docNumber") != null) {
                m.put("docNumber", r.get("docNumber"));
                m.put("revision", r.get("docRevision"));
            }
            m.put("operator", r.get("operator"));
            if (r.get("detail") != null) {
                String d = String.valueOf(r.get("detail"));
                m.put("detail", d.length() > 200 ? d.substring(0, 200) + "…" : d);
            }
            out.add(m);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("days", days);
        res.put("count", out.size());
        res.put("records", out);
        return ToolResult.ok(res, "最近 " + days + " 天匹配的变更执行日志 " + out.size() + " 条"
                + (out.size() == limit ? "（已到上限，可能还有更早的）" : "") + "。");
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
