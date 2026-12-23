package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.security.AclTargets;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import com.aiplm.plm.core.util.OfficeText;
import org.springframework.stereotype.Service;

import javax.xml.stream.XMLStreamException;
import java.io.IOException;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 从文件仓库里的文件取出<b>文字</b>（docs/21 §3.4「拖入图纸 / 规格书，AI 抽取属性并预填」的前半段）。
 *
 * <p>只做确定性的部分：PDF 文字层（PDFBox）与纯文本。CAD 导出的 PDF 图纸，标题栏（图号 / 名称 / 材料 / 比例 / 重量）
 * 是文字对象，这里就能读到 —— <b>不需要视觉模型、不花钱</b>。扫描件 / 照片没有文字层，这里如实返回
 * {@code hasText=false}，由调用方提示"需要图像识别（尚未启用）"，而不是假装读到了。
 *
 * <p>docx / xlsx / pptx 由 {@link OfficeText} 直接读包里的 XML：项目只引了 poi-ooxml-lite（仅 xlsx 所需的
 * schema 子集），用 POI 读 Word 会在运行期缺类。
 *
 * <p>鉴权与下载同一档：FILE 域 READ。
 */
@Service
public class FileTextService {

    /** 只读前几页：标题栏在第 1 页，后面多是明细表，读多了只是更贵 */
    private static final int MAX_PAGES = 3;
    /** 超过这个大小不读（避免把几百 MB 的装配体 PDF 整个拉进堆） */
    private static final long MAX_BYTES = 50L * 1024 * 1024;
    private static final Set<String> TEXT_EXT = Set.of("txt", "md", "csv");

    /** 标题栏常见标签。用于在长文本里优先保留"像标题栏"的行（AI 填充的原文有 4000 字上限） */
    private static final Pattern LABEL = Pattern.compile(
            "(图\\s*号|代\\s*号|名\\s*称|材\\s*料|材\\s*质|重\\s*量|比\\s*例|数\\s*量|表面处理|热处理|"
                    + "DWG\\s*NO|DRAWING\\s*NO|PART\\s*NO|MATERIAL|WEIGHT|SCALE|TITLE|NAME)", Pattern.CASE_INSENSITIVE);

    private final VaultFileService vaultFileService;
    private final AclService aclService;

    public FileTextService(VaultFileService vaultFileService, AclService aclService) {
        this.vaultFileService = vaultFileService;
        this.aclService = aclService;
    }

    /**
     * @param supported 文件类型是否支持取文字
     * @param hasText   是否真的取到了文字（扫描件 PDF = supported 但无文字）
     * @param note      给人看的说明（为什么没取到 / 取了几页）
     */
    public record Extracted(String fileName, String ext, boolean supported, boolean hasText, String text,
                            int pages, String note) {
    }

    /**
     * Extracts readable text from a file. An unsupported, too large or text-free file gives an
     * explanatory note, not an error.
     */
    public Extracted extract(Long fileId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        return read(fileId, MAX_PAGES);
    }

    /**
     * Text of the whole document, for the search index. The caller is a background job without a user,
     * so nothing is checked here; the search applies the permissions when it shows a hit.
     */
    public Extracted extractAll(Long fileId) {
        return read(fileId, Integer.MAX_VALUE);
    }

    private Extracted read(Long fileId, int maxPages) {
        VaultFile f = vaultFileService.require(fileId);
        String ext = vaultFileService.extOf(f.getFileName());
        ext = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        if (f.getFileSize() != null && f.getFileSize() > MAX_BYTES) {
            return new Extracted(f.getFileName(), ext, false, false, null, 0,
                    "文件超过 " + (MAX_BYTES >> 20) + "MB，不读取正文");
        }
        if ("pdf".equals(ext)) {
            return pdf(f, ext, maxPages);
        }
        if (TEXT_EXT.contains(ext)) {
            String t = decode(vaultFileService.read(fileId)).strip();
            return new Extracted(f.getFileName(), ext, true, !t.isEmpty(), t, 0, t.isEmpty() ? "文件为空" : "纯文本");
        }
        if (OfficeText.SUPPORTED.contains(ext)) {
            try {
                String t = OfficeText.read(vaultFileService.read(fileId)).strip();
                return new Extracted(f.getFileName(), ext, true, !t.isEmpty(), t.isEmpty() ? null : t, 0,
                        t.isEmpty() ? "文件里没有文字" : "Office 文档正文");
            } catch (IOException | XMLStreamException e) {
                return new Extracted(f.getFileName(), ext, true, false, null, 0, "Office 文档无法解析：" + e.getMessage());
            }
        }
        return new Extracted(f.getFileName(), ext, false, false, null, 0,
                "." + ext + " 不支持读取正文（支持 PDF 文字层、docx / xlsx / pptx 与 txt / md / csv）");
    }

    /**
     * Reads the text layer of the first pages. A PDF without a text layer is reported as probably
     * scanned.
     */
    private Extracted pdf(VaultFile f, String ext, int maxPages) {
        try (PDDocument doc = Loader.loadPDF(vaultFileService.read(f.getId()))) {
            int total = doc.getNumberOfPages();
            PDFTextStripper s = new PDFTextStripper();
            s.setSortByPosition(true);
            s.setStartPage(1);
            s.setEndPage(Math.min(total, maxPages));
            String t = s.getText(doc).replace("\u0000", "").strip();
            boolean has = t.replaceAll("\\s+", "").length() >= 4;
            String note = has ? "PDF 文字层，读了前 " + Math.min(total, maxPages) + " / " + total + " 页"
                    : "PDF 没有可读文字层（多半是扫描件或图片），需要图像识别 —— 尚未启用";
            return new Extracted(f.getFileName(), ext, true, has, has ? t : null, total, note);
        } catch (Exception e) {
            return new Extracted(f.getFileName(), ext, true, false, null, 0, "PDF 无法解析：" + e.getMessage());
        }
    }

    /**
     * 把长文本收窄到 {@code maxChars}：先保留带标题栏标签的行及其下一行，再按原顺序补足。
     * 不改写任何字 —— AI 填充要逐值核对"能否在原文里找到出处"，改了原文就核不上。
     */
    public static String focus(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text;
        }
        String[] lines = text.split("\\R");
        Set<Integer> keep = new LinkedHashSet<>();
        for (int i = 0; i < lines.length; i++) {
            if (LABEL.matcher(lines[i]).find()) {
                keep.add(i);
                if (i + 1 < lines.length) {
                    keep.add(i + 1);
                }
            }
        }
        List<Integer> order = new ArrayList<>(keep);
        for (int i = 0; i < lines.length; i++) {
            if (!keep.contains(i)) {
                order.add(i);
            }
        }
        StringBuilder sb = new StringBuilder();
        List<Integer> chosen = new ArrayList<>();
        for (int i : order) {
            if (sb.length() + lines[i].length() + 1 > maxChars) {
                continue;
            }
            sb.append(lines[i]).append('\n');
            chosen.add(i);
        }
        // 按原文顺序重排，保持"标签在前、值在后"的相对位置
        chosen.sort(Integer::compareTo);
        StringBuilder out = new StringBuilder();
        for (int i : chosen) {
            out.append(lines[i]).append('\n');
        }
        return out.toString().strip();
    }

    /** UTF-8 优先，不合法再按 GBK（国内工位导出的 csv / txt 常见） */
    private static String decode(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, Charset.forName("GBK"));
        }
    }
}
