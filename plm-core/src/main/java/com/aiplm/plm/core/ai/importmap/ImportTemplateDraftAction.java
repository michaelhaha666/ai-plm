package com.aiplm.plm.core.ai.importmap;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.draft.DraftAction;
import com.aiplm.plm.core.domain.SysImportTemplate;
import com.aiplm.plm.core.imports.ExcelReader;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ImportTemplateService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 导入模板起草（L2，{@code IMPORT_TEMPLATE_DRAFT}）的执行体：以基础模板为底，只换列字母与表头行。
 *
 * <p>新模板的每个字段沿用基础模板该字段的完整定义（规则码、必填、自动编号……），只把 {@code col} 换成样例里的列。
 * 样例里没有对应列的字段分三种：
 * <ul>
 *   <li><b>必填</b>：拒绝（建出来一导入就全报"不能为空"）；</li>
 *   <li><b>被规则 / 主键 / 字典绑定引用</b>：保留，放到样例最后一列之后的<b>空列</b>（读出来恒为空，
 *       按基础模板对空值的约定处理，如物料编码为空即自动编号）—— 删掉它会让引用它的规则失效，
 *       模板服务本身也会拒绝（2026-10-21 验收 I2 实测：规则 R-03 引用 partNumber）；</li>
 *   <li>其余：去掉。</li>
 * </ul>
 * 校验规则、主键、字典绑定、默认值整份沿用；建成后走模板服务的同一套解析校验（建不出就整体回滚）。
 */
@Component
public class ImportTemplateDraftAction implements DraftAction {

    public static final String OP_CODE = "IMPORT_TEMPLATE_DRAFT";

    private final ImportTemplateService templateService;
    private final ObjectMapper objectMapper;

    public ImportTemplateDraftAction(ImportTemplateService templateService, ObjectMapper objectMapper) {
        this.templateService = templateService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String opCode() {
        return OP_CODE;
    }

    @Override
    public String aclTarget() {
        return AclTargets.MD;
    }

    @Override
    public long requiredPerm() {
        return PermBits.CREATE;
    }

    /** 一个字段在新模板里的落位 */
    private record Slot(String field, String col, String header, String how, JsonNode baseDef) {
    }

    private record Plan(SysImportTemplate base, List<Slot> slots, List<String> dropped) {
    }

    @Override
    public Prepared prepare(JsonNode payload, String sourceText) {
        Plan plan = plan(payload);
        String newCode = payload.path("newTplCode").asText("").trim();
        if (newCode.isEmpty() || templateService.list().stream().anyMatch(t -> newCode.equals(t.getTplCode()))) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "新模板编码为空或已存在：" + newCode);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        int spare = 0;
        for (Slot s : plan.slots()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("列", s.col());
            m.put("样例表头", s.header() == null ? "（样例里没有，空列）" : s.header());
            m.put("字段", s.field() + "（" + s.baseDef().path("label").asText(s.field()) + "）");
            m.put("必填", required(s.baseDef()) ? "是" : "");
            m.put("原模板列", s.baseDef().path("col").asText(""));
            m.put("来源", s.how());
            rows.add(m);
            if ("SPARE".equals(s.how())) {
                spare++;
            }
        }
        SysImportTemplate base = plan.base();
        List<String> lines = new ArrayList<>();
        lines.add("以基础模板 " + base.getTplCode() + "「" + base.getName() + "」为底新建模板 " + newCode
                + "「" + payload.path("name").asText() + "」");
        lines.add("表头在第 " + payload.path("headerRow").asInt() + " 行，数据从第 " + payload.path("dataStartRow").asInt()
                + " 行起；按样例映射 " + (plan.slots().size() - spare) + " 列");
        if (spare > 0) {
            lines.add(spare + " 个字段样例里没有、但被校验规则 / 主键 / 字典绑定引用，放在样例之外的空列（读出来为空，按基础模板的空值约定处理）");
        }
        lines.add("校验规则、主键、字典绑定、默认值沿用基础模板"
                + (plan.dropped().isEmpty() ? "" : "；样例里没有、因此去掉的字段：" + String.join("、", plan.dropped())));
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("lines", lines);
        preview.put("table", Map.of("columns", List.of("列", "样例表头", "字段", "必填", "原模板列", "来源"), "rows", rows));
        Map<String, String> before = new TreeMap<>();
        before.put("base:" + base.getTplCode(), String.valueOf(base.getVersionNo()));
        before.put("new:" + newCode, "absent");
        return new Prepared(null, newCode, String.join("；", lines), before, preview);
    }

