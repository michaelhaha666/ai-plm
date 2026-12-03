package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.draft.DraftService.DraftVO;
import com.aiplm.plm.core.ai.draft.EcrDraftAction;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AuditService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 起草类工具：<b>起草变更申请（ECR）</b>（{@code ECR_DRAFT}，L2，UC-AI-03）。
 *
 * <p>调用它只产出一份待人确认的草稿 —— 不建 ECR、不占编号（AC-1：返回确认卡片而非直接写入）。
 * 可见性：需要 CHANGE 域 CREATE；够不到的用户 tools/list 里没有它（UC-AI-02 的裁剪同样适用）。
 */
@Component
public class DraftEcrTool implements AiTool {

    private final DraftService draftService;

    public DraftEcrTool(@Lazy DraftService draftService) {
        this.draftService = draftService;
    }

    @Override
    public String name() {
        return "draft_ecr";
    }

    @Override
    public String description() {
        return "根据用户描述的问题起草一份变更申请（ECR）。调用后只生成一份待用户确认的草稿，不会直接建单——"
                + "回答用户时必须说'已起草，等待确认'。category 取 DESIGN/PROCESS/MATERIAL/SUPPLIER，"
                + "priority 取 LOW/MEDIUM/HIGH/URGENT（可用 list_dict 查 CHANGE_CATEGORY / CHANGE_PRIORITY 核对）。"
                + "affected 里的物料编码必须真实存在（先用 search_parts / get_part 查），找不到依据就不要列影响项；"
                + "impactType 取 REVISE/OBSOLETE/RENUMBER/REDLINE/NO_CHANGE，拿不准就用 REVISE。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> affectedItem = schema(props(
                Map.entry("partNumber", prop("string", "受影响物料的完整编码")),
                Map.entry("impactType", prop("string", "处置策略：REVISE / OBSOLETE / RENUMBER / REDLINE / NO_CHANGE")),
                Map.entry("reason", prop("string", "为什么受影响（引用原文）"))
        ), List.of("partNumber"));
        Map<String, Object> affected = prop("array", "受影响的物料（只列原文或查询结果里有依据的）");
        affected.put("items", affectedItem);
        Map<String, Object> issueIds = prop("array", "关联的问题单 id（用户给了才填）");
        issueIds.put("items", Map.of("type", "string"));
        return schema(props(
                Map.entry("name", prop("string", "一句话说清要改什么")),
                Map.entry("description", prop("string", "问题现象、原因、建议的改法（照原文概括）")),
                Map.entry("category", prop("string", "DESIGN / PROCESS / MATERIAL / SUPPLIER")),
                Map.entry("priority", prop("string", "LOW / MEDIUM / HIGH / URGENT")),
                Map.entry("issueIds", issueIds),
                Map.entry("affected", affected)
        ), List.of("name"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.CHANGE;
    }

    @Override
    public long requiredPerm() {
        return PermBits.CREATE;
    }

    @Override
    public String aiMode() {
        return AuditService.AI_MODE_DRAFT;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        return execute(args, null);
    }

    @Override
    public ToolResult execute(JsonNode args, AiToolRegistry.CallContext ctx) {
        DraftVO d = draftService.draft(EcrDraftAction.OP_CODE, args,
                new DraftService.DraftContext(
                        ctx == null ? null : ctx.aiSessionId(),
                        ctx == null ? null : ctx.modelRef(),
                        ctx == null ? null : ctx.promptVersion(),
                        ctx == null ? null : ctx.sourceText(),
                        // Key 必须往下传：起草这条审计要回答"是用哪把 Key 起的草"
                        ctx == null ? null : ctx.apiKeyId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("draftId", String.valueOf(d.id()));
        out.put("status", d.status());
        out.put("summary", d.summary());
        out.put("preview", d.preview());
        return ToolResult.ok(out, "已起草变更申请草稿（编号 " + d.id() + "）：" + d.summary()
                + "。草稿等待用户确认后才会建单，目前没有创建任何 ECR。");
    }
}
