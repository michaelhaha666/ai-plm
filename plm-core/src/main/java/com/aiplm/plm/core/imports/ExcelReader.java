package com.aiplm.plm.core.imports;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Excel 读取：<b>按列字母取值</b>，而不是按 Java 字段的顺序。
 *
 * <p>★ <b>这是用 Apache POI 而不是 EasyExcel 的唯一原因</b>，
 * 也是一条不能让步的设计：
 * "哪一列对应哪个字段"由 {@code sys_import_template.columns_json} 决定
 * （那里写的是 {@code {"col":"A","field":"clsCode"}}），客户可以改。
 * EasyExcel 的注解模型把"列号 → 字段"固定在编译期，
 * 客户改模板就必须改 Java 注解并重新打包 —— 那模板机制就没意义了。
 *
 * <p>另一个必须按列字母取值的原因：客户的表里经常有**合并单元格与空列**
 * （模板里 H 列、P 列就是"待确认"的占位列）。
 * 按顺序数第 8 列，在表头被人插了一列之后就全错位了，而且错位是静默的 ——
 * 数据会以"看起来对、实际串行"的方式导进去。
 *
 * <p>读取时一律用 {@link DataFormatter}：它按 Excel 里<b>显示的样子</b>取文本。
 * 自己判 {@code CellType.NUMERIC} 再转字符串的写法会把 14 位物料编码
 * 变成 {@code 1.234E+13} 或 {@code 1234.0} —— 而物料编码恰恰是 14 位数字，
 * 这个坑几乎每个导入功能都会踩一次。
 */
public final class ExcelReader {

    private static final Logger log = LoggerFactory.getLogger(ExcelReader.class);

    private ExcelReader() {
    }

    /** 一行原始数据：列字母 → 文本值；{@code __rowNo} 存 Excel 里看到的行号（1 基） */
    public static final String ROW_NO_KEY = "__rowNo";

