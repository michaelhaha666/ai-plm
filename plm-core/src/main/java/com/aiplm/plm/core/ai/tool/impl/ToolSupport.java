package com.aiplm.plm.core.ai.tool.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具共用的小件：按编码定位物料、读参数、拼 JSON Schema。
 *
 * <p>"按编码定位"是工具层唯一一处直接查业务表的地方：模型手里只有编码（它看不到雪花 ID），
 * 而领域服务的入口都收 ID。这里只把编码换成 ID，<b>不返回任何数据</b>——
 * 真正的数据仍由领域服务（带 ACL）给出。
 */
@Component
public class ToolSupport {

    private final PartMapper partMapper;
    private final DocMapper docMapper;
    private final ChangeItemMapper changeMapper;

    public ToolSupport(PartMapper partMapper, DocMapper docMapper, ChangeItemMapper changeMapper) {
        this.partMapper = partMapper;
        this.docMapper = docMapper;
        this.changeMapper = changeMapper;
    }

    /** 文档编号精确匹配 → id；找不到 null。同 {@link #findPart}：只换 ID，数据仍由 DocService 给 */
    public Long findDocId(String docNumber) {
        if (docNumber == null || docNumber.isBlank()) {
            return null;
        }
        Doc d = docMapper.selectOne(Wrappers.<Doc>lambdaQuery()
                .eq(Doc::getTenantId, TenantContext.get())
                .eq(Doc::getDocNumber, docNumber.trim())
                .eq(Doc::getDeletedAt, 0L)
                .last("LIMIT 1"));
        return d == null ? null : d.getId();
    }

    /** 变更单号（ECR / ECO）精确匹配 → id；找不到 null */
    public Long findChangeId(String changeNo) {
        if (changeNo == null || changeNo.isBlank()) {
            return null;
        }
        ChangeItem c = changeMapper.selectOne(Wrappers.<ChangeItem>lambdaQuery()
                .eq(ChangeItem::getTenantId, TenantContext.get())
                .eq(ChangeItem::getChangeNo, changeNo.trim())
                .eq(ChangeItem::getDeletedAt, 0L)
                .last("LIMIT 1"));
        return c == null ? null : c.getId();
    }

    /** 完整编码精确匹配（大小写按库排序规则）；找不到返回 null */
    public Part findPart(String partNumber) {
        if (partNumber == null || partNumber.isBlank()) {
            return null;
        }
        return partMapper.selectOne(Wrappers.<Part>lambdaQuery()
                .eq(Part::getTenantId, TenantContext.get())
                .eq(Part::getPartNumber, partNumber.trim())
                .eq(Part::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }

    public static String notFound(String partNumber) {
        return "未找到该物料：" + partNumber + "（编码需完整精确匹配；不确定完整编码时先用 search_parts 检索）";
    }

    public static String str(JsonNode args, String field) {
        JsonNode v = args.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText().trim();
    }

    public static int intArg(JsonNode args, String field, int dft, int min, int max) {
        JsonNode v = args.get(field);
        int n = v == null || v.isNull() ? dft : v.asInt(dft);
        return Math.max(min, Math.min(max, n));
    }

    // ---------------- JSON Schema ----------------

    public static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        s.put("required", required);
        s.put("additionalProperties", false);
        return s;
    }

    public static Map<String, Object> prop(String type, String description) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", type);
        p.put("description", description);
        return p;
    }

    /** 保持声明顺序的 properties（tools/list 输出稳定，坑同 UC-AI-01 AC-6） */
    @SafeVarargs
    public static Map<String, Object> props(Map.Entry<String, Object>... entries) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : entries) {
            m.put(e.getKey(), e.getValue());
        }
        return m;
    }
}
