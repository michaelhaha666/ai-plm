package com.aiplm.plm.core.imports;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import com.aiplm.plm.core.enums.LifecycleState;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 导入模板的<b>解析后形态</b>：把 {@code sys_import_template} 的五个 JSON 列
 * 一次性解析成 Java 结构，供导入服务消费。
 *
 * <p><b>为什么单独一个类而不是在服务里逐段 readTree</b>：
 * 模板 JSON 是导入功能的"配置面"，解析失败必须发生在<b>加载时</b>并给出
 * "哪个模板的哪一段坏了"，而不是散落在校验循环中间突然炸一个 NPE。
 * 解析集中在这里，坏 JSON 只有一种报错路径。
 *
 * <p>五个 JSON 段的分工（与表注释一致）：
 * <ul>
 *   <li>{@code columns_json}：列字母 → 字段名 + required + 精确发号等列级标注</li>
 *   <li>{@code rules_json}：R-xx 规则（when / assert / error 模板）——真正的校验面</li>
 *   <li>{@code key_fields_json}：业务主键字段（判重、找父件用）</li>
 *   <li>{@code dict_bind_json}：字段 → 字典类型（Excel 里写"零件"还是"PART"都能解析）</li>
 *   <li>{@code defaults_json}：落库参数（typeCode / viewCode / ibaMap / refMap）</li>
 * </ul>
 */
public final class ImportTemplate {

    /** 一列的映射定义 */
    public record Column(String col, String field, String label,
                         boolean required, String rule, boolean autoNumberWhenEmpty) {
    }

    /** 一条 R-xx 规则。when 里出现的键就是种子模板实际用到的那些，不做通用谓词语言 */
    public record Rule(String code, String desc,
                       String whenField, Integer whenRowNo,
                       String clsPrefix, String notPrefix,
                       String partCategory,
                       String scope,          // SAME_PARENT / HIERARCHY；null = 行内规则
                       String assertExpr, String errorTemplate) {
    }

    public final String tplCode;
    public final String bizType;
    public final int headerRow;
    public final int dataStartRow;
    public final int sheetIndex;
    public final List<Column> columns;
    public final List<Rule> rules;
    public final List<String> keyFields;
    /** 字段 → 字典类型；Excel 值按 code 或 label 双向解析 */
    public final Map<String, String> dictBind;
    /** 字段 → IBA 编码（落库时归一化写入） */
    public final Map<String, String> ibaMap;
    /** 字段 → 引用域声明（落库时挂 sys_object_ref） */
    public final Map<String, RefBinding> refMap;
    public final String typeCode;
    public final String viewCode;
    public final boolean createMissingParts;
    public final boolean buildBom;
    /**
     * 导入<b>新建</b>的物料落在哪个生命周期状态（默认 {@code INWORK}）。
     *
     * <p>★ 这一项存在的理由是一道闸门：E29 起「父件必须是已发布版本才能建 BOM 结构」
     * （20022，UC-BOM-01 AC-1）。而批量导入的父件是提交时当场新建的 —— 默认 INWORK，
     * 于是导入必然撞上 20022，UC-MD-06 AC-4（"单个事务内完成结构 + 行 + 新物料创建"）
     * 就不可能成立。
     *
     * <p>客户拍板（2026-10-23）：**模板给状态项，默认 INWORK**，不改闸门、也不批量静默发布。
     * 于是"导入进来的件是什么状态"这件事由客户在模板里显式声明 ——
     * 他们导入的本来就是已在用的 BOM（来自旧系统 / ERP），那就填 RELEASED；
     * 要是这批件还要走设计评审，就留空（INWORK），先导入物料、BOM 之后再由人建。
     */
    public final String partStateOnCreate;

    /** 引用位绑定：processRoute 列的值挂到哪个域 */
    public record RefBinding(String domain, String refType, String capability) {
    }

    private ImportTemplate(String tplCode, String bizType, int headerRow, int dataStartRow,
                           int sheetIndex, List<Column> columns, List<Rule> rules,
                           List<String> keyFields, Map<String, String> dictBind,
                           Map<String, String> ibaMap, Map<String, RefBinding> refMap,
                           String typeCode, String viewCode,
                           boolean createMissingParts, boolean buildBom,
                           String partStateOnCreate) {
        this.tplCode = tplCode;
        this.bizType = bizType;
        this.headerRow = headerRow;
        this.dataStartRow = dataStartRow;
        this.sheetIndex = sheetIndex;
        this.columns = columns;
        this.rules = rules;
        this.keyFields = keyFields;
        this.dictBind = dictBind;
        this.ibaMap = ibaMap;
        this.refMap = refMap;
        this.typeCode = typeCode;
        this.viewCode = viewCode;
        this.createMissingParts = createMissingParts;
        this.buildBom = buildBom;
        this.partStateOnCreate = partStateOnCreate;
    }

    /** 同一模板、换表头行 / 数据起始行的副本（AI 起草导入模板时，样例文件的表头未必在模板配置的那一行） */
    public ImportTemplate withRows(int newHeaderRow, int newDataStartRow) {
        return new ImportTemplate(tplCode, bizType, newHeaderRow, newDataStartRow, sheetIndex, columns, rules,
                keyFields, dictBind, ibaMap, refMap, typeCode, viewCode, createMissingParts, buildBom,
                partStateOnCreate);
    }

    /** 列字母 → 字段名（喂给 ExcelReader 的就是它） */
    public Map<String, String> colToField() {
        Map<String, String> m = new LinkedHashMap<>();
        for (Column c : columns) {
            m.put(c.col(), c.field());
        }
        return m;
    }