    /**
     * Reads one sheet into rows of column letter to text. Only mapped columns are read, and rows
     * that are completely empty are dropped.
     */
    public static List<Map<String, String>> read(byte[] xlsx, int sheetIndex,
                                                 int headerRow, int dataStartRow,
                                                 Map<String, String> colToField) {
        if (xlsx == null || xlsx.length == 0) {
            throw BizException.of(ErrorCode.IMPORT_FILE_INVALID, "导入文件为空");
        }
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            if (sheetIndex < 0 || sheetIndex >= wb.getNumberOfSheets()) {
                throw BizException.of(ErrorCode.IMPORT_FILE_INVALID,
                        "文件里没有第 " + (sheetIndex + 1) + " 个工作表");
            }
            Sheet sheet = wb.getSheetAt(sheetIndex);
            DataFormatter fmt = new DataFormatter(Locale.CHINA);

            Map<String, Integer> colIndex = new LinkedHashMap<>();
            int maxCol = 0;
            for (Map.Entry<String, String> e : colToField.entrySet()) {
                int idx = colLetterToIndex(e.getKey());
                colIndex.put(e.getKey().toUpperCase(), idx);
                maxCol = Math.max(maxCol, idx);
            }

            // 表头行只用于"确认模板与文件对得上"。不复用表头文本做映射 ——
            // 客户会把表头改得面目全非（加空格、改同义词），拿它做键必然匹配不上，
            // 而匹配不上的表现是"所有行都缺字段"，很难查。
            Row header = sheet.getRow(headerRow - 1);
            List<Map<String, String>> out = new ArrayList<>();
            int last = sheet.getLastRowNum();
            for (int r = dataStartRow - 1; r <= last; r++) {
                Row row = sheet.getRow(r);
                if (row == null || isBlank(row, maxCol, fmt)) {
                    // 整行空 → 跳过。Excel 的"尾部空白行"是常态（用户删了内容没删行），
                    // 不跳过会被算成错误行并撑大 total_rows
                    continue;
                }
                Map<String, String> m = new LinkedHashMap<>();
                m.put(ROW_NO_KEY, String.valueOf(r + 1));
                for (Map.Entry<String, Integer> e : colIndex.entrySet()) {
                    m.put(e.getKey(), text(row.getCell(e.getValue()), fmt));
                }
                out.add(m);
            }
            return out;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            // 文件打不开（不是 xlsx、被加密、损坏）→ 归到 IMPORT_FILE_INVALID。
            // 报错里带原始异常类型，因为"另存为 xls"和"文件损坏"要用户做的事不同。
            throw BizException.of(ErrorCode.IMPORT_FILE_INVALID,
                    "无法解析导入文件：" + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }

    /** 读表头文本，仅用于给用户回显"模板期望的第 N 列表头是什么" */
    public static List<String> readHeader(byte[] xlsx, int sheetIndex, int headerRow, int maxCol) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = wb.getSheetAt(sheetIndex);
            DataFormatter fmt = new DataFormatter(Locale.CHINA);
            Row row = sheet.getRow(headerRow - 1);
            List<String> out = new ArrayList<>();
            for (int c = 0; c < maxCol; c++) {
                out.add(row == null ? "" : text(row.getCell(c), fmt));
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 读表头行里<b>实际写了什么</b>：列字母 → 表头原文（只收非空列）。
     *
     * <p>与 {@link #readHeader} 的区别：那个按 {@code maxCol} 定长取，用来回显"模板期望第 N 列是什么"；
     * 这个是<b>反过来</b>看客户文件里写了什么 —— 列数事先不知道（客户可能多几列备注、
     * 少几列用不上的），定长取要么漏要么带一堆空串。
     *
     * <p>停止条件：连续 {@code blankRun} 个空单元格就认为表头结束（客户常在中间留一列分隔）。
     * 硬上限 {@code MAX_SCAN} 兜住"整行被误当成表头"的情况。
     *
     * <p>表头行本身不存在或整行空 → 返回空 map（调用方据此报"表头行为空，请确认表头在第几行"）。
     */
    public static Map<String, String> readHeaderRow(byte[] xlsx, int sheetIndex, int headerRow) {
        final int MAX_SCAN = 128;
        final int blankRun = 3;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
            if (sheetIndex < 0 || sheetIndex >= wb.getNumberOfSheets()) {
                return Map.of();
            }
            Sheet sheet = wb.getSheetAt(sheetIndex);
            DataFormatter fmt = new DataFormatter(Locale.CHINA);
            Row row = sheet.getRow(headerRow - 1);
            if (row == null) {
                return Map.of();
            }
            Map<String, String> out = new LinkedHashMap<>();
            int blanks = 0;
            for (int c = 0; c < MAX_SCAN; c++) {
                // ★ text() 对空单元格返回 null（不是 ""）—— 这里直接 isBlank() 会 NPE，
                //   而 NPE 被下面的 catch 吞掉后表现是"表头行为空"，与"文件真的没表头"无法区分
                String t = text(row.getCell(c), fmt);
                if (t == null || t.isBlank()) {
                    if (++blanks >= blankRun) {
                        break;
                    }
                    continue;
                }
                blanks = 0;
                out.put(indexToColLetter(c), t.trim());
            }
            return out;
        } catch (Exception e) {
            // ★ 必须留痕：这里返回空 map 与"文件真的没有表头"在上层完全无法区分（坑 54）。
            //   曾经因为 text() 对空单元格返回 null、isBlank() 抛 NPE 被这里吞掉，
            //   表现是"表头行为空，请确认表头在第几行"—— 查了半天文件，实际是代码。
            log.warn("读取表头行失败（sheetIndex={}, headerRow={}）：{}",
                    sheetIndex, headerRow, e.toString());
            return Map.of();
        }
    }

    public static int colLetterToIndex(String letter) {
        String s = letter.trim().toUpperCase();
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 'A' || c > 'Z') {
                throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND,
                        "模板里的列标识不合法：" + letter + "（应为 A~Z 或 AA 这类形式）");
            }
            n = n * 26 + (c - 'A' + 1);
        }
        return n - 1;
    }

    public static String indexToColLetter(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            sb.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return sb.toString();
    }

    private static boolean isBlank(Row row, int maxCol, DataFormatter fmt) {
        for (int c = 0; c <= maxCol; c++) {
            String t = text(row.getCell(c), fmt);
            if (t != null && !t.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 取单元格文本。
     *
     * <p>公式单元格取<b>缓存值</b>（{@code getCachedFormulaResultType}）而不是公式文本：
     * 客户表里大量用公式算毛重/单位，取到 {@code =SUM(...)} 这种文本会让所有校验失真。
     */
    private static String text(Cell cell, DataFormatter fmt) {
        if (cell == null) {
            return null;
        }
        if (cell.getCellType() == CellType.FORMULA) {
            CellType cached = cell.getCachedFormulaResultType();
            if (cached == CellType.NUMERIC) {
                return trimNumber(fmt.formatCellValue(cell));
            }
            if (cached == CellType.STRING) {
                try {
                    return blankToNull(cell.getStringCellValue());
                } catch (Exception ignored) {
                    return null;
                }
            }
            return null;
        }
        if (cell.getCellType() == CellType.NUMERIC) {
            return trimNumber(fmt.formatCellValue(cell));
        }
        return blankToNull(fmt.formatCellValue(cell));
    }

    /** 去掉"1,234.00"里的千分位，但要保留小数点（数量可以是 0.5） */
    public static String trimNumber(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replace(",", "").trim();
        if (t.isEmpty()) {
            return null;
        }
        return t;
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    public static BigDecimal toDecimal(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(s.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
