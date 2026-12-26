package com.aiplm.plm.core.spi.impl;

import com.aiplm.plm.core.spi.ConvertRequest;
import com.aiplm.plm.core.spi.ConvertedFile;
import com.aiplm.plm.core.spi.ConverterSpi;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

/**
 * PDF/图片光栅化预览（{@code sys_plugin.plugin_code = CONV_PDF_RASTER}，
 * Spring Bean 名 {@code converterPdfRaster}）。
 *
 * <p>对应种子里那句"无外部依赖，装机即用"—— 用 PDFBox 把第一页渲染成 PNG。
 * 之所以不是"原件直通"：预览的用途是<b>在浏览器里快速看图</b>，
 * 原尺寸 PDF 有几十兆、还要等浏览器内置阅读器加载；
 * 光栅化后的首图可以在列表里直接当缩略图用。
 *
 * <p><b>为什么不支持 step</b>：三维格式需要几何内核（种子里 CONV_CAD_GLTF / CONV_CAD_JT
 * 有声明但默认停用）。所以上传 STEP 提交转换时会走到
 * {@code sys_conversion_job.state = UNSUPPORTED} —— 这是"没装转换器"，
 * 与"转换器报错"（FAILED）是两件事，前端给的处置也不同。
 */
@Component("converterPdfRaster")
public class PdfRasterConverter implements ConverterSpi {

    private static final Logger log = LoggerFactory.getLogger(PdfRasterConverter.class);

    private static final int DEFAULT_DPI = 110;
    /** 多页 PDF 只渲染第一页：预览要的是"看一眼像什么"，把 50 页都渲染出来会让任务排到天荒地老 */
    private static final int PREVIEW_PAGE_INDEX = 0;

    @Override
    public String code() {
        return "CONV_PDF_RASTER";
    }

    @Override
    public ConvertedFile convert(ConvertRequest request) throws Exception {
        int dpi = resolveDpi(request.configJson());
        byte[] content = request.content();
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("源文件内容为空");
        }
        String baseName = baseNameOf(request.sourceFileName());

        try (PDDocument doc = Loader.loadPDF(content)) {
            if (doc.getNumberOfPages() == 0) {
                throw new IllegalArgumentException("PDF 没有任何页面，无法生成预览");
            }
            PDFRenderer renderer = new PDFRenderer(doc);
            BufferedImage image = renderer.renderImageWithDPI(PREVIEW_PAGE_INDEX, dpi, ImageType.RGB);
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                ImageIO.write(image, "png", out);
                log.info("预览已生成：file={} pages={} dpi={} 输出={}x{}",
                        request.sourceFileName(), doc.getNumberOfPages(), dpi,
                        image.getWidth(), image.getHeight());
                return new ConvertedFile(out.toByteArray(), baseName + ".preview.png", "image/png");
            }
        }
    }

    /** Reads the {@code dpi} setting; invalid or missing values give the default. */
    private int resolveDpi(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return DEFAULT_DPI;
        }
        // 配置里只认一个数字键，不引 JSON 解析器：插件配置的 schema 各家不同，
        // 解析失败就用默认 DPI —— 预览分辨率不是正确性问题
        try {
            int i = configJson.indexOf("\"dpi\"");
            if (i < 0) {
                return DEFAULT_DPI;
            }
            int colon = configJson.indexOf(':', i);
            int end = colon + 1;
            while (end < configJson.length()
                    && (Character.isDigit(configJson.charAt(end)) || configJson.charAt(end) == ' ')) {
                end++;
            }
            int dpi = Integer.parseInt(configJson.substring(colon + 1, end).trim());
            return dpi <= 0 || dpi > 600 ? DEFAULT_DPI : dpi;
        } catch (Exception e) {
            return DEFAULT_DPI;
        }
    }

    private String baseNameOf(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "preview";
        }
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }
}
