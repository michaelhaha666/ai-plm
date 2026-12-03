package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.ToolResult;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.mapper.MdDictMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.MdDictService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.aiplm.plm.core.ai.tool.impl.ToolSupport.*;

/**
 * 字典探查（docs/07 UC-AI-01"先探字典再搜索"）：模型拿不准取值时先问字典，而不是猜一个值去搜。
 *
 * <p>不带 dictType 时返回<b>有哪些字典</b>；带了返回该字典的编码与显示名。
 * 字典走 {@link MdDictService}，类型清单只是去重计数，直接用 Mapper。
 */
@Component
public class ListDictTool implements AiTool {

    private final MdDictService dictService;
    private final MdDictMapper dictMapper;

    public ListDictTool(MdDictService dictService, MdDictMapper dictMapper) {
        this.dictService = dictService;
        this.dictMapper = dictMapper;
    }

    @Override
    public String name() {
        return "list_dict";
    }

    @Override
    public String description() {
        return "查询数据字典：不传 dictType 时列出有哪些字典类型；传了则列出该字典的全部取值（编码 + 显示名）。"
                + "当用户用中文说了某个状态、来源、单位、密级等，而你需要它在系统里的编码才能检索时，先用它查，不要猜编码。";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return schema(props(Map.entry("dictType", prop("string", "字典类型编码，如 PART_SOURCE_TYPE；为空则列出全部类型"))),
                List.of());
    }

    @Override
    public String aclTarget() {
        return AclTargets.MD;
    }

    @Override
    public ToolResult execute(JsonNode args) {
        String type = str(args, "dictType");
        if (type == null) {
            List<String> types = dictMapper.selectObjs(Wrappers.<MdDict>query()
                            .select("DISTINCT dict_type")
                            .eq("tenant_id", TenantContext.get()).eq("deleted_at", 0L)
                            .orderByAsc("dict_type"))
                    .stream().filter(Objects::nonNull).map(String::valueOf).toList();
            return ToolResult.ok(Map.of("dictTypes", types), "共 " + types.size() + " 类字典。");
        }
        List<Map<String, Object>> items = dictService.listByType(type).stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", d.getDictCode());
            m.put("label", d.getDictLabel());
            return m;
        }).toList();
        if (items.isEmpty()) {
            return ToolResult.error("字典类型 " + type + " 不存在或没有取值（不传 dictType 可列出全部类型）");
        }
        return ToolResult.ok(Map.of("dictType", type, "items", items), type + " 共 " + items.size() + " 个取值。");
    }
}
