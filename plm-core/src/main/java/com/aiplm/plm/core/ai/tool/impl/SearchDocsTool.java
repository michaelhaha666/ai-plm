package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.DocService;
import com.aiplm.plm.core.service.DocService.DocQuery;
import com.aiplm.plm.core.service.DocService.DocVO;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 检索图文档（编号 / 名称片段 + 状态）。走 {@link DocService#page} —— 可见性、密级过滤都在服务里，AI 绕不过去。
 */
@Component
public class SearchDocsTool implements AiTool {

    private static final int MAX_LIMIT = 50;

    private final DocService docService;

    public SearchDocsTool(DocService docService) {
        this.docService = docService;
    }

    @Override
    public String name() {
        return "search_docs";
    }

    @Override
    public String description() {
        return "按文档编号或名称片段检索图文档（工程图纸、规格书等），可按状态过滤。"
                + "用户问'有没有 XX 的图纸 / 哪些文档在审核中 / D0000xx 是什么'时用它；"
                + "要看某份文档的版本历史与关联物料，拿到编号后再用 get_doc。"
                + "状态码：INWORK 工作中 / UNDER_REVIEW 审核中 / RELEASED 已发布 / ARCHIVED 已归档。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("keyword", prop("string", "文档编号或名称片段；不填 = 不按关键字过滤")),
                Map.entry("stateCode", prop("string", "可选：INWORK / UNDER_REVIEW / RELEASED / ARCHIVED")),
                Map.entry("limit", prop("integer", "最多返回条数，默认 20，最大 50"))
        ), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.DOC;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        int limit = intArg(args, "limit", 20, 1, MAX_LIMIT);
        String state = str(args, "stateCode");
        PageResult<DocVO> page = docService.page(new DocQuery(1, limit, str(args, "keyword"), null, null,
                state == null || state.isBlank() ? null : state.trim().toUpperCase()));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DocVO d : page.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("docNumber", d.docNumber());
            m.put("name", d.name());
            m.put("type", d.typeName());
            m.put("version", d.version());
            m.put("state", d.stateName());
            m.put("checkedOutBy", d.checkedOutByName());
            m.put("folder", d.folderName());
            m.put("fileName", d.fileName());
            rows.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", page.getTotal());
        out.put("docs", rows);
        return ToolResult.ok(out, "共 " + page.getTotal() + " 份文档" + (page.getTotal() > rows.size() ? "，返回前 " + rows.size() + " 份" : "") + "。");
    }
}
