package com.aiplm.plm.core.util;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/** Builds a workbook of simple tables: a note on top, a header row, then the data. */
public final class Xlsx {

    private static final int MAX_CELL = 32000;

    private final XSSFWorkbook book = new XSSFWorkbook();
    private final CellStyle head;

    public Xlsx() {
        head = book.createCellStyle();
        Font bold = book.createFont();
        bold.setBold(true);
        head.setFont(bold);
        head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
    }

    /** Numbers stay numbers; everything else is written as text, so a value can never act as a formula. */
    public Xlsx sheet(String name, String note, List<String> columns, List<? extends List<?>> rows) {
        Sheet sh = book.createSheet(name);
        int rn = 0;
        if (note != null) {
            sh.createRow(rn++).createCell(0).setCellValue(note);
        }
        Row h = sh.createRow(rn++);
        int[] widths = new int[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            Cell c = h.createCell(i);
            c.setCellValue(columns.get(i));
            c.setCellStyle(head);
            widths[i] = width(columns.get(i));
        }
        for (List<?> row : rows) {
            Row x = sh.createRow(rn++);
            for (int i = 0; i < row.size(); i++) {
                Object v = row.get(i);
                if (v == null) {
                    continue;
                }
                String s = v.toString();
                if (v instanceof Number n) {
                    x.createCell(i).setCellValue(n.doubleValue());
                } else {
                    x.createCell(i).setCellValue(s.length() > MAX_CELL ? s.substring(0, MAX_CELL) : s);
                }
                if (i < widths.length) {
                    widths[i] = Math.max(widths[i], width(s));
                }
            }
        }
        for (int i = 0; i < widths.length; i++) {
            sh.setColumnWidth(i, Math.min(60, widths[i] + 2) * 256);
        }
        sh.createFreezePane(0, note == null ? 1 : 2);
        return this;
    }

    public byte[] toBytes() {
        try (book; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            book.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "导出失败：" + e.getMessage(), e);
        }
    }

    /** Chinese characters take two columns. */
    private static int width(String s) {
        int w = 0;
        for (int i = 0; i < s.length() && w < 60; i++) {
            w += s.charAt(i) > 0xFF ? 2 : 1;
        }
        return Math.max(6, w);
    }
}
