package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.WhereUsedResultVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.BomClosureService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 反查被引用（where-used）。走 {@link BomClosureService#whereUsed}。
 *
 * <p>结果原样透传 {@code pendingStructures} 与 {@code notes}：闭包只在<b>发布时</b>重建，
 * "有人用但没发布"与"真没人用"是两种不同的"没有"（MEMORY · BOM 语义）——
 * 这两个字段丢了，模型就会把前者说成后者。
 */
@Component
public class WhereUsedTool implements AiTool {

    private static final int MAX_LIMIT = 200;

    private final ToolSupport support;
    private final BomClosureService closureService;

    public WhereUsedTool(ToolSupport support, BomClosureService closureService) {
        this.support = support;
        this.closureService = closureService;
    }

    @Override
    public String name() {
        return "where_used";
    }

    @Override
    public String description() {
        return "反查一个物料被哪些上级产品/总成用到（含间接引用、层级路径）。"
                + "用户问'X 用在哪 / 改 X 会影响哪些产品 / 哪些产品含 X'时用它。"
                + "注意：只统计已发布的 BOM；结果里的 pendingParents 是'直接引用了它、但 BOM 尚未发布'的父件，"
                + "notes 解释了为什么可能查不到——回答时必须如实转述，不能把'未发布'说成'没人用'。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("partNumber", prop("string", "被反查物料的完整编码")),
                Map.entry("limit", prop("integer", "最多返回的引用条数，默认 50，最大 200"))
        ), List.of("partNumber"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.BOM;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String pn = str(args, "partNumber");
        Part part = support.findPart(pn);
        if (part == null) {
            return ToolResult.error(notFound(pn));
        }
        WhereUsedResultVO r = closureService.whereUsed(part.getId(), intArg(args, "limit", 50, 1, MAX_LIMIT));
        int total = r.total() == null ? 0 : r.total();
        int pending = r.pendingStructures() == null ? 0 : r.pendingStructures().size();
        String text = total > 0
                ? pn + " 被 " + total + " 处引用（直接上级 " + r.directParentCount() + " 个）"
                        + (Boolean.TRUE.equals(r.truncated()) ? "，结果已截断" : "") + "。"
                        + (pending > 0 ? "另有 " + pending + " 个未发布结构直接引用了它（见 pendingParents），回答时一并列出并注明未发布。" : "")
                : (pending > 0
                        ? pn + " 在已发布 BOM 中没有引用，但有 " + pending + " 个未发布结构引用了它（见 pendingParents）。"
                        : pn + " 在已发布 BOM 中没有任何引用。");
        return ToolResult.ok(r, text);
    }
}
