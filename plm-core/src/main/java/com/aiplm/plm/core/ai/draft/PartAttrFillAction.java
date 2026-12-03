package com.aiplm.plm.core.ai.draft;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.tool.impl.ToolSupport;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.IbaValueVO;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.dto.TypeFieldVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.PartService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 草稿态物料属性填充（{@code PART_ATTR_FILL}，docs/21 §3.4 "AI 抽取属性并预填"）。
 *
 * <p>参数：{@code {"partNumber": "...", "values": {"MATERIAL": "Q345B", ...}}}。
 *
 * <p>边界：
 * <ul>
 *   <li>只填<b>检出中的工作副本</b>。已发布 / 未检出的版本不能改 —— 这条由
 *       {@link PartService#updateAttributes} 强制（且只能由检出人本人改），这里只是起草时提前拦下，
 *       免得人确认时才发现做不了；</li>
 *   <li>属性编码必须是该物料类型定义过的字段，否则起草即拒绝（模型编的字段名不能进草稿）；</li>
 *   <li>值的类型与约束由 {@link PartService#updateAttributes} 校验 —— 不在这里另写一套（AI-D2）。</li>
 * </ul>
 *
 * <p>撤销语义（L3 的前提，V1_30 起交付）：执行前快照 = 被改字段的旧值；撤销 = 用旧值再调一次 updateAttributes。
 * 级别被管理员调到 L3 后，AI 直接执行、按抽检比例进复核队列，人可一键撤销（执行后被人改过则拒绝撤销）。
 */
@Component
public class PartAttrFillAction implements DraftAction {

    public static final String OP_CODE = "PART_ATTR_FILL";

    private final ToolSupport support;
    private final PartService partService;
    private final ObjectMapper objectMapper;

    public PartAttrFillAction(ToolSupport support, PartService partService, ObjectMapper objectMapper) {
        this.support = support;
        this.partService = partService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String opCode() {
        return OP_CODE;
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
    public Prepared prepare(JsonNode payload, String sourceText) {
        String pn = ToolSupport.str(payload, "partNumber");
        Part part = support.findPart(pn);
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, ToolSupport.notFound(pn));
        }
        PartDetailVO d = partService.detail(part.getId());
        if (!Boolean.TRUE.equals(d.header().checkedOut())) {
            throw BizException.of(ErrorCode.PART_NOT_CHECKED_OUT, "物料 " + pn
                    + " 未检出：AI 只能为检出中的工作副本填充属性（先检出，再让 AI 填；已发布版本须走变更单）");
        }
        JsonNode values = payload.path("values");
        if (!values.isObject() || values.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "values 必须是非空对象：{属性编码: 值}");
        }

        Map<String, TypeFieldVO> fields = new LinkedHashMap<>();
        for (TypeFieldVO f : d.fields()) {
            fields.put(f.ibaCode(), f);
        }
        Map<String, String> current = new LinkedHashMap<>();
        for (IbaValueVO v : d.currentAttributes()) {
            current.put(v.ibaCode(), v.value() == null ? "" : String.valueOf(v.value()));
        }

        List<String> unknown = new ArrayList<>();
        Map<String, String> before = new TreeMap<>();
        List<Map<String, Object>> changes = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> it = values.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String code = e.getKey();
            TypeFieldVO f = fields.get(code);
            if (f == null) {
                unknown.add(code);
                continue;
            }
            String oldV = current.getOrDefault(code, "");
            String newV = e.getValue().isNull() ? "" : e.getValue().asText();
            before.put(code, oldV);
            if (oldV.equals(newV)) {
                continue;
            }
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("ibaCode", code);
            c.put("name", f.name());
            c.put("oldValue", oldV);
            c.put("newValue", newV);
            // 出处标注：提议值能否在原文里找到。找不到不拦（"45号钢"→"45#" 这类规范化很常见），
            // 但确认卡片会把它标出来，让人重点看这几格
            c.put("inSource", sourceText == null ? null : appearsIn(newV, sourceText));
            changes.add(c);
        }
        if (!unknown.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "物料 " + pn + " 的类型没有这些属性：" + unknown
                    + "；可填的属性编码：" + fields.keySet());
        }
        if (changes.isEmpty()) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "提议的值与当前值完全相同，无需起草");
        }
        // 必填前置：与 IbaValueService 同一规则（本次提供 或 库里已有值 都算满足）。
        // 不在起草时拦，就会产出一份"永远确认不了"的草稿 —— 人点确认才看到 20014，白审一遍
        List<String> missingRequired = new ArrayList<>();
        for (TypeFieldVO f : d.fields()) {
            if (!f.required()) {
                continue;
            }
            boolean stored = !current.getOrDefault(f.ibaCode(), "").isEmpty();
            JsonNode v = values.get(f.ibaCode());
            boolean provided = v != null && !v.isNull() && !v.asText().isBlank();
            if (!stored && !provided) {
                missingRequired.add(f.ibaCode() + "（" + f.name() + "）");
            }
        }
        if (!missingRequired.isEmpty()) {
            throw BizException.of(ErrorCode.IBA_REQUIRED_MISSING, "物料 " + pn + " 的必填属性 " + missingRequired
                    + " 尚无值，本次草稿也未包含 —— 这样的草稿确认时必被拒。请从原文中一并抽取；原文没有就提示用户先人工补齐");
        }
        // 版本号进快照：检入 / 再检出后即使属性值碰巧相同，也是另一个工作副本了
        before.put("_version", String.valueOf(d.header().currentVersion()));

        String names = changes.stream().map(c -> String.valueOf(c.get("name"))).reduce((a, b) -> a + "、" + b).orElse("");
        return new Prepared(part.getId(), pn,
                "为 " + pn + "「" + part.getName() + "」填充 " + changes.size() + " 个属性：" + names,
                before, Map.of("changes", changes));
    }

    @Override
    public Map<String, Object> apply(JsonNode payload) {
        Part part = support.findPart(ToolSupport.str(payload, "partNumber"));
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料已不存在");
        }
        // ★ updateAttributes 是"全量替换"语义（前端表单只提交有值的字段，没提交 = 清空）。
        //   只传 AI 提议的那几个键，会把其它已有属性（含必填）全部删掉。
        //   所以执行时以"确认这一刻的现值"为底，叠上提议值，整组提交。
        Map<String, Object> merged = new LinkedHashMap<>();
        for (IbaValueVO v : partService.detail(part.getId()).currentAttributes()) {
            if (v.value() != null && !(v.value() instanceof String s && s.isBlank())) {
                merged.put(v.ibaCode(), v.value());
            }
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> proposed = objectMapper.convertValue(payload.path("values"), Map.class);
        merged.putAll(proposed);
        partService.updateAttributes(part.getId(), merged);
        return Map.of("partNumber", part.getPartNumber(), "updatedAttributes", proposed.size());
    }

    // ------------------------------------------------------------------ L3（V1_30）

    @Override
    public boolean undoable() {
        return true;
    }

    /**
     * 被提议的那几个属性的现值 + 工作副本版本号。
     * 只看被提议的键：AI 没碰过的属性别人改了，与撤销无关，不该挡住撤销。
     */
    @Override
    public Map<String, String> snapshot(JsonNode payload) {
        Part part = support.findPart(ToolSupport.str(payload, "partNumber"));
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料已不存在");
        }
        PartDetailVO d = partService.detail(part.getId());
        Map<String, String> current = new LinkedHashMap<>();
        for (IbaValueVO v : d.currentAttributes()) {
            current.put(v.ibaCode(), v.value() == null ? "" : String.valueOf(v.value()));
        }
        Map<String, String> out = new TreeMap<>();
        payload.path("values").fieldNames().forEachRemaining(code -> out.put(code, current.getOrDefault(code, "")));
        out.put("_version", String.valueOf(d.header().currentVersion()));
        return out;
    }

    /**
     * 撤销 = 以现值为底，把被提议的那几个键恢复成执行前的值（执行前为空 = 删掉这个键），整组提交。
     * 与 {@link #apply} 同一个全量替换语义，同样必须整组提交，否则会把别的属性清空。
     */
    @Override
    public void undo(JsonNode payload, Map<String, String> before) {
        Part part = support.findPart(ToolSupport.str(payload, "partNumber"));
        if (part == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料已不存在");
        }
        Map<String, Object> merged = new LinkedHashMap<>();
        for (IbaValueVO v : partService.detail(part.getId()).currentAttributes()) {
            if (v.value() != null && !(v.value() instanceof String s && s.isBlank())) {
                merged.put(v.ibaCode(), v.value());
            }
        }
        before.forEach((code, oldV) -> {
            if (code.startsWith("_")) {
                return;
            }
            if (oldV == null || oldV.isEmpty()) {
                merged.remove(code);
            } else {
                merged.put(code, oldV);
            }
        });
        partService.updateAttributes(part.getId(), merged);
    }

    /** 忽略大小写与空白的包含判断 */
    static boolean appearsIn(String value, String source) {
        String v = value.replaceAll("\\s+", "").toLowerCase();
        String s = source.replaceAll("\\s+", "").toLowerCase();
        return !v.isEmpty() && s.contains(v);
    }
}
