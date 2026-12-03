package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.draft.DraftService.DraftVO;
import com.aiplm.plm.core.ai.draft.PartAttrFillAction;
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
 * 起草类工具：为检出中的物料<b>起草</b>属性填充（{@code PART_ATTR_FILL}，L2）。
 *
 * <p>调用它<b>不会改任何业务数据</b>，只产出一份待人确认的草稿（{@link DraftService}）。
 * 工具描述里把这一点写给模型看 —— 否则模型会告诉用户"已经帮你改好了"。
 *
 * <p>可见性：需要 PART 域 UPDATE。只读用户的 tools/list 里没有它（够不到就不告诉模型）。
 */
@Component
public class DraftPartAttributesTool implements AiTool {

    private final DraftService draftService;

    /** @Lazy：DraftService 依赖 AutonomyService 等，避免与工具注册表的初始化顺序互相牵扯 */
    public DraftPartAttributesTool(@Lazy DraftService draftService) {
        this.draftService = draftService;
    }

    @Override
    public String name() {
        return "draft_part_attributes";
    }

    @Override
    public String description() {
        return "为一个【已检出】的物料起草属性填充（如材质、规格、重量）。调用后只生成一份待用户确认的草稿，"
                + "不会直接修改数据——回答用户时必须说'已起草，等待确认'，不能说'已修改'。"
                + "values 的键必须是该物料类型已定义的属性编码（先用 get_part 查看当前属性与编码），"
                + "只填原文里有明确依据的属性；没有依据的不要猜。物料未检出时会返回错误。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        Map<String, Object> values = prop("object", "要填充的属性：{属性编码: 值}，只放有依据的项");
        values.put("additionalProperties", Map.of("type", "string"));
        return schema(props(
                Map.entry("partNumber", prop("string", "完整物料编码")),
                Map.entry("values", values)
        ), List.of("partNumber", "values"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.PART;
    }

    @Override
    public long requiredPerm() {
        return PermBits.UPDATE;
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
        DraftVO d = draftService.draft(PartAttrFillAction.OP_CODE, args,
                new DraftService.DraftContext(
                        ctx == null ? null : ctx.aiSessionId(),
                        ctx == null ? null : ctx.modelRef(),
                        ctx == null ? null : ctx.promptVersion(),
                        ctx == null ? null : ctx.sourceText(),
                        ctx == null ? null : ctx.apiKeyId()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("draftId", String.valueOf(d.id()));
        out.put("status", d.status());
        out.put("partNumber", d.targetName());
        out.put("summary", d.summary());
        out.put("preview", d.preview());
        if (DraftService.STATUS_EXECUTED.equals(d.status())) {
            // L3：已经执行了 —— 再对用户说"等待确认"就是在撒谎
            return ToolResult.ok(out, "已直接执行（自治级别 L3，编号 " + d.id() + "）：" + d.summary()
                    + "。属性已经写入；用户可在审阅队列一键撤销" + (Boolean.TRUE.equals(d.sampled()) ? "，本次已被抽中人工复核" : "") + "。");
        }
        return ToolResult.ok(out, "已起草草稿（编号 " + d.id() + "）：" + d.summary()
                + "。草稿等待用户确认后才会生效，目前数据未改变。");
    }
}
