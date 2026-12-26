package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.dto.AffectedItemVO;
import com.aiplm.plm.core.dto.ChangeActionLogVO;
import com.aiplm.plm.core.dto.ChangeDetailVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 单张变更单详情：表头 / 影响项 / 审批与执行过程。走 {@link ChangeService#detail}。
 *
 * <p>影响项的编码按对象类别放进 {@code partNumber} 或 {@code docNumber} 字段 —— 引用校验只认这类字段名，
 * 放在笼统的 targetCode 里，模型答对了也会被当成"不在计算结果里"拦掉（同类问题见 where_used 的 pendingParents）。
 */
@Component
public class GetChangeTool implements AiTool {

    private static final int MAX_TIMELINE = 30;

    private final ChangeService changeService;
    private final ToolSupport support;

    public GetChangeTool(ChangeService changeService, ToolSupport support) {
        this.changeService = changeService;
        this.support = support;
    }

    @Override
    public String name() {
        return "get_change";
    }

    @Override
    public String description() {
        return "按完整单号查看一张变更申请 / 变更单：标题、状态、原因、影响了哪些物料与文档（处置方式、是否已执行）、"
                + "关联的 ECR / ECO、审批与执行过程（最近 30 步）。只知道标题片段时先用 search_changes。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(Map.entry("changeNo", prop("string", "完整单号"))), List.of("changeNo"));
    }

    @Override
    public String aclTarget() {
        return AclTargets.CHANGE;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String no = str(args, "changeNo");
        Long id = support.findChangeId(no);
        if (id == null) {
            return ToolResult.error("未找到该变更单：" + no + "（单号需完整精确匹配；不确定时先用 search_changes）");
        }
        ChangeDetailVO d = changeService.detail(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("changeNo", d.header().changeNo());
        out.put("name", d.header().name());
        out.put("changeType", d.header().changeType());
        out.put("state", d.header().stateCode());
        out.put("priority", d.header().priority());
        out.put("category", d.header().category());
        out.put("description", d.header().description());
        out.put("author", d.header().authorName());
        out.put("aiDrafted", d.header().aiDrafted());
        out.put("sourceEcrs", d.sourceEcrNos() == null ? List.of()
                : d.sourceEcrNos().stream().map(n -> Map.of("changeNo", n)).toList());
        out.put("generatedEco", d.generatedEcoNo() == null ? null : Map.of("changeNo", d.generatedEcoNo()));
        out.put("affected", d.affected() == null ? List.of() : d.affected().stream().map(GetChangeTool::affected).toList());
        out.put("warnings", d.warnings());
        List<ChangeActionLogVO> tl = d.timeline() == null ? List.of() : d.timeline();
        out.put("timeline", tl.subList(Math.max(0, tl.size() - MAX_TIMELINE), tl.size()).stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("action", t.action());
            m.put("from", t.fromState());
            m.put("to", t.toState());
            m.put("by", t.operatorName());
            m.put("at", t.operatedAt() == null ? null : t.operatedAt().toString());
            m.put("detail", t.detail());
            return m;
        }).toList());
        int affectedCount = d.affected() == null ? 0 : d.affected().size();
        return ToolResult.ok(out, d.header().changeType() + " " + d.header().changeNo() + "「" + d.header().name()
                + "」，状态 " + d.header().stateCode() + "，影响项 " + affectedCount + " 个。");
    }

    /**
     * One affected item. Documents and parts use different code fields so that citations can be told
     * apart.
     */
    private static Map<String, Object> affected(AffectedItemVO a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("targetType", a.targetType());
        if (a.targetType() != null && a.targetType().startsWith("DOC")) {
            m.put("docNumber", a.targetCode());
        } else {
            m.put("partNumber", a.targetCode());
        }
        m.put("name", a.targetName());
        m.put("revision", a.targetRevision());
        m.put("impactType", a.impactType());
        m.put("reason", a.impactReason());
        m.put("execState", a.execState());
        m.put("released", a.released());
        m.put("change", a.oldLabel() == null ? null : a.oldLabel() + " → " + a.newLabel());
        m.put("newPartNumber", a.newNumber());
        return m;
    }
}
