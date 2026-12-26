package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 某物料的 BOM（向下展开）。走 {@link BomTreeService#tree}。
 *
 * <p>输出拍平成"带 depth 的行"而不是嵌套树：模型读扁平列表比读深层嵌套 JSON 稳得多，
 * 且 depth + path 已足够还原层级。
 */
@Component
public class GetBomTool implements AiTool {

    private static final int MAX_DEPTH = 5;

    private final ToolSupport support;
    private final PlmLookupService lookup;
    private final BomStructureService structureService;
    private final BomTreeService treeService;

    public GetBomTool(ToolSupport support, PlmLookupService lookup,
                      BomStructureService structureService, BomTreeService treeService) {
        this.support = support;
        this.lookup = lookup;
        this.structureService = structureService;
        this.treeService = treeService;
    }

    @Override
    public String name() {
        return "get_bom";
    }

    @Override
    public String description() {
        return "查看某个父件的 BOM（物料清单，向下展开）：它由哪些子件组成、各用多少。"
                + "用户问'X 由什么组成 / X 的 BOM / X 下面有哪些零件'时用它。"
                + "反方向（'X 被哪些产品用到'）用 where_used，不要用它。需要完整父件编码。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("partNumber", prop("string", "父件的完整物料编码")),
                Map.entry("viewCode", prop("string", "BOM 视图：DESIGN(设计，默认) / MANUFACTURE / PURCHASE / SERVICE")),
                Map.entry("maxDepth", prop("integer", "展开层数，默认 3，最大 5"))
        ), List.of("partNumber"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.BOM;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String pn = str(args, "partNumber");
        String view = str(args, "viewCode") == null ? PlmLookupService.NATIVE_VIEW : str(args, "viewCode").toUpperCase();
        int depth = intArg(args, "maxDepth", 3, 1, MAX_DEPTH);

        Part part = support.findPart(pn);
        if (part == null) {
            return ToolResult.error(notFound(pn));
        }
        PartRevision rev = lookup.currentRevisionOrNull(part.getId(), view);
        BomStructure st = rev == null ? null : structureService.find(rev.getId(), view);
        if (st == null) {
            return ToolResult.error("物料 " + pn + " 在 " + view + " 视图下没有 BOM（它可能是末级零件，或该视图尚未建结构）");
        }
        BomTreeNodeVO root = treeService.tree(st.getId(), depth, null);
        List<Map<String, Object>> lines = new ArrayList<>();
        flatten(root.getChildren(), lines);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("parentPartNumber", pn);
        out.put("parentName", part.getName());
        out.put("view", view);
        out.put("structureState", st.getStateCode());
        out.put("lineCount", lines.size());
        out.put("lines", lines);
        return ToolResult.ok(out, pn + " 的 " + view + " BOM（状态 " + st.getStateCode() + "），展开 "
                + depth + " 层共 " + lines.size() + " 行。depth=1 为直接子件。");
    }

    /** Flattens the tree depth-first; {@code depth} keeps the hierarchy. */
    private static void flatten(List<BomTreeNodeVO> nodes, List<Map<String, Object>> out) {
        if (nodes == null) {
            return;
        }
        for (BomTreeNodeVO n : nodes) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("depth", n.getDepth());
            m.put("lineNumber", n.getLineNumber());
            m.put("partNumber", n.getPartNumber());
            m.put("partName", n.getPartName());
            m.put("quantity", n.getQuantity());
            m.put("unit", n.getUnit());
            m.put("revision", n.getResolvedRevision());
            out.add(m);
            flatten(n.getChildren(), out);
        }
    }
}
