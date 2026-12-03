package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.BomDiffService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 同一物料两个大版本之间的 BOM 差异。走 {@link BomDiffService#diffRevisions}。
 *
 * <p>差异<b>由代码算</b>，模型只负责读和讲（AI-D4）：模型给出的增删改项必须出自本工具的结果。
 */
@Component
public class DiffBomRevisionsTool implements AiTool {

    private final ToolSupport support;
    private final BomDiffService diffService;

    public DiffBomRevisionsTool(ToolSupport support, BomDiffService diffService) {
        this.support = support;
        this.diffService = diffService;
    }

    @Override
    public String name() {
        return "diff_bom_revisions";
    }

    @Override
    public String description() {
        return "比较同一个父件两个大版本（如 A 与 B）之间的 BOM 差异：新增、删除、数量或属性变化的行。"
                + "用户问'B 版比 A 版改了什么 / 两版 BOM 有什么区别'时用它。"
                + "版本号不确定时先用 get_part 看当前版本。差异由系统计算，转述时不要增减条目。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(
                Map.entry("partNumber", prop("string", "父件完整编码")),
                Map.entry("fromRevision", prop("string", "旧大版本号，如 A")),
                Map.entry("toRevision", prop("string", "新大版本号，如 B")),
                Map.entry("viewCode", prop("string", "BOM 视图，默认 DESIGN"))
        ), List.of("partNumber", "fromRevision", "toRevision"));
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
        String view = str(args, "viewCode") == null ? PlmLookupService.NATIVE_VIEW : str(args, "viewCode").toUpperCase();
        BomDiffVO d = diffService.diffRevisions(part.getId(), str(args, "fromRevision"), str(args, "toRevision"), view);
        // ★ 摘要里必须带上第四类（替代变更）：AI 是照这段摘要讲给审阅人听的，
        // 少说这一类，等于告诉用户"这次改版没动替代料"，而实际可能换了
        return ToolResult.ok(d, pn + " " + d.fromLabel() + " → " + d.toLabel() + "：新增 " + d.addedCount()
                + " 行、删除 " + d.removedCount() + " 行、变化 " + d.changedCount()
                + " 处、替代变更 " + d.substituteCount() + " 处。");
    }
}
