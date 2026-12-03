package com.aiplm.plm.core.spi.impl;

import com.aiplm.plm.core.spi.PdfFonts;
import com.aiplm.plm.core.spi.WatermarkSpi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/**
 * 文字水印渲染器（{@code sys_plugin.plugin_code = WM_TEXT}，Spring Bean 名 {@code watermarkText}）。
 *
 * <p><b>职责边界</b>：水印的<b>内容</b>（写谁的名字、几点、什么密级）来自
 * {@code md_access_policy}（policy_type=WATERMARK）的策略求值结果，
 * 这个类只负责<b>渲染</b>。所以"改水印文案"是改数据，不是改这个类 ——
 * 这正是策略表化（docs/12 第 4 条）要的效果。
 *
 * <p>真正的 PDF 叠加用 PDFBox 做（不是返回原件的假实现）：
 * 每页平铺旋转半透明的文本，水印是页面内容的一部分，
 * 截图、另存、转发都带着它 —— 这是受控发放场景的硬要求。
 */
@Component("watermarkText")
public class TextWatermarkProvider implements WatermarkSpi {

    private static final Logger log = LoggerFactory.getLogger(TextWatermarkProvider.class);

    private static final String DEFAULT_TEXT = "PLM";
    private static final float DEFAULT_FONT_SIZE = 14f;
    private static final float DEFAULT_OPACITY = 0.15f;
    private static final float DEFAULT_ROTATE = -30f;

    private final ObjectMapper objectMapper;

    public TextWatermarkProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String code() {
        return "WM_TEXT";
    }

    @Override
    public byte[] apply(byte[] content, String metaJson) throws Exception {
        JsonNode meta = parse(metaJson);
        String text = meta.path("text").asText(DEFAULT_TEXT);
        float fontSize = (float) meta.path("fontSize").asDouble(DEFAULT_FONT_SIZE);
        float opacity = (float) meta.path("opacity").asDouble(DEFAULT_OPACITY);
        float rotate = (float) meta.path("rotate").asDouble(DEFAULT_ROTATE);
        String colorHex = meta.path("color").asText("#808080");

        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(content);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            PDFont font = PdfFonts.resolve(doc, meta.path("font").asText(null), text);

            for (PDPage page : doc.getPages()) {
                float w = page.getMediaBox().getWidth();
                float h = page.getMediaBox().getHeight();
                PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
                gs.setNonStrokingAlphaConstant(opacity);
                gs.setAlphaSourceFlag(true);

                try (PDPageContentStream cs = new PDPageContentStream(
                        doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    cs.setGraphicsStateParameters(gs);
                    cs.setNonStrokingColor(parseColor(colorHex));
                    cs.setFont(font, fontSize);

                    // 平铺：先算文本宽度，再按"文本宽度 + 间距"铺满整页。
                    // 不用固定格距是因为中文与英文宽度差一倍，固定格距会让水印或疏或叠
                    float textWidth = font.getStringWidth(text) / 1000f * fontSize;
                    float stepX = textWidth + fontSize * 4;
                    float stepY = fontSize * 8;

                    // ★ 必须夹在 beginText()/endText() 之间：
                    //   PDFBox 3.x 的 setTextMatrix / showText 属于"文本对象"内的指令，
                    //   裸调用会抛 IllegalStateException。
                    //   这个错编译期、启动期都看不出来，只有真渲染一次才暴露 ——
                    //   而且接口仍然返回 200，只是 body 变成了 JSON 错误，很容易被当成"没配策略"。
                    cs.beginText();
                    for (float y = -h; y < 2 * h; y += stepY) {
                        for (float x = -w; x < 2 * w; x += stepX) {
                            // 逐条设置旋转：setTextMatrix 自带旋转，
                            // 比旋转整个坐标系简单，也不会影响后续绘制
                            cs.setTextMatrix(org.apache.pdfbox.util.Matrix.getRotateInstance(
                                    Math.toRadians(rotate), x, y));
                            cs.showText(text);
                        }
                    }
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        } catch (Exception e) {
            // 水印渲染失败必须抛：静默返回无水印的原件 = 受控文档泄漏，
            // 这比"预览打不开"严重得多。调用方据此拒绝发放
            log.error("水印渲染失败：{}", e.getMessage());
            throw e;
        }
    }

    private JsonNode parse(String metaJson) {
        if (metaJson == null || metaJson.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            JsonNode n = objectMapper.readTree(metaJson);
            return n.isObject() ? n : objectMapper.createObjectNode();
        } catch (Exception e) {
            // 水印元数据坏了 → 用默认文案而不是不加水印。
            // 宁可水印内容不对（能看出来、能改），也不要"看起来正常但没水印"
            log.warn("水印元数据不是合法 JSON，退回默认水印：{}", e.getMessage());
            return objectMapper.createObjectNode();
        }
    }

    private Color parseColor(String hex) {
        try {
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            return new Color(Integer.parseInt(h, 16));
        } catch (Exception e) {
            return Color.GRAY;
        }
    }
}