    /** 字段名 → 列字母（报错时要告诉用户"哪一列"） */
    public Map<String, String> fieldToCol() {
        Map<String, String> m = new LinkedHashMap<>();
        for (Column c : columns) {
            m.put(c.field(), c.col());
        }
        return m;
    }

    public Column columnOf(String field) {
        for (Column c : columns) {
            if (c.field().equals(field)) {
                return c;
            }
        }
        return null;
    }

    /**
     * 「分类码不以某前缀开头」条件。
     *
     * <p>种子模板里同一个条件被写成了两个名字：R-22 用 {@code notPrefix}、R-23 用 {@code notClsPrefix}。
     * 两个都认。
     *
     * <p>为什么不去 DB 里统一成一个名字：V1_9 是**已应用**的迁移，
     * 改其中任何一个字符都会让 Flyway 校验和失配、下次启动直接拒绝迁移。
     * 更根本的是，模板 JSON 是客户/顾问可改的数据 ——
     * 引擎应当容忍同义拼写，而不是要求写规则的人记住引擎内部用哪个名字。
     *
     * <p>丢了这个条件的后果特别隐蔽：R-23 会退化成"所有行单位都必须是 PCS"，
     * 只把单位=千克的行打红，条数看着还挺合理，很难怀疑到"条件没生效"。
     */
    private static String notPrefixOf(JsonNode when) {
        String a = text(when, "notPrefix");
        return a != null ? a : text(when, "notClsPrefix");
    }

    /**
     * Parses the JSON columns of a template row. A malformed template fails here, before any file is
     * read.
     */
    public static ImportTemplate parse(com.aiplm.plm.core.domain.SysImportTemplate t, ObjectMapper om) {
        try {
            List<Column> cols = new ArrayList<>();
            for (JsonNode n : om.readTree(t.getColumnsJson())) {
                cols.add(new Column(
                        reqText(n, "col"), reqText(n, "field"),
                        text(n, "label"),
                        n.path("required").asInt(0) == 1,
                        text(n, "rule"),
                        n.path("autoNumberWhenEmpty").asBoolean(false)));
            }

            List<Rule> rules = new ArrayList<>();
            for (JsonNode n : om.readTree(t.getRulesJson())) {
                JsonNode when = n.path("when");
                rules.add(new Rule(
                        reqText(n, "code"), text(n, "desc"),
                        text(when, "field"),
                        when.hasNonNull("rowNo") ? when.get("rowNo").asInt() : null,
                        text(when, "clsPrefix"), notPrefixOf(when),
                        text(when, "partCategory"),
                        text(when, "scope"),
                        reqText(n, "assert"), reqText(n, "error")));
            }

            List<String> keys = new ArrayList<>();
            for (JsonNode n : om.readTree(t.getKeyFieldsJson())) {
                keys.add(n.asText());
            }

            Map<String, String> dictBind = new LinkedHashMap<>();
            JsonNode db = om.readTree(t.getDictBindJson());
            db.fieldNames().forEachRemaining(f -> dictBind.put(f, db.get(f).asText()));

            Map<String, String> ibaMap = new LinkedHashMap<>();
            Map<String, RefBinding> refMap = new LinkedHashMap<>();
            String typeCode = "MECHANICAL_PART";
            String viewCode = "DESIGN";
            boolean createMissing = true;
            boolean buildBom = true;
            String partStateOnCreate = LifecycleState.INWORK;
            if (t.getDefaultsJson() != null && !t.getDefaultsJson().isBlank()) {
                JsonNode d = om.readTree(t.getDefaultsJson());
                typeCode = text(d, "typeCode") != null ? text(d, "typeCode") : typeCode;
                viewCode = text(d, "viewCode") != null ? text(d, "viewCode") : viewCode;
                createMissing = d.path("createMissingParts").asBoolean(true);
                buildBom = d.path("buildBom").asBoolean(true);
                String ps = text(d, "partStateOnCreate");
                if (ps != null && !ps.isBlank()) {
                    // 大小写都收：模板是客户/顾问手写的数据，写 "released" 就报错太苛刻
                    partStateOnCreate = ps.trim().toUpperCase();
                }
                JsonNode im = d.path("ibaMap");
                im.fieldNames().forEachRemaining(f -> ibaMap.put(f, im.get(f).asText()));
                JsonNode rm = d.path("refMap");
                rm.fieldNames().forEachRemaining(f -> {
                    JsonNode b = rm.get(f);
                    refMap.put(f, new RefBinding(
                            text(b, "domain"), text(b, "refType"), text(b, "capability")));
                });
            }

            // keyFields 去重保序（同字段写两遍会让判重键重复计数）
            Set<String> ks = new LinkedHashSet<>(keys);
            return new ImportTemplate(t.getTplCode(), t.getBizType(), t.getHeaderRow(),
                    t.getDataStartRow(), t.getSheetIndex(), cols, rules,
                    new ArrayList<>(ks), dictBind, ibaMap, refMap,
                    typeCode, viewCode, createMissing, buildBom, partStateOnCreate);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            // 模板 JSON 坏 = 配置事故，必须点名到模板，不能让用户看到一串 Jackson 报错
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND,
                    "导入模板 " + t.getTplCode() + " 的 JSON 配置无法解析：" + e.getMessage());
        }
    }

    private static String reqText(JsonNode n, String field) {
        String v = text(n, field);
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("模板缺必填键：" + field);
        }
        return v;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
}
