package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.domain.BomStructure;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.mapper.BomStructureMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 总量概览（docs/03 §3"先给总量再给细节"）。
 *
 * <p>只出<b>计数</b>，不出任何对象明细 —— 所以直接用 Mapper 计数而不绕领域服务；
 * 鉴权仍由注册表按 PART 域 READ 判（无 READ 的人连总数也看不到）。
 */
@Component
public class OverviewTool implements AiTool {

    private final PartMapper partMapper;
    private final BomStructureMapper structureMapper;

    public OverviewTool(PartMapper partMapper, BomStructureMapper structureMapper) {
        this.partMapper = partMapper;
        this.structureMapper = structureMapper;
    }

    @Override
    public String name() {
        return "get_overview";
    }

    @Override
    public String description() {
        return "给出库内总量概览：物料总数、BOM 结构总数及按视图、按状态（INWORK 设计中 / RELEASED 已发布）的分布。"
                + "用户问'一共有多少 / 整体情况 / 有多少已发布'这类总量问题时用它；"
                + "要具体对象时改用 search_parts 或 get_bom。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return ToolSupport.schema(new LinkedHashMap<>(), List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.PART;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        long tenantId = TenantContext.get();
        Long parts = partMapper.selectCount(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, tenantId).eq(Part::getDeletedAt, 0L));
        // 计数一律转 int：装箱 Long 会被全局 JacksonConfig 序列化成字符串（见 SearchPartsTool）
        List<Map<String, Object>> byState = structureMapper.selectMaps(Wrappers.<BomStructure>query()
                        .select("view_code AS view", "state_code AS state", "COUNT(*) AS cnt")
                        .eq("tenant_id", tenantId).eq("deleted_at", 0L)
                        .groupBy("view_code", "state_code")
                        .orderByAsc("view_code", "state_code"))
                .stream().map(m -> {
                    Map<String, Object> r = new LinkedHashMap<>(m);
                    r.put("cnt", ((Number) m.get("cnt")).intValue());
                    return r;
                }).toList();
        int structures = byState.stream().mapToInt(m -> (Integer) m.get("cnt")).sum();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partTotal", parts == null ? 0 : parts.intValue());
        out.put("bomStructureTotal", structures);
        out.put("bomStructuresByViewAndState", byState);
        return ToolResult.ok(out, "物料共 " + parts + " 个；BOM 结构共 " + structures + " 棵。");
    }
}
