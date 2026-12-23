package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ConversionJobVO;
import com.aiplm.plm.core.dto.ConversionQueueStats;
import com.aiplm.plm.core.dto.ConversionRescanResultVO;
import com.aiplm.plm.core.dto.SubmitConversionCmd;
import com.aiplm.plm.core.service.ConversionService;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.security.SecurityProperties;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.DocSecurityService;
import com.aiplm.plm.core.service.VaultFileService;
import com.aiplm.plm.core.spi.WatermarkSpi;
import com.aiplm.plm.core.domain.VaultFile;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文件仓库与异步转换（P1.5 验收 7）。
 *
 * <p>上传立即返回（内容寻址入库），预览/轻量化走异步任务 ——
 * {@code UNSUPPORTED}（没装转换器）与 {@code FAILED}（转换器报错）
 * 是两种不同的状态，前者提示装插件、后者看日志。
 *
 * <p><b>上传与下载都走流式</b>：内存占用与文件大小无关。
 * 一条 300MB 的装配体从"整个读进堆"（旧实现）变成"8KB 缓冲区搬运"，
 * 这是文件仓库能承载真实图纸的前提。
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    /** 允许内联预览的类型（其余一律强制下载）。
     *  白名单而不是黑名单：内联渲染等于让浏览器执行/解析该内容，
     *  只有明确安全且确实需要预览的才放行。 */
    private static final Set<String> INLINE_SAFE = Set.of(
            "application/pdf",
            "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp",
            "image/svg+xml", "text/plain"
    );

    private final AclService aclService;
    private final VaultFileService vaultFileService;
    private final ConversionService conversionService;
    private final DocSecurityService docSecurityService;
    private final SecurityProperties security;
    /** 按 Bean 名注入：与 sys_plugin.impl_ref='watermarkText' 指向的是同一个实现 */
    private final WatermarkSpi watermarkService;

    public FileController(VaultFileService vaultFileService,
                          ConversionService conversionService,
                          @Qualifier("watermarkText") WatermarkSpi watermarkService,
                          AclService aclService,
                          DocSecurityService docSecurityService,
                          SecurityProperties security) {
        this.vaultFileService = vaultFileService;
        this.aclService = aclService;
        this.conversionService = conversionService;
        this.watermarkService = watermarkService;
        this.docSecurityService = docSecurityService;
        this.security = security;
    }

    /**
     * Gate for every endpoint that exposes a file or something derived from it: file READ permission
     * plus the classification of each document that owns the file.
     */
    private void requireFileReadable(Long fileId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        docSecurityService.requireReadableByFile(fileId);
    }

    /**
     * 上传。
     *
     * <p><b>不再调用 {@code file.getBytes()}</b>：那一句会把整个文件读进堆内存，
     * 是"传大图纸就 OOM"的根因。改为把输入流交给服务层，由它边落临时文件边算哈希。
     */
    @PostMapping("/upload")
    public R<VaultFile> upload(@RequestParam("file") MultipartFile file,
                               @RequestParam(required = false) String sourceType) throws IOException {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.CREATE);
        if (security.isPublicDemo()) {
            String name = file.getOriginalFilename();
            if (file.isEmpty() || file.getSize() > 5 * 1024 * 1024L || name == null
                    || !name.toLowerCase(Locale.ROOT).endsWith(".pdf")
                    || !MediaType.APPLICATION_PDF_VALUE.equals(file.getContentType())) {
                throw BizException.of(ErrorCode.PARAM_INVALID, "演示环境仅接受 5 MB 以内的 PDF 样例");
            }
            try (InputStream in = file.getInputStream()) {
                if (!"%PDF-".equals(new String(in.readNBytes(5), StandardCharsets.US_ASCII))) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "文件不是 PDF");
                }
            }
        }
        try (InputStream in = file.getInputStream()) {
            VaultFile stored = vaultFileService.storeStream(
                    file.getOriginalFilename(),
                    file.getContentType(),
                    in,
                    file.getSize(),
                    sourceType == null ? "UPLOAD" : sourceType);
            // ★ 上传即入队：存下来这一刻就排预览任务（UC-DOC-08 AC-1）。
            //   放在 return 之前而不是靠前端再调一次 —— 靠前端就会有人忘了调。
            //   入队失败不影响上传结果（端点是数据存储，不是转换）。
            if (!security.isPublicDemo()) {
                try {
                    conversionService.enqueueForPreview(stored.getId());
                } catch (RuntimeException ignore) {
                    // 同上：转换失败不该表现为上传失败，任务登记表里能看到状态
                }
            }
            return R.ok(stored);
        }
    }

    /**
     * 上传结果里那个文件有没有排上预览任务（前端用它决定提示"正在生成预览"还是"暂无预览"）。
     *
     * <p>为什么要一个单独查的端点而不是塞进 upload 的返回：upload 返回的是
     * {@code VaultFile}（它已经是客户的稳定契约），往里加字段会让所有调用方
     * 都得跟着改。查询端的返回不影响那份契约。
     */
    @GetMapping("/{fileId}/preview-job")
    public R<ConversionJobVO> previewJob(@PathVariable Long fileId) {
        requireFileReadable(fileId);
        ConversionJobVO job = conversionService.requestPreview(fileId);
        return R.ok(job);
    }

    /**
     * 下载。
     *
     * <p>返回 {@link StreamingResponseBody} 而不是 {@code byte[]}：后者要求整个文件先进堆。
     *
     * <p><b>为什么必须先在当前线程把流打开</b>：{@code StreamingResponseBody} 由 Spring 在
     * <b>另一个线程</b>执行，而 {@code TenantContext} / {@code UserContext} 是 ThreadLocal ——
     * 在异步线程里既读不到租户、也读不到用户。若把 {@code openStream(fileId)} 写进 lambda，
     * 租户校验会在异步线程里拿到 null 而失败（或更糟：拿到上一个请求残留的值）。
     * 所以"校验 + 开流"必须在请求线程完成，lambda 里只负责搬运字节。
     *
     * <p>同理不用 {@code InputStreamResource}：它不可重复读，且 Spring 会先问长度再读，
     * 在大文件上表现不稳定。
     */
    @GetMapping("/{fileId}")
    public ResponseEntity<StreamingResponseBody> download(
            @PathVariable Long fileId,
            @RequestParam(defaultValue = "false") boolean inline) {

        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        VaultFile meta = vaultFileService.require(fileId);
        // ★ 下载是所有读出口里最大的一个，之前却是唯一没做密级校验的：
        //   预览、打印、发放都调了 requireReadable，唯独下载只查 FILE/READ。
        //   结果是密级不足的人打不开预览、却能直接把原件取走 ——
        //   而预览窗口里那个"密级不足"的提示，反而教会了他去试下载接口。
        //   不属于任何文档的文件在这里放行（导入件、其他业务附件不受文档密级约束）。
        docSecurityService.requireReadableByFile(fileId);
        InputStream source = vaultFileService.openStream(fileId);

        MediaType mediaType = parseMediaType(meta.getMimeType());
        String name = meta.getFileName() == null ? "file" : meta.getFileName();

        // 中文文件名必须走 RFC 5987 编码。旧实现直接拼 `filename="图纸 A.pdf"`，
        // 非 ASCII 字符会让整个 Content-Disposition 头不合法 —— 表现是浏览器
        // 存下来的文件名变成乱码或干脆叫 "download"。
        boolean isInline = !security.isPublicDemo() && inline && INLINE_SAFE.contains(mediaType.toString());
        ContentDisposition cd = (isInline
                ? ContentDisposition.inline()
                : ContentDisposition.attachment())
                .filename(name, StandardCharsets.UTF_8)
                .build();

        StreamingResponseBody body = out -> {
            try (InputStream in = source) {
                in.transferTo(out);
            }
        };

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .contentType(mediaType);
        if (meta.getFileSize() != null && meta.getFileSize() > 0) {
            // 带上长度，浏览器才能显示进度。元数据里的 file_size 是入库时实测的，
            // 与物理文件一致；不一致说明 blob 被外部改动过，那种情况本就该由巡检报警。
            builder.contentLength(meta.getFileSize());
        }
        return builder.body(body);
    }

    /** 提交转换任务：提交即返回（异步），无转换器时状态直接是 UNSUPPORTED */
    @PostMapping("/conversions")
    public R<ConversionJobVO> submit(@Valid @RequestBody SubmitConversionCmd cmd) {
        requireFileReadable(cmd.sourceFileId());
        return R.ok(conversionService.submit(cmd));
    }

    @GetMapping("/conversions/{jobId}")
    public R<ConversionJobVO> conversion(@PathVariable Long jobId) {
        // Permission first, so that callers without it cannot probe which job ids exist.
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        ConversionJobVO job = conversionService.get(jobId);
        requireFileReadable(job.sourceFileId());
        return R.ok(job);
    }

    /**
     * 转换队列状态（运维可见性）。
     *
     * <p><b>为什么异步执行器必须配一个快照接口</b>：它坏掉的形态是"什么都不报错"。
     * 消费者停了，上传照常成功、页面照常打开、接口照常 200 ——
     * 唯一的症状是预览一直不出现，而用户会先怀疑文件本身有问题。
     * 有了这个接口，一句 {@code curl .../conversions/stats} 就能分辨
     * "没人在消费"（{@code pending} 有值且 {@code oldestPendingAt} 很老）
     * 还是"消费了但失败"（{@code failed} 有值）。
     *
     * <p>它按当前租户统计（与面向人的语义一致），
     * 与后台消费者跨租户的行为不同 —— 后者见 {@code ConversionServiceImpl#processPending}。
     *
     * <p>鉴权：这是文件域里的读操作，与下载同一档。注意
     * {@code /api/files/conversions/**} 的其余端点目前<b>只有认证、没有域级鉴权</b>
     * （它们在本轮之前就存在，未擅自一并改动，已记入交付文档的未收口清单）。
     */
    @GetMapping("/conversions/stats")
    public R<ConversionQueueStats> conversionStats() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        return R.ok(conversionService.stats());
    }

    @GetMapping("/conversions")
    public R<List<ConversionJobVO>> conversionsByOwner(@RequestParam String ownerType,
                                                       @RequestParam Long ownerId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        return R.ok(conversionService.listByOwner(ownerType, ownerId));
    }

    /** 登记了转换器插件之后补跑一批积压（运维端点） */
    @PostMapping("/conversions/process-pending")
    public R<Map<String, Integer>> processPending(@RequestParam(defaultValue = "50") int batchSize) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.UPDATE);
        return R.ok(Map.of("processed", conversionService.processPending(batchSize)));
    }

    @PostMapping("/conversions/{jobId}/retry")
    public R<ConversionJobVO> retry(@PathVariable Long jobId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.READ);
        requireFileReadable(conversionService.get(jobId).sourceFileId());
        return R.ok(conversionService.retry(jobId));
    }

    /**
     * 批量重扫历史转换任务（装好转换器之后一次性把积累的失败任务救回来）。
     *
     * <p>只有逐条 retry 时，"装好了 STEP 转换器"在系统里的表现与没装几乎一样 ——
     * 几百条历史任务还是 UNSUPPORTED，预览还是一片空白。
     */
    @PostMapping("/conversions/rescan")
    public R<ConversionRescanResultVO> rescan(@RequestBody(required = false) JsonNode b) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.FILE, PermBits.UPDATE);
        List<String> states = null;
        JsonNode s = b == null ? null : b.get("states");
        if (s != null && s.isArray()) {
            states = new ArrayList<>();
            for (JsonNode n : s) {
                states.add(n.asText());
            }
        }
        String target = b == null || b.get("targetFormat") == null ? null : b.get("targetFormat").asText(null);
        int limit = b == null || b.get("limit") == null ? 200 : b.get("limit").asInt(200);
        return R.ok(conversionService.rescan(states, target, limit));
    }

    /**
     * 水印插件自检：对指定 PDF 真的叠一遍水印并返回结果字节。
     *
     * <p>为什么需要一个"看起来像测试"的端点：水印能力涉及
     * <b>策略（写什么）+ 插件（怎么画）</b>两段，任何一段坏了，
     * 用户看到的都只是"文档上没水印"。运维需要一条能在 30 秒内
     * 判断"是策略没命中还是插件没装/字体没装"的路径 ——
     * 否则排查会一路查到 PDFBox 日志里去。
     *
     * <p>返回 {@code application/pdf}；调用方比对字节是否变化即可判断渲染是否真的发生。
     */
    @PostMapping("/{fileId}/watermark-test")
    public ResponseEntity<byte[]> watermarkTest(@PathVariable Long fileId,
                                                @RequestParam(required = false) String text,
                                                @RequestParam(required = false) String metaJson) throws Exception {
        requireFileReadable(fileId);
        byte[] source = vaultFileService.read(fileId);
        String meta = metaJson != null ? metaJson
                : "{\"text\":\"" + (text == null ? "PLM-CONFIDENTIAL" : text.replace("\"", ""))
                        + "\",\"opacity\":0.15,\"rotate\":-30,\"fontSize\":16}";
        byte[] stamped = watermarkService.apply(source, meta);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"watermarked.pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(stamped);
    }

    /**
     * MIME 解析，失败一律退回 {@code application/octet-stream}。
     *
     * <p>不能假设库里的 mime_type 一定合法：它是上传时由客户端 {@code Content-Type}
     * 带进来的，可以是任意字符串。{@code MediaType.parseMediaType} 遇到非法值会抛异常，
     * 若让它冒出去，一个脏的 mime_type 就会让**这个文件永远无法下载** ——
     * 而报错信息只会说"解析失败"，看不出是数据脏。退回通用类型至少保证文件能取走。
     */
    private MediaType parseMediaType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
        try {
            return MediaType.parseMediaType(mimeType.toLowerCase(Locale.ROOT));
        } catch (Exception ex) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }
}