    @Override
    public Map<String, Object> apply(JsonNode payload) {
        Plan plan = plan(payload);
        SysImportTemplate base = plan.base();
        ArrayNode cols = objectMapper.createArrayNode();
        for (Slot s : plan.slots()) {
            ObjectNode n = s.baseDef().deepCopy();
            n.put("col", s.col());
            cols.add(n);
        }
        SysImportTemplate t = new SysImportTemplate();
        t.setTplCode(payload.path("newTplCode").asText().trim());
        t.setName(payload.path("name").asText().trim());
        t.setBizType(base.getBizType());
        t.setFileKind(base.getFileKind());
        t.setHeaderRow(payload.path("headerRow").asInt());
        t.setDataStartRow(payload.path("dataStartRow").asInt());
        t.setSheetIndex(base.getSheetIndex());
        t.setColumnsJson(cols.toString());
        t.setRulesJson(base.getRulesJson());
        t.setKeyFieldsJson(base.getKeyFieldsJson());
        t.setDictBindJson(base.getDictBindJson());
        t.setDefaultsJson(base.getDefaultsJson());
        t.setEnabled(true);
        t.setDescription("AI 起草（样例文件 " + payload.path("fileName").asText("") + "，基础模板 " + base.getTplCode() + "）");
        SysImportTemplate created = templateService.create(t);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("templateId", String.valueOf(created.getId()));
        r.put("tplCode", created.getTplCode());
        return r;
    }

    // ------------------------------------------------------------------

    /**
     * Turns the confirmed payload into concrete template columns and re-validates it, because the
     * draft may have been edited or the base template changed since.
     */
    private Plan plan(JsonNode payload) {
        String code = payload.path("baseTplCode").asText("");
        SysImportTemplate base = templateService.list().stream().filter(t -> code.equals(t.getTplCode())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.PARAM_INVALID, "基础模板 " + code + " 不存在"));
        Map<String, JsonNode> baseCols = new LinkedHashMap<>();
        for (JsonNode c : read(base.getColumnsJson())) {
            baseCols.put(c.path("field").asText(), c);
        }
        Set<String> referenced = referencedFields(base);
        List<Slot> slots = new ArrayList<>();
        Set<String> cols = new LinkedHashSet<>();
        Set<String> fields = new LinkedHashSet<>();
        int maxIdx = payload.path("sampleMaxCol").asInt(0);
        for (JsonNode c : payload.path("columns")) {
            String col = c.path("col").asText("").trim().toUpperCase();
            String field = c.path("field").asText("").trim();
            if (!baseCols.containsKey(field)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "字段 " + field + " 不在基础模板 " + base.getTplCode() + " 里");
            }
            if (col.isEmpty() || !cols.add(col) || !fields.add(field)) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "列 " + col + " 或字段 " + field + " 重复");
            }
            maxIdx = Math.max(maxIdx, ExcelReader.colLetterToIndex(col));
            slots.add(new Slot(field, col, c.path("header").asText(null), c.path("source").asText("AI"), baseCols.get(field)));
        }
        List<String> dropped = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : baseCols.entrySet()) {
            if (fields.contains(e.getKey())) {
                continue;
            }
            String label = e.getKey() + "（" + e.getValue().path("label").asText() + "）";
            if (required(e.getValue())) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "必填字段 " + label + " 没有对应列");
            }
            if (referenced.contains(e.getKey())) {
                maxIdx++;
                slots.add(new Slot(e.getKey(), ExcelReader.indexToColLetter(maxIdx), null, "SPARE", e.getValue()));
            } else {
                dropped.add(label);
            }
        }
        return new Plan(base, slots, dropped);
    }

    /** 被校验规则（when.field）、主键、字典绑定引用的字段 */
    private Set<String> referencedFields(SysImportTemplate base) {
        Set<String> out = new LinkedHashSet<>();
        for (JsonNode r : read(base.getRulesJson())) {
            String f = r.path("when").path("field").asText("");
            if (!f.isEmpty()) {
                out.add(f);
            }
        }
        for (JsonNode k : read(base.getKeyFieldsJson())) {
            out.add(k.asText());
        }
        read(base.getDictBindJson()).fieldNames().forEachRemaining(out::add);
        return out;
    }

    private static boolean required(JsonNode def) {
        return def.path("required").asInt(0) == 1 || def.path("required").asBoolean(false);
    }

    private JsonNode read(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createArrayNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "基础模板定义无法解析");
        }
    }
}
