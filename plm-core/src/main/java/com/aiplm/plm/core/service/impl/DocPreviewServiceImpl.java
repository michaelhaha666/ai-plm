package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.DocIteration;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.SysConversionJob;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.dto.ConversionJobVO;
import com.aiplm.plm.core.dto.DocPreviewVO;
import com.aiplm.plm.core.dto.SubmitConversionCmd;
import com.aiplm.plm.core.mapper.DocIterationMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.SysConversionJobMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.ConversionService;
import com.aiplm.plm.core.service.DocPreviewService;
import com.aiplm.plm.core.service.DocSecurityService;
import com.aiplm.plm.core.service.VaultFileService;
import com.aiplm.plm.core.spi.WatermarkSpi;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 在线预览（P1.5）。
 *
 * <p>★ 三个刻意的取舍：
 * <ol>
 *   <li><b>不改原件</b>：水印只在预览/打印的出口字节上叠加，{@code vault_file} 里的
 *       那份始终是原图。存上加水的版本看起来"更安全"，代价是同一份文档在系统里
 *       有了两种内容 —— 而"到底哪份是真的"这个问题在半年后一定会出现。</li>
 *   <li><b>缺转换任务时才提交，不重复提交</b>：同一个源文件反复入队会把队列填满，
 *       而 symptoms 是"预览永远轮不到我这个"（前面排着几百个重复任务）。</li>
 *   <li><b>密级校验由 {@link DocSecurityService#requireReadable} 统一负责</b>：
 *       本服务不自己再判一次 —— 两套判据迟早不一致。</li>
 * </ol>
 */
@Slf4j
@Service
public class DocPreviewServiceImpl implements DocPreviewService {

    /**
     * 不需要服务端转换、拿到字节就能给前端渲染的格式。
     *
     * <p>★ 2026-10-23 加入三维格式（E27 档 1）：{@code glb/gltf/obj/stl} 由前端 three.js
     * 直接渲染，服务端不做任何处理 —— 这正是"轻量"的关键：不引入几何内核，
     * 也不需要为"看一眼外形"去装一个几百 MB 的转换器。
     *
     * <p>STEP, IGES and BREP need a geometry kernel to become triangles. The browser loads one (OpenCascade
     * compiled to WebAssembly) only when such a file is opened, so the server still needs no converter.
     * Native CAD formats such as SLDPRT stay unsupported: reading them takes licensed software.
     */
    private static final Set<String> INLINE_FORMATS =
            Set.of("pdf", "png", "jpg", "jpeg", "gif", "svg", "webp", "glb", "gltf", "obj", "stl",
                    // Read in the browser by a WebAssembly build of OpenCascade, see ModelViewer.vue
                    "step", "stp", "iges", "igs", "brep");

    /** 三维格式：前端 WebGL 渲染，**预览出口不烘焙水印**（见 info 的 note 与 docs/28 §4） */
    private static final Set<String> MODEL_FORMATS = Set.of("glb", "gltf", "obj", "stl",
            "step", "stp", "iges", "igs", "brep");
    private static final String TARGET_PDF = "PDF";

    private final DocRevisionMapper revisionMapper;
    private final DocIterationMapper iterationMapper;
    private final SysConversionJobMapper jobMapper;
    private final VaultFileService vaultFileService;
    private final ConversionService conversionService;
    private final DocSecurityService securityService;
    private final WatermarkSpi watermark;
    private final AclService aclService;

    /**
     * ★ 显式构造函数而不是 {@code @RequiredArgsConstructor}：
     * 水印 SPI 有多个实现（今天是 {@code WM_TEXT}，将来可能有 {@code WM_QR}），
     * 而 Lombok 默认**不会**把参数上的 {@code @Qualifier} 复制到构造器参数 ——
     * 用 {@code @RequiredArgsConstructor} 会在有多个实现时报"找到了 2 个候选"，
     * 而报错发生在启动期，表现为某个完全无关的功能起不来。
     */
    public DocPreviewServiceImpl(DocRevisionMapper revisionMapper,
                                 DocIterationMapper iterationMapper,
                                 SysConversionJobMapper jobMapper,
                                 VaultFileService vaultFileService,
                                 ConversionService conversionService,
                                 DocSecurityService securityService,
                                 @Qualifier("watermarkText") WatermarkSpi watermark,
                                 AclService aclService) {
        this.revisionMapper = revisionMapper;
        this.iterationMapper = iterationMapper;
        this.jobMapper = jobMapper;
        this.vaultFileService = vaultFileService;
        this.conversionService = conversionService;
        this.securityService = securityService;
        this.watermark = watermark;
        this.aclService = aclService;
    }

    @Override
    public DocPreviewVO info(Long docId) {
        aclService.require(UserContext.get(), AclTargets.DOC, docId, PermBits.READ);
        securityService.requireReadable(docId);
        DocIteration it = requireIteration(docId);
        VaultFile file = it.getPrimaryFileId() == null ? null
                : vaultFileService.require(it.getPrimaryFileId());
        if (file == null) {
            throw new BizException(ErrorCode.DOC_NO_FILE, "该文档的最新迭代还没有主文件");
        }

        String fmt = formatOf(file);
        DocPreviewVO base;
        if (INLINE_FORMATS.contains(fmt)) {
            // 三维预览的"ready"含义与 PDF 不同：字节能取到、前端能渲染，但**没有水印**。
            // 不在这里说清楚，客户会以为三维图纸也受水印保护 —— 而它只是一层画布提示。
            String inlineNote = MODEL_FORMATS.contains(fmt)
                    ? "三维模型：浏览器端 WebGL 渲染；预览不烘焙水印（受控仍由密级闸门负责）"
                    : "可直接预览";
            base = new DocPreviewVO(docId, it.getDocRevisionId(), file.getId(), file.getFileName(),
                    file.getMimeType(), fmt.toUpperCase(Locale.ROOT), true, false,
                    null, null, null, true, inlineNote);
        } else {
            SysConversionJob job = latestJob(it.getPrimaryFileId());
            if (job == null) {
                ConversionJobVO submitted = conversionService.submit(new SubmitConversionCmd(
                        it.getPrimaryFileId(), TARGET_PDF, "PREVIEW", "DOC_ITERATION", it.getId(), 50));
                job = jobMapper.selectById(submitted.id());
                log.info("预览请求触发转换 docId={} fileId={} target={} job={}",
                        docId, it.getPrimaryFileId(), TARGET_PDF, submitted.id());
            }
            // ★ 状态必须用 ConversionService 上的常量，不能写字符串字面量：
            //   这里曾经写的是 "SUCCEEDED"，而任务的真实终态是 "DONE" ——
            //   于是 ready 恒为 false，表现为"转换明明成功了，预览永远说还没好"。
            //   这类错配不会在编译期报错，甚至不会在单测里报错（没跑真实转换就不经过这行）。
            boolean ready = ConversionService.ST_DONE.equals(job.getState()) && job.getOutputFileId() != null;
            if (ready) {
                // 自愈：把"轻量化已就绪"补写回迭代行。正常路径由 ConversionServiceImpl
                // 在任务转 DONE 的那一刻置位；这一句兜的是常量错配时期留下的历史行 ——
                // 它们的任务是 DONE 的，但 is_lightweight_ready 还停在 0。
                markLightweightReady(it.getId());
            }
            String note = ready ? "转换完成"
                    : "UNSUPPORTED".equals(job.getState())
                    ? "没有注册能处理 " + fmt + " 的转换器（看 /api/admin/plugins 里 CONVERTER 一栏）"
                    : "转换任务 " + job.getState() + "，稍后刷新";
            Long fileId = ready ? job.getOutputFileId() : file.getId();
            VaultFile target = ready ? vaultFileService.require(fileId) : file;
            base = new DocPreviewVO(docId, it.getDocRevisionId(), target.getId(), target.getFileName(),
                    target.getMimeType(), (ready ? "PDF" : fmt.toUpperCase(Locale.ROOT)),
                    ready, true, job.getState(), note, null, true, note);
        }

        String wm = securityService.watermarkText(docId);
        return new DocPreviewVO(base.docId(), base.revisionId(), base.fileId(), base.fileName(),
                base.mimeType(), base.format(), base.ready(), base.needsConversion(),
                base.conversionState(), base.conversionNote(), wm, true, base.note());
    }

    @Override
    public byte[] content(Long docId) {
        securityService.requireReadable(docId);
        DocPreviewVO vo = info(docId);
        if (!vo.ready()) {
            throw new BizException(ErrorCode.DOC_PREVIEW_NOT_READY,
                    vo.conversionNote() == null ? "暂无可预览的内容" : vo.conversionNote());
        }
        byte[] bytes = vaultFileService.read(vo.fileId());
        if (vo.watermarkText() == null || !"PDF".equalsIgnoreCase(vo.format())) {
            return bytes;
        }
        try {
            byte[] stamped = watermark.apply(bytes,
                    "{\"text\":\"" + vo.watermarkText().replace("\"", "")
                            + "\",\"opacity\":0.15,\"rotate\":-30,\"fontSize\":16}");
            log.info("预览叠加水印 docId={} fileId={} {} → {} bytes",
                    docId, vo.fileId(), bytes.length, stamped.length);
            return stamped;
        } catch (Exception e) {
            // ★ 水印渲染失败时**放行原图还是拒绝预览**？这里选"放行 + 打日志"并保留告警：
            //   拒绝的故障形态是"文档打不开"，而问题其实只是水印插件缺字体 ——
            //   把前者当成后者的后果是所有人看不了所有机密文档。
            log.error("预览水印渲染失败，已降级为无水印预览 docId={} fileId={}", docId, vo.fileId(), e);
            return bytes;
        }
    }

    // ------------------------------------------------------------------

    /** Latest iteration of the latest revision. */
    private DocIteration requireIteration(Long docId) {
        DocRevision rev = revisionMapper.selectOne(Wrappers.<DocRevision>lambdaQuery()
                .eq(DocRevision::getDocId, docId)
                .eq(DocRevision::getLatest, true)
                .last("LIMIT 1"));
        if (rev == null) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND, "文档没有可用版本：" + docId);
        }
        List<DocIteration> list = iterationMapper.selectList(Wrappers.<DocIteration>lambdaQuery()
                .eq(DocIteration::getDocRevisionId, rev.getId())
                .eq(DocIteration::getLatest, true)
                .last("LIMIT 1"));
        if (list.isEmpty()) {
            throw new BizException(ErrorCode.DOC_NOT_FOUND, "文档没有可用迭代：" + docId);
        }
        return list.get(0);
    }

    /**
     * 把 {@code is_lightweight_ready} 置 1。
     *
     * <p>带上 {@code is_lightweight_ready = 0} 这个条件而不是无条件 UPDATE：
     * 已经置位的行不会被反复写（预览是高频读路径），也不产生多余的 binlog。
     * 用一次 UPDATE 而不是"先查再决定"，是因为查完到写完之间可能已经是别人改过的行。
     */
    private void markLightweightReady(Long iterationId) {
        if (iterationId == null) {
            return;
        }
        iterationMapper.update(null, Wrappers.<DocIteration>lambdaUpdate()
                .eq(DocIteration::getId, iterationId)
                .eq(DocIteration::getIsLightweightReady, Boolean.FALSE)
                .set(DocIteration::getIsLightweightReady, Boolean.TRUE));
    }

    private SysConversionJob latestJob(Long sourceFileId) {
        return jobMapper.selectOne(Wrappers.<SysConversionJob>lambdaQuery()
                .eq(SysConversionJob::getSourceFileId, sourceFileId)
                .eq(SysConversionJob::getTargetFormat, TARGET_PDF)
                .orderByDesc(SysConversionJob::getCreatedAt)
                .last("LIMIT 1"));
    }

    private String formatOf(VaultFile file) {
        String ext = StringUtils.hasText(file.getFileName())
                && file.getFileName().contains(".")
                ? file.getFileName().substring(file.getFileName().lastIndexOf('.') + 1)
                : "";
        return ext.toLowerCase(Locale.ROOT);
    }
}
