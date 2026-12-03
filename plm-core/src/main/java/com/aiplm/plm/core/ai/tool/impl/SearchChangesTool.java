package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/** 检索变更申请 / 变更单（ECR / ECO）。走 {@link ChangeService#pageChanges}（变更域能力关闭时服务直接拒绝） */
@Component
public class SearchChangesTool implements AiTool {

    private static final int MAX_LIMIT = 50;

    private final ChangeService changeService;

    public SearchChangesTool(ChangeService changeService) {
        this.changeService = changeService;
    }

    @Override
    public String name() {
        return "search_changes";
    }

    @Override
    public String description() {
        return "按单号或标题片段检索变更申请（ECR）与变更单（ECO），可按类型、状态过滤。"
                + "用户问「最近有哪些变更 / 哪些 ECO 还没关闭 / 关于某件的变更」时用它；"
                + "要看某张单的影响项、审批过程，拿到单号后用 get_change。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("keyword", prop("string", "单号或标题片段；不填 = 不按关键字过滤")),
                Map.entry("changeType", prop("string", "可选：ECR（变更申请）/ ECO（变更单）")),
                Map.entry("stateCode", prop("string", "可选：状态码；不确定取值时不要填")),
                Map.entry("limit", prop("integer", "最多返回条数，默认 20，最大 50"))
        ), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.CHANGE;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        int limit = intArg(args, "limit", 20, 1, MAX_LIMIT);
        String type = str(args, "changeType");
        PageResult<ChangeVO> page = changeService.pageChanges(1, limit,
                type == null || type.isBlank() ? null : type.trim().toUpperCase(), str(args, "keyword"),
                str(args, "stateCode"));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ChangeVO c : page.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("changeNo", c.changeNo());
            m.put("name", c.name());
            m.put("changeType", c.changeType());
            m.put("state", c.stateCode());
            m.put("priority", c.priority());
            m.put("author", c.authorName());
            m.put("affectedCount", c.affectedCount());
            m.put("pendingCount", c.pendingCount());
            m.put("createdAt", c.createdAt() == null ? null : c.createdAt().toString());
            m.put("aiDrafted", c.aiDrafted());
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.getTotal());
        out.put("changes", rows);
        return ToolResult.ok(out, "共 " + page.getTotal() + " 张变更单"
                + (page.getTotal() > rows.size() ? "，返回前 " + rows.size() + " 张" : "") + "。");
    }
}
