package com.aiplm.plm.core.ai.draft;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.importmap.AiImportMapService;
import com.aiplm.plm.core.imports.ExcelReader;
import com.aiplm.plm.core.imports.ImportTemplate;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.BomImportService;
import com.aiplm.plm.core.service.VaultFileService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * {@code BOM_IMPORT_MAPPING} 的执行体：<b>用一份「列 → 字段」映射跑一次导入校验</b>。
 *
 * <p>为什么确认后不直接落库：导入一旦提交就会建物料、挂 BOM，是真正的写；
 * 而"AI 把两列认反了"这种错误，在<b>校验报告</b>里是"第 3 行物料名称为空"，
 * 在<b>已提交的数据</b>里是两万个零件的名称字段错位。所以 L2 这一级的产物是
 * 一个 {@code READY/FAILED} 的导入任务 —— 人看着校验报告再决定提不提交
 * （{@code docs/21} §3.6：L2 = 人确认后才落库）。
 *
 * <p>映射会写进 {@code sys_import_job.col_mapping_json}：提交是第二次请求，
 * 那时若退回模板默认映射，"预览全绿、提交必填全空"会是最难查的一类 bug。
 *
 * <p>{@code before} 里放的是<b>模板列定义的指纹</b>：草稿等人期间模板被改了
 * （列顺序调整、字段改名），映射的依据就不成立了 —— 判 STALE 而不是照旧执行。
 */
@Component
public class ImportMapAction implements DraftAction {

    public static final String OP_CODE = AiImportMapService.OP_CODE;

    private final BomImportService importService;
    private final VaultFileService vaultFileService;
    private final ObjectMapper objectMapper;

    public ImportMapAction(BomImportService importService, VaultFileService vaultFileService,
                           ObjectMapper objectMapper) {
        this.importService = importService;
        this.vaultFileService = vaultFileService;
        this.objectMapper = objectMapper;
    }

    @Override
    public String opCode() {
        return OP_CODE;
    }

    @Override
    public String aclTarget() {
        return AclTargets.BOM;
    }

    @Override
    public long requiredPerm() {
        return PermBits.CREATE;
    }

    @Override
    public Prepared prepare(JsonNode payload, String sourceText) {
        String tplCode = str(payload, "tplCode");
        long fileId = payload.path("fileId").asLong(0L);
        if (fileId <= 0) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "fileId 缺失：映射是照着某个具体文件做的");
        }
        ImportTemplate tpl = importService.templateOf(tplCode);
        vaultFileService.require(fileId);

        Map<String, String> mapping = readMapping(payload, tpl);

        // 执行前快照：模板列定义（映射的依据）+ 文件（映射的对象）
        Map<String, String> before = new TreeMap<>();
        before.put("tplColumnsHash", sha256(new TreeMap<>(tpl.colToField()).toString()));
        before.put("fileId", String.valueOf(fileId));
        before.put("mapping", new TreeMap<>(mapping).toString());

        byte[] xlsx = vaultFileService.read(fileId);
        Map<String, String> headers = ExcelReader.readHeaderRow(xlsx, tpl.sheetIndex, tpl.headerRow);

        List<Map<String, Object>> cols = new ArrayList<>();
        int aiCols = 0;
        for (ImportTemplate.Column c : tpl.columns) {
            String field = mapping.getOrDefault(c.col().toUpperCase(Locale.ROOT), c.field());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("col", c.col());
            m.put("header", headers.getOrDefault(c.col().toUpperCase(Locale.ROOT), ""));
            m.put("field", field);
            m.put("fieldLabel", c.label());
            m.put("required", c.required());
            m.put("changed", !c.field().equals(field));
            if (!c.field().equals(field)) {
                aiCols++;
            }
            cols.add(m);
        }

        String fileName = payload.path("fileName").asText("");
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("fileName", fileName);
        preview.put("tplCode", tplCode);
        preview.put("columns", cols);
        preview.put("note", "确认后按这份映射跑一次导入校验（不直接落库），生成任务号后再自行提交");

        return new Prepared(null, fileName.isBlank() ? tplCode : tplCode + " / " + fileName,
                "用映射后的列定义校验导入：共 " + tpl.columns.size() + " 列，其中 " + aiCols + " 列与模板默认不同",
                before, preview);
    }

    @Override
    public Map<String, Object> apply(JsonNode payload) {
        String tplCode = str(payload, "tplCode");
        long fileId = payload.path("fileId").asLong(0L);
        boolean autoNumber = payload.path("autoNumber").asBoolean(false);
        ImportTemplate tpl = importService.templateOf(tplCode);
        Map<String, String> mapping = readMapping(payload, tpl);

        var vo = importService.preview(tplCode, vaultFileService.read(fileId), autoNumber, mapping);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobNo", vo.jobNo());
        out.put("state", vo.state());
        out.put("totalRows", vo.totalRows());
        out.put("okRows", vo.okRows());
        out.put("errorRows", vo.errorRows());
        out.put("tplCode", tplCode);
        if (vo.errors() != null && !vo.errors().isEmpty()) {
            List<String> head = new ArrayList<>();
            for (int i = 0; i < Math.min(5, vo.errors().size()); i++) {
                var e = vo.errors().get(i);
                head.add("第 " + e.rowNo() + " 行 " + e.colKey() + "：" + e.message());
            }
            out.put("errorsSample", head);
            out.put("hint", "校验未通过，业务表未做任何写入；修正文件或调整映射后重新起草");
        } else {
            out.put("hint", "校验通过，可提交任务 " + vo.jobNo());
        }
        return out;
    }

    // ------------------------------------------------------------------

    /** 读映射并逐个校验字段合法性 —— 人改过的参数同样要过这一道，不能因为"是人改的"就放行 */
    private Map<String, String> readMapping(JsonNode payload, ImportTemplate tpl) {
        JsonNode mapping = payload.path("mapping");
        if (!mapping.isObject() || mapping.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "mapping 必须是非空对象：{列字母: 字段名}");
        }
        Map<String, String> allowed = new LinkedHashMap<>();
        for (ImportTemplate.Column c : tpl.columns) {
            allowed.put(c.field(), c.label());
        }
        Map<String, String> out = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();
        Iterator<Map.Entry<String, JsonNode>> it = mapping.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String v = e.getValue().isNull() ? "" : e.getValue().asText().trim();
            if (v.isEmpty() || AiImportMapService.FIELD_UNUSED.equalsIgnoreCase(v)) {
                continue;
            }
            if (!allowed.containsKey(v)) {
                unknown.add(e.getKey() + "→" + v);
                continue;
            }
            out.put(e.getKey().toUpperCase(Locale.ROOT), v);
        }
        if (!unknown.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID,
                    "映射里有模板 " + tpl.tplCode + " 不存在的字段：" + unknown + "；可选字段：" + allowed.keySet());
        }
        if (out.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "映射后没有任何一列可用");
        }
        return out;
    }

    private static String str(JsonNode n, String k) {
        String s = n.path(k).asText("").trim();
        if (s.isEmpty()) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, k + " 必填");
        }
        return s;
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest(s.getBytes(StandardCharsets.UTF_8))) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "计算快照哈希失败：" + e.getMessage());
        }
    }
}
