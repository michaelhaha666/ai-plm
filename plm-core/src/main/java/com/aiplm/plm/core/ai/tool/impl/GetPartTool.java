package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.PartService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/** 单个物料详情（表头 + 当前大版本 + 最新属性）。走 {@link PartService#detail} */
@Component
public class GetPartTool implements AiTool {

    private final PartService partService;
    private final ToolSupport support;

    public GetPartTool(PartService partService, ToolSupport support) {
        this.partService = partService;
        this.support = support;
    }

    @Override
    public String name() {
        return "get_part";
    }

    @Override
    public String description() {
        return "按完整物料编码查看一个物料的详情：名称、类型、当前版本与生命周期状态、属性值（材质等）。"
                + "已知完整编码时用它；只知道名称或编码片段时先用 search_parts。"
                + "编码不存在时返回错误信息而不是空结果——此时不要臆测编码，回到 search_parts。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(Map.entry("partNumber", prop("string", "完整物料编码，如 DEMO-1000"))),
                List.of("partNumber"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.PART;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String pn = str(args, "partNumber");
        Part part = support.findPart(pn);
        if (part == null) {
            return ToolResult.error(notFound(pn));
        }
        PartDetailVO d = partService.detail(part.getId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partNumber", d.header().partNumber());
        out.put("name", d.header().name());
        out.put("type", d.header().typeName());
        out.put("version", d.header().currentVersion());
        out.put("lifecycleState", d.header().lifecycleState());
        out.put("checkedOut", d.header().checkedOut());
        out.put("unit", d.header().unit());
        out.put("sourceType", d.header().sourceType());
        out.put("revisionReason", d.currentRevision() == null ? null : d.currentRevision().getRevisionReason());
        out.put("attributes", d.currentAttributes());
        return ToolResult.ok(out, "物料 " + d.header().partNumber() + "「" + d.header().name() + "」，当前版本 "
                + d.header().currentVersion() + "，状态 " + d.header().lifecycleState() + "。");
    }
}
