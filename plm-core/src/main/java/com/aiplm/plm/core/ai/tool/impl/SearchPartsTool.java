package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.PartService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/** 物料检索。走 {@link PartService#page}（ACL 可见性下推在那里，见 MEMORY「读侧下推只在 PART 列表」） */
@Component
public class SearchPartsTool implements AiTool {

    private static final int MAX_LIMIT = 20;

    private final PartService partService;

    public SearchPartsTool(PartService partService) {
        this.partService = partService;
    }

    @Override
    public String name() {
        return "search_parts";
    }

    @Override
    public String description() {
        return "按关键词检索物料（零件/部件/总成），关键词同时匹配物料编码与名称（包含匹配）。"
                + "用户只说了名称、编码片段、或想'找一找有哪些'时用它；返回先给总数，再给前若干条。"
                + "已知完整编码、想看某一个物料的详情时改用 get_part。"
                + "按材质等属性精确筛选时传 ibaCode + ibaValue（属性编码不确定时先用 list_dict 探查）。"
                + "关键词宜短（如'减速机'而不是'帮我找一下减速机总成'）。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("keyword", prop("string", "匹配编码、名称或图号（含生产图号）的关键词，可为空")),
                Map.entry("ibaCode", prop("string", "按属性筛选时的属性编码，如 MATERIAL")),
                Map.entry("ibaValue", prop("string", "属性值（精确匹配），与 ibaCode 成对使用")),
                Map.entry("limit", prop("integer", "返回条数，默认 10，最大 20"))
        ), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.PART;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String keyword = str(args, "keyword");
        String ibaCode = str(args, "ibaCode");
        String ibaValue = str(args, "ibaValue");
        if ((ibaCode == null) != (ibaValue == null)) {
            return ToolResult.error("ibaCode 与 ibaValue 必须成对给出");
        }
        int limit = intArg(args, "limit", 10, 1, MAX_LIMIT);
        PageResult<PartVO> page = partService.page(1, limit, keyword, null, ibaCode, ibaValue);

        List<Map<String, Object>> items = page.getRecords().stream().map(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("partNumber", p.partNumber());
            m.put("name", p.name());
            m.put("type", p.typeName());
            m.put("version", p.currentVersion());
            m.put("lifecycleState", p.lifecycleState());
            m.put("unit", p.unit());
            m.put("sourceType", p.sourceType());
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        // 计数用 int：全局 JacksonConfig 把装箱 Long 一律序列化成字符串（防雪花 ID 丢精度，坑 1/11），
        // 计数若放 Long 会变成 "13"，模型与程序都得多猜一步
        out.put("total", Math.toIntExact(page.getTotal()));
        out.put("returned", items.size());
        out.put("items", items);

        String text = page.getTotal() == 0
                ? "没有匹配的物料（总数 0）。可以换更短的关键词，或改用编码片段。"
                : "共 " + page.getTotal() + " 条匹配，返回前 " + items.size() + " 条。";
        return ToolResult.ok(out, text);
    }
}
