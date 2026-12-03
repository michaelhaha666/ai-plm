package com.aiplm.plm.core.spi;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.List;

/**
 * PDF 字体的解析策略：**中文优先、失败退回内置字体**。
 *
 * <p>为什么不直接把字体文件路径写死在渲染器里：PDF 的中文字体必须内嵌，
 * 而"哪台机器上装了什么字体"是运行环境的事。做成"候选清单 + 优雅退化"之后：
 * <ul>
 *   <li>装了中文字体 → 中文水印正常</li>
 *   <li>没装（Linux 精简镜像常见）→ 退回 Helvetica，<b>ASCII 水印仍能画出来</b>，
 *       中文会替换成占位符但不抛异常</li>
 * </ul>
 * 如果这里直接抛异常，水印失败会阻断整个受控浏览流程 ——
 * 而"水印画成了乱码"至少还能被人一眼看出来。
 */
public final class PdfFonts {

    private static final Logger log = LoggerFactory.getLogger(PdfFonts.class);

    /** 候选字体：Windows 常见中文字体在前，便于本地开发；服务器上按需补 Linux 路径 */
    private static final List<String> CANDIDATES = List.of(
            "C:/Windows/Fonts/simhei.ttf",
            "C:/Windows/Fonts/msyh.ttc",
            "C:/Windows/Fonts/simsun.ttc",
            "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc",
            "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc");

    private PdfFonts() {
    }

    /**
     * @param preferred 显式指定的字体文件（来自水印元数据 {@code font}）；可为 null
     * @param sample    将要绘制的文本，用于判断"是否必须内嵌中文字体"
     */
    public static PDFont resolve(PDDocument doc, String preferred, String sample) {
        if (preferred != null && !preferred.isBlank()) {
            File f = new File(preferred);
            if (f.isFile()) {
                try {
                    return PDType0Font.load(doc, f);
                } catch (Exception e) {
                    log.warn("指定字体 {} 无法内嵌，继续按候选清单尝试：{}", preferred, e.getMessage());
                }
            }
        }
        if (hasNonLatin(sample)) {
            for (String path : CANDIDATES) {
                File f = new File(path);
                if (!f.isFile()) {
                    continue;
                }
                try {
                    return PDType0Font.load(doc, f);
                } catch (Exception e) {
                    // .ttc 集合文件 PDFBox 不一定支持，逐个试下一个
                    log.debug("候选字体 {} 不可用：{}", path, e.getMessage());
                }
            }
            log.warn("未找到可用中文字体，水印中的非 ASCII 字符将显示为占位符（非致命）");
        }
        return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    }

    private static boolean hasNonLatin(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 0x7F) {
                return true;
            }
        }
        return false;
    }
}
