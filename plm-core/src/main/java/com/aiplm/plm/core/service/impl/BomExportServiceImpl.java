package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysImportTemplate;
import com.aiplm.plm.core.dto.BomTreeNodeVO;
import com.aiplm.plm.core.imports.ImportTemplate;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.SysImportTemplateMapper;
import com.aiplm.plm.core.service.BomExportService;
import com.aiplm.plm.core.service.BomSnapshotService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.MdDictService;
import com.aiplm.plm.core.domain.MdDict;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exports a BOM to Excel in the column layout of an import template, so that it can be imported
 * again.
 */
@Service
public class BomExportServiceImpl implements BomExportService {

    private static final String DEFAULT_TPL = "DESIGN_BOM_STD";

    private final BomStructureService structureService;
    private final BomSnapshotService snapshotService;
    private final SysImportTemplateMapper templateMapper;
    private final MdDictService dictService;
    private final ObjectMapper objectMapper;

    public BomExportServiceImpl(BomStructureService structureService,
                                BomSnapshotService snapshotService,
                                SysImportTemplateMapper templateMapper,
                                MdDictService mdDictService,
                                ObjectMapper objectMapper) {
        this.structureService = structureService;
        this.snapshotService = snapshotService;
        this.templateMapper = templateMapper;
        this.dictService = mdDictService;
        this.objectMapper = objectMapper;
    }

