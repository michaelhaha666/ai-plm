package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.DocService;
import com.aiplm.plm.core.service.DocService.DocDetailVO;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/** 单份文档详情：当前版本 / 状态 / 版本历史 / 关联物料。走 {@link DocService#detail} */
@Component
public class GetDocTool implements AiTool {

    private final DocService docService;
    private final ToolSupport support;

    public GetDocTool(DocService docService, ToolSupport support) {
        this.docService = docService;
        this.support = support;
    }

    @Override
    public String name() {
        return "get_doc";
    }

    @Override
    public String description() {
        return "按完整文档编号（如 D000001）查看一份文档：当前版本与状态、检出人、每个小版本的文件与说明、关联了哪些物料"
                + "（含'物料已升版、绑定仍指旧版'的标记）。只知道名称时先用 search_docs。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(Map.entry("docNumber", prop("string", "完整文档编号，如 D000001"))), List.of("docNumber"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.DOC;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String no = str(args, "docNumber");
        Long id = support.findDocId(no);
        if (id == null) {
            return ToolResult.error("未找到该文档：" + no + "（编号需完整精确匹配；不确定时先用 search_docs）");
        }
        DocDetailVO d = docService.detail(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("docNumber", d.header().docNumber());
        out.put("name", d.header().name());
        out.put("type", d.header().typeName());
        out.put("version", d.header().version());
        out.put("state", d.header().stateName());
        out.put("checkedOutBy", d.header().checkedOutByName());
        out.put("description", d.description());
        out.put("iterations", d.iterations().stream().map(i -> Map.of(
                "version", String.valueOf(i.version()),
                "fileName", String.valueOf(i.fileName()),
                "remark", i.remark() == null ? "" : i.remark(),
                "by", String.valueOf(i.createdByName()))).toList());
        out.put("linkedParts", d.links().stream().map(l -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("partNumber", l.partNumber());
            m.put("partName", l.partName());
            m.put("linkedRevision", l.linkedPartRevision());
            m.put("partLatestRevision", l.partLatestRevision());
            m.put("partRevisedSinceLink", l.partRevised());
            m.put("linkType", l.linkType());
            return m;
        }).toList());
        out.put("nextStates", d.transitions().stream().map(t -> t.toStateName()).toList());
        return ToolResult.ok(out, "文档 " + d.header().docNumber() + "「" + d.header().name() + "」，"
                + d.header().version() + "，" + d.header().stateName() + "，关联物料 " + d.links().size() + " 个。");
    }
}