    @Override
    public byte[] exportStructure(Long structureId, String tplCode) {
        long tenantId = TenantContext.get();
        structureService.require(structureId);

        // 读树走统一入口 readTree：已发布的走快照（快、且不受编辑态影响），
        // 草稿走活树。导出方不需要关心这个区别
        BomTreeNodeVO tree = snapshotService.readTree(structureId, 40, null);

        ImportTemplate tpl = loadTemplate(tplCode == null ? DEFAULT_TPL : tplCode, tenantId);

        // 字典反查：code → label。导出给人看，用中文标签；
        // 但为了"改完能导回去"，label 必须是导入侧能解析回 code 的那一个
        Map<String, Map<String, String>> dictLabels = loadDictLabels(tpl);

        // 根件信息（第 2 行 root 行用）
        var structure = structureService.get(structureId);

        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            Sheet sheet = wb.createSheet("BOM");
            CellStyle headerStyle = wb.createCellStyle();
            headerStyle.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Font bold = wb.createFont();
            bold.setBold(true);
            headerStyle.setFont(bold);

            // ---- 表头（headerRow 固定按模板，通常第 1 行） ----
            Row header = sheet.createRow(tpl.headerRow - 1);
            Map<String, Integer> colIndex = new LinkedHashMap<>();
            for (ImportTemplate.Column c : tpl.columns) {
                int idx = ImportTemplateCol(c.col());
                colIndex.put(c.field(), idx);
                Cell cell = header.createCell(idx);
                cell.setCellValue(c.label() == null ? c.field() : c.label());
                cell.setCellStyle(headerStyle);
                sheet.setColumnWidth(idx, 14 * 256);
            }

            // ---- 数据行 ----
            int rowIdx = tpl.dataStartRow - 1;

            // 根件行：parentCode/parentRevision = root（与导入模板 R-20 对齐）
            List<Map<String, Object>> rows = new ArrayList<>();
            Map<String, Object> rootRow = new LinkedHashMap<>();
            rootRow.put("__level", 1);
            rootRow.put("clsCode", "");
            rootRow.put("partNumber", structure.parentPartNumber());
            rootRow.put("partRevision", revOf(dictLabels, structure.parentRevision()));
            rootRow.put("parentCode", "root");
            rootRow.put("parentRevision", "root");
            rootRow.put("seqNo", "");
            rootRow.put("levelNo", "1");
            rootRow.put("name", structure.parentPartName());
            rootRow.put("partCategory", labelOf(dictLabels, "PART_CATEGORY", "PRODUCT"));
            rootRow.put("partSourceType", labelOf(dictLabels, "PART_SOURCE_TYPE", "MAKE"));
            rootRow.put("unit", labelOf(dictLabels, "MD_UNIT", "PCS"));
            rootRow.put("unitGroup", "UNIT_GROUP_QTY");
            rows.add(rootRow);

            flatten(tree, 1, dictLabels, rows);

            for (Map<String, Object> r : rows) {
                Row xr = sheet.createRow(rowIdx++);
                for (ImportTemplate.Column c : tpl.columns) {
                    Integer idx = colIndex.get(c.field());
                    if (idx == null) {
                        continue;
                    }
                    Object v = r.get(c.field());
                    Cell cell = xr.createCell(idx);
                    if (v == null) {
                        cell.setBlank();
                    } else if (v instanceof BigDecimal bd) {
                        cell.setCellValue(bd.doubleValue());
                    } else {
                        // 全部按文本写：14 位编码写成数值会被 Excel 显示成科学计数法，
                        // 用户一保存就变 1.23E+13，再导回来直接判错
                        cell.setCellType(org.apache.poi.ss.usermodel.CellType.STRING);
                        cell.setCellValue(String.valueOf(v));
                    }
                }
            }

            wb.write(out);
            return out.toByteArray();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.of(ErrorCode.BOM_EXPORT_FAILED,
                    "BOM 导出失败：" + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }

    /** 深度优先拉平成行；parentCode 记父件编码（导入侧按它重建层级） */
    private void flatten(BomTreeNodeVO node, int parentLevel,
                         Map<String, Map<String, String>> dictLabels,
                         List<Map<String, Object>> rows) {
        if (node.getChildren() == null) {
            return;
        }
        for (BomTreeNodeVO child : node.getChildren()) {
            int level = parentLevel + 1;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("__level", level);
            r.put("partNumber", child.getPartNumber());
            r.put("partRevision", revOf(dictLabels, child.getResolvedRevision() != null
                    ? child.getResolvedRevision() : child.getChildRevision()));
            r.put("parentCode", node.getPartNumber());
            r.put("parentRevision", revOf(dictLabels, node.getResolvedRevision() != null
                    ? node.getResolvedRevision() : node.getChildRevision()));
            r.put("seqNo", child.getLineNumber());
            r.put("levelNo", String.valueOf(level));
            r.put("name", child.getPartName());
            r.put("partCategory", labelOf(dictLabels, "PART_CATEGORY", child.getPartCategory()));
            r.put("partSourceType", labelOf(dictLabels, "PART_SOURCE_TYPE", child.getSourceType()));
            r.put("nodeQty", child.getQuantity());
            r.put("unit", labelOf(dictLabels, "MD_UNIT", child.getUnit()));
            r.put("unitGroup", "UNIT_GROUP_QTY");
            r.put("remark", child.getRemark());
            rows.add(r);
            flatten(child, level, dictLabels, rows);
        }
    }

    /** PLM 版本 → 导入模板使用的版本；映射缺失时原样输出字母 */
    @SuppressWarnings("unchecked")
    private String revOf(Map<String, Map<String, String>> dictLabels, String letter) {
        if (letter == null) {
            return null;
        }
        Map<String, String> back = dictLabels.getOrDefault("__revBack", Map.of());
        return back.getOrDefault(letter, letter);
    }

    private String labelOf(Map<String, Map<String, String>> dictLabels, String type, String code) {
        if (code == null) {
            return null;
        }
        return dictLabels.getOrDefault(type, Map.of()).getOrDefault(code, code);
    }

    /** Loads code-to-label maps for all dictionary columns once, so that rows need no further queries. */
    private Map<String, Map<String, String>> loadDictLabels(ImportTemplate tpl) {
        Map<String, Map<String, String>> out = new HashMap<>();
        List<String> want = new ArrayList<>(tpl.dictBind.values());
        want.add("PART_CATEGORY");
        want.add("PART_SOURCE_TYPE");
        want.add("MD_UNIT");
        want.add("REVISION_SET");
        Map<String, List<MdDict>> loaded = dictService.listByTypes(want);
        Map<String, String> revBack = new HashMap<>();
        for (Map.Entry<String, List<MdDict>> e : loaded.entrySet()) {
            Map<String, String> m = new HashMap<>();
            for (MdDict d : e.getValue()) {
                m.put(d.getDictCode(), d.getDictLabel());
                if ("REVISION_SET".equals(e.getKey()) && d.getExtJson() != null) {
                    // 导出版本按已配置的字典映射，与导入模板对齐；
                    // 映射来自 ext_json.plmRevision，方向与导入相反（A→10）
                    try {
                        String letter = objectMapper.readTree(d.getExtJson())
                                .path("plmRevision").asText(null);
                        if (letter != null) {
                            revBack.put(letter, d.getDictCode());
                        }
                    } catch (Exception ignore) {
                        // ext_json 坏了退回字母本身，导出不因此失败
                    }
                }
            }
            out.put(e.getKey(), m);
        }
        out.put("__revBack", revBack);
        return out;
    }

    private ImportTemplate loadTemplate(String tplCode, long tenantId) {
        SysImportTemplate t = templateMapper.selectOne(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, tenantId)
                .eq(SysImportTemplate::getDeletedAt, 0L)
                .eq(SysImportTemplate::getTplCode, tplCode)
                .last("LIMIT 1"));
        if (t == null) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND, "导出引用的模板不存在：" + tplCode);
        }
        return ImportTemplate.parse(t, objectMapper);
    }

    private static int ImportTemplateCol(String letter) {
        String s = letter.trim().toUpperCase();
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            n = n * 26 + (s.charAt(i) - 'A' + 1);
        }
        return n - 1;
    }
}
