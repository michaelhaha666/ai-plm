package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.Doc;
import com.aiplm.plm.core.domain.DocIteration;
import com.aiplm.plm.core.domain.DocPrintRequest;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.MdAccessPolicy;
import com.aiplm.plm.core.domain.SysConversionJob;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.PrintFileVO;
import com.aiplm.plm.core.dto.PrintRequestVO;
import com.aiplm.plm.core.dto.SavePrintCmd;
import com.aiplm.plm.core.mapper.DocIterationMapper;
import com.aiplm.plm.core.mapper.DocMapper;
import com.aiplm.plm.core.mapper.DocPrintRequestMapper;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.MdAccessPolicyMapper;
import com.aiplm.plm.core.mapper.SysConversionJobMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.spi.WatermarkSpi;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AccessPolicyService;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.DocPrintService;
import com.aiplm.plm.core.service.DocSecurityService;
import com.aiplm.plm.core.service.NumberGeneratorService;
import com.aiplm.plm.core.service.VaultFileService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * @see DocPrintService 的三条：允许打印但每份登记 / 判据随单存 / 水印默认开。
 */
@Slf4j
@Service
public class DocPrintServiceImpl implements DocPrintService {

    private static final String CAP = "DOC_PRINT_CONTROL";

    static final String P_PENDING = "PENDING";
    static final String P_APPROVED = "APPROVED";
    static final String P_PRINTING = "PRINTING";
    static final String P_DONE = "DONE";
    static final String P_REJECTED = "REJECTED";
    static final String P_CANCELLED = "CANCELLED";

    private final DocPrintRequestMapper printMapper;
    private final DocRevisionMapper revisionMapper;
    private final DocMapper docMapper;
    private final MdAccessPolicyMapper policyMapper;
    private final SysUserMapper userMapper;
    private final NumberGeneratorService numbers;
    private final DocSecurityService securityService;
    private final AccessPolicyService policyService;
    private final CapabilityService capabilityService;
    private final AclService aclService;
    private final AuditService auditService;

    /** 生成打印件要读小版本主文件、取转换产物、叠水印 —— 三样都是打印流程此前缺的半步 */
    private final DocIterationMapper iterationMapper;
    private final VaultFileService vaultFileService;
    private final SysConversionJobMapper jobMapper;
    private final WatermarkSpi watermark;

    /**
     * 手写构造函数而不用 {@code @RequiredArgsConstructor}：水印有多个实现，
     * 必须按 Bean 名取（{@code sys_plugin.impl_ref='watermarkText'} 指向同一个），
     * 而 Lombok 生成的构造参数上没有 {@code @Qualifier} —— 那要靠
     * {@code lombok.copyableAnnotations} 配置，为一个类加全局配置不值得。
     */
    public DocPrintServiceImpl(DocPrintRequestMapper printMapper, DocRevisionMapper revisionMapper,
                               DocMapper docMapper, MdAccessPolicyMapper policyMapper,
                               SysUserMapper userMapper, NumberGeneratorService numbers,
                               DocSecurityService securityService, AccessPolicyService policyService,
                               CapabilityService capabilityService, AclService aclService,
                               AuditService auditService, DocIterationMapper iterationMapper,
                               VaultFileService vaultFileService, SysConversionJobMapper jobMapper,
                               @Qualifier("watermarkText") WatermarkSpi watermark) {
        this.printMapper = printMapper;
        this.revisionMapper = revisionMapper;
        this.docMapper = docMapper;
        this.policyMapper = policyMapper;
        this.userMapper = userMapper;
        this.numbers = numbers;
        this.securityService = securityService;
        this.policyService = policyService;
        this.capabilityService = capabilityService;
        this.aclService = aclService;
        this.auditService = auditService;
        this.iterationMapper = iterationMapper;
        this.vaultFileService = vaultFileService;
        this.jobMapper = jobMapper;
        this.watermark = watermark;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrintRequestVO apply(SavePrintCmd cmd) {
        capabilityService.requireEffective(CAP);

        DocRevision rev = requireRevision(parseId(cmd.docRevisionId()));
        Doc doc = docMapper.selectById(rev.getDocId());
        if (doc == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + rev.getDocId());
        }
        // ★ 打印是读文件的一个出口，必须先过密级这一道
        securityService.requireReadable(doc.getId());

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("docCategory", doc.getDocCategory());
        ctx.put("securityLevel", securityService.get(doc.getId()).levelCode());
        ctx.put("state", rev.getStateCode());
        PolicyDecisionVO d = policyService.evaluate(new PolicyEvalCmd("PRINT", "DOCUMENT", ctx));

        Integer maxCopies = intOf(d.mergedAction() == null ? null : d.mergedAction().get("maxCopies"));
        Boolean wm = boolOf(d.mergedAction() == null ? null : d.mergedAction().get("watermark"));
        Boolean policyApproval = Boolean.TRUE.equals(d.requireApproval())
                || boolOf(d.mergedAction() == null ? null : d.mergedAction().get("requireApproval"));

        // 密级要求 或 策略要求，取 OR：密级说"这类文档要慎重"，
        // 策略说"这条具体文档被点了名"，让后者覆盖前者会让密级管控失效。
        boolean needApproval = policyApproval || securityService.printNeedsApproval(doc.getId());

        int copies = cmd.requestedCopies() == null ? 1 : cmd.requestedCopies();
        if (copies < 1) {
            throw BizException.of(ErrorCode.PRINT_EXCEED_MAX, "申请份数至少为 1");
        }
        if (maxCopies != null && copies > maxCopies) {
            throw BizException.of(ErrorCode.PRINT_EXCEED_MAX,
                    "申请 " + copies + " 份，超过策略允许的上限 " + maxCopies + " 份"
                            + "（策略：" + (d.hits().isEmpty() ? "无" : d.hits().get(0).policyCode()) + "）");
        }

        // ★ 第二个上限是**跨申请单累计**的，不能只判单笔。
        //   只判单笔的后果是"每次 2 份、连开五张"—— 每笔都合规，累计十份，
        //   而策略里的 maxCopies 本来要表达的正是"这个人最多能拿走几份"。
        //   占额取 max(申请份数, 已登记份数)：批出去的额度哪怕还没打也应算已占用，
        //   否则"同时开两张 2 份的单"就能绕过上限。
        //   驳回与取消态退还额度 —— 它们没有产生纸张，占用了反而堵死合规申请。
        long tenantId0 = TenantContext.get();
        int used = printMapper.selectList(Wrappers.<DocPrintRequest>lambdaQuery()
                        .eq(DocPrintRequest::getTenantId, tenantId0)
                        .eq(DocPrintRequest::getDocRevisionId, rev.getId())
                        .eq(DocPrintRequest::getApplyUserId, UserContext.get())
                        .notIn(DocPrintRequest::getState, P_REJECTED, P_CANCELLED))
                .stream()
                .mapToInt(e -> Math.max(
                        e.getRequestedCopies() == null ? 0 : e.getRequestedCopies(),
                        e.getPrintedCopies() == null ? 0 : e.getPrintedCopies()))
                .sum();
        if (maxCopies != null && used + copies > maxCopies) {
            throw BizException.of(ErrorCode.PRINT_QUOTA_EXCEEDED,
                    "该版本你已占用 " + used + " 份，再申请 " + copies + " 份将超过策略上限 "
                            + maxCopies + " 份（已驳回/已取消的申请不计入）");
        }

        long tenantId = TenantContext.get();
        DocPrintRequest e = new DocPrintRequest();
        e.setTenantId(tenantId);
        e.setReqNo(numbers.generate("PRINT_NUMBER"));
        e.setDocRevisionId(rev.getId());
        e.setPolicyId(d.hits().isEmpty() ? null : d.hits().get(0).policyId());
        e.setRequestedCopies(copies);
        e.setPrintedCopies(0);
        e.setMaxCopies(maxCopies);
        e.setState(needApproval ? P_PENDING : P_APPROVED);
        e.setWatermarkApplied(wm == null ? Boolean.TRUE : wm);
        e.setApplyUserId(UserContext.get());
        e.setPurpose(cmd.purpose());
        printMapper.insert(e);

        try (var scope = auditService.scope()) {
            auditService.human("APPLY_PRINT", AclTargets.DOC, e.getId(), e.getReqNo(),
                    kv("docRevisionId", rev.getId(), "copies", copies,
                            "maxCopies", maxCopies, "needApproval", needApproval,
                            "policyCode", d.hits().isEmpty() ? null : d.hits().get(0).policyCode()));
        }
        return get(e.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrintRequestVO approve(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        DocPrintRequest e = requirePrint(id);
        if (!P_PENDING.equals(e.getState())) {
            throw BizException.of(ErrorCode.PRINT_STATE_INVALID,
                    "只有待审批的申请可以通过审批，当前状态：" + e.getState());
        }
        printMapper.update(null, Wrappers.<DocPrintRequest>lambdaUpdate()
                .eq(DocPrintRequest::getId, id)
                .set(DocPrintRequest::getState, P_APPROVED)
                .set(DocPrintRequest::getApprovedBy, UserContext.get())
                .set(DocPrintRequest::getApprovedAt, LocalDateTime.now()));
        try (var scope = auditService.scope()) {
            auditService.human("APPROVE_PRINT", AclTargets.DOC, id, e.getReqNo(), null);
        }
        return get(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrintRequestVO reject(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        DocPrintRequest e = requirePrint(id);
        if (!P_PENDING.equals(e.getState())) {
            throw BizException.of(ErrorCode.PRINT_STATE_INVALID,
                    "只有待审批的申请可以驳回，当前状态：" + e.getState());
        }
        printMapper.update(null, Wrappers.<DocPrintRequest>lambdaUpdate()
                .eq(DocPrintRequest::getId, id)
                .set(DocPrintRequest::getState, P_REJECTED)
                .set(DocPrintRequest::getApprovedBy, UserContext.get())
                .set(DocPrintRequest::getApprovedAt, LocalDateTime.now()));
        try (var scope = auditService.scope()) {
            auditService.human("REJECT_PRINT", AclTargets.DOC, id, e.getReqNo(), null);
        }
        return get(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrintRequestVO register(Long id, int copies) {
        DocPrintRequest e = requirePrint(id);
        if (copies <= 0) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "登记份数必须大于 0");
        }
        if (!P_APPROVED.equals(e.getState()) && !P_PRINTING.equals(e.getState())) {
            throw BizException.of(ErrorCode.PRINT_STATE_INVALID,
                    "只有已批准/打印中的申请可以登记打印，当前状态：" + e.getState());
        }
        int printed = e.getPrintedCopies() == null ? 0 : e.getPrintedCopies();
        int after = printed + copies;
        if (e.getMaxCopies() != null && after > e.getMaxCopies()) {
            throw BizException.of(ErrorCode.PRINT_EXCEED_MAX,
                    "已登记 " + printed + " 份，再登记 " + copies + " 份将超过策略上限 "
                            + e.getMaxCopies() + " 份");
        }
        if (e.getRequestedCopies() != null && after > e.getRequestedCopies()) {
            // 不静默截断：实际比申请打得多，这件事必须有人看见
            throw BizException.of(ErrorCode.PRINT_EXCEED_MAX,
                    "已登记 " + printed + " 份，再登记 " + copies + " 份将超过申请份数 "
                            + e.getRequestedCopies() + " 份（如需多打请另开申请单）");
        }
        String next = after >= (e.getRequestedCopies() == null ? after : e.getRequestedCopies())
                ? P_DONE : P_PRINTING;
        printMapper.update(null, Wrappers.<DocPrintRequest>lambdaUpdate()
                .eq(DocPrintRequest::getId, id)
                .set(DocPrintRequest::getPrintedCopies, after)
                .set(DocPrintRequest::getState, next));
        try (var scope = auditService.scope()) {
            auditService.human("REGISTER_PRINT", AclTargets.DOC, id, e.getReqNo(),
                    kv("copies", copies, "printedTotal", after, "state", next));
        }
        return get(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrintRequestVO cancel(Long id) {
        DocPrintRequest e = requirePrint(id);
        if (P_DONE.equals(e.getState())) {
            throw BizException.of(ErrorCode.PRINT_STATE_INVALID, "已打印完成的申请不能取消");
        }
        if (!Objects.equals(e.getApplyUserId(), UserContext.get())) {
            // 别人不能替你取消 —— 取消会抹掉"我申请过打印"这条事实
            aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        }
        printMapper.update(null, Wrappers.<DocPrintRequest>lambdaUpdate()
                .eq(DocPrintRequest::getId, id)
                .set(DocPrintRequest::getState, P_CANCELLED));
        try (var scope = auditService.scope()) {
            auditService.human("CANCEL_PRINT", AclTargets.DOC, id, e.getReqNo(), null);
        }
        return get(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PrintFileVO render(Long id) {
        DocPrintRequest e = requirePrint(id);
        // ★ 审批没走过的申请不产文件。这一条是打印管控的承重墙：
        //   "先给文件、审批走不走再说"会让整个审批流变成摆设，
        //   而打印件一旦离开系统就再也收不回来。
        if (P_PENDING.equals(e.getState())) {
            throw BizException.of(ErrorCode.PRINT_STATE_INVALID,
                    "申请还在审批中（" + e.getReqNo() + "），不能先生成打印件 —— "
                            + "审批通过之后再来取");
        }
        if (P_REJECTED.equals(e.getState()) || P_CANCELLED.equals(e.getState())) {
            throw BizException.of(ErrorCode.PRINT_STATE_INVALID,
                    "申请已" + ("REJECTED".equals(e.getState()) ? "驳回" : "取消")
                            + "，不能生成打印件：" + e.getReqNo());
        }

        DocRevision rev = requireRevision(e.getDocRevisionId());
        Doc doc = docMapper.selectById(rev.getDocId());
        if (doc == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档不存在：" + rev.getDocId());
        }
        securityService.requireReadable(doc.getId());

        VaultFile src = requirePrintablePdf(rev, doc);
        byte[] content = vaultFileService.read(src.getId());

        // ★ 强制叠加水印：不看申请单上的 watermarkApplied 快照（那是"策略说要不要"），
        //   打印件离开系统之后就不可控，所以只认"水印能力开没开"。
        //   能力关着时 watermarkText 返回 null，此时如实记 false —— 谎报加过水印，
        //   比不加水印严重得多。
        String wmText = securityService.watermarkText(doc.getId());
        byte[] out = content;
        if (wmText != null) {
            try {
                out = watermark.apply(content, "{\"text\":\"" + wmText.replace("\"", "")
                        + "\",\"opacity\":0.15,\"rotate\":-30,\"fontSize\":14}");
            } catch (Exception ex) {
                // ★ 与预览不同：预览渲染失败可以降级放行（看不了文档是更大的事故），
                //   打印件渲染失败必须拒绝 —— 发出去的纸收不回来，
                //   而"生成失败"只是一个还没发生的动作。
                throw BizException.of(ErrorCode.INTERNAL_ERROR,
                        "打印件水印渲染失败，未生成打印件：" + ex.getMessage());
            }
        }

        VaultFile produced = vaultFileService.store(
                "print-" + e.getReqNo() + "-" + rev.getRevision() + ".pdf",
                "application/pdf", out, "PRINT");

        printMapper.update(null, Wrappers.<DocPrintRequest>lambdaUpdate()
                .eq(DocPrintRequest::getId, id)
                .set(DocPrintRequest::getPrintFileId, produced.getId())
                .set(DocPrintRequest::getWatermarkApplied, wmText != null)
                // 已批准的申请一旦产出打印件就进入"打印中"：
                // 这让"批了但一直没取件"与"批了且已取件"在列表里分得开
                .set(P_APPROVED.equals(e.getState()), DocPrintRequest::getState, P_PRINTING));

        try (var scope = auditService.scope()) {
            auditService.human("RENDER_PRINT_FILE", AclTargets.DOC, id, e.getReqNo(),
                    kv("fileId", produced.getId(), "size", produced.getFileSize(),
                            "watermarkApplied", wmText != null, "sourceFileId", src.getId(),
                            "fromConvertedPdf", !"pdf".equalsIgnoreCase(src.getFileExt())));
        }
        log.info("生成打印件 reqNo={} fileId={} {} bytes 水印={}", e.getReqNo(),
                produced.getId(), out.length, wmText != null);
        return new PrintFileVO(id, e.getReqNo(), produced.getId(), produced.getFileName(),
                produced.getFileSize(), wmText != null, wmText, src.getFileName(),
                !"pdf".equalsIgnoreCase(src.getFileExt()));
    }

    @Override
    public PrintFileVO fileOf(Long id) {
        DocPrintRequest e = requirePrint(id);
        if (e.getPrintFileId() == null) {
            return null;
        }
        VaultFile f = vaultFileService.require(e.getPrintFileId());
        DocRevision rev = revisionMapper.selectById(e.getDocRevisionId());
        Doc doc = rev == null ? null : docMapper.selectById(rev.getDocId());
        // 水印文案重算一次（不存库）：同一个申请人今天看和明天看，
        // 水印里写的日期会不同 —— 而纸上的日期是生成那天，这里回的是"现在会写成什么"。
        // ★ 因此这个字段只用于提示，不作为"发出去的那一版"的凭据 —— 凭据是文件本身。
        String wmText = doc == null ? null : securityService.watermarkText(doc.getId());
        return new PrintFileVO(id, e.getReqNo(), f.getId(), f.getFileName(), f.getFileSize(),
                Boolean.TRUE.equals(e.getWatermarkApplied()), wmText, null, false);
    }

    /**
     * 取可用于打印的 PDF：原生是 PDF 就用原件，否则用已完成的转换产物。
     *
     * <p>没有 PDF 产物时<b>明确报错而不是退回原件</b>：给一份 DWG 让车间去打，
     * 结果是"打印件没有水印"（水印只能叠在 PDF 上），
     * 而系统会记着 watermark_applied=1 —— 一个从未发生过的动作被记成了已发生。
     */
    private VaultFile requirePrintablePdf(DocRevision rev, Doc doc) {
        DocIteration it = iterationMapper.selectOne(Wrappers.<DocIteration>lambdaQuery()
                .eq(DocIteration::getDocRevisionId, rev.getId())
                .eq(DocIteration::getLatest, true)
                .eq(DocIteration::getDeletedAt, 0L)
                .last("LIMIT 1"));
        if (it == null || it.getPrimaryFileId() == null) {
            throw BizException.of(ErrorCode.DOC_NO_FILE,
                    "版本 " + rev.getRevision() + " 没有主文件，无法生成打印件");
        }
        VaultFile file = vaultFileService.require(it.getPrimaryFileId());
        if ("pdf".equalsIgnoreCase(file.getFileExt())) {
            return file;
        }
        SysConversionJob job = jobMapper.selectOne(Wrappers.<SysConversionJob>lambdaQuery()
                .eq(SysConversionJob::getSourceFileId, file.getId())
                .eq(SysConversionJob::getTargetFormat, "PDF")
                .eq(SysConversionJob::getState, "DONE")
                .isNotNull(SysConversionJob::getOutputFileId)
                .orderByDesc(SysConversionJob::getId)
                .last("LIMIT 1"));
        if (job == null) {
            throw BizException.of(ErrorCode.DOC_PREVIEW_NOT_READY,
                    "该版本还是 " + file.getFileExt().toUpperCase() + " 原件、且没有可用的 PDF 产物，"
                            + "生成不了带水印的打印件。请先预览一次触发转换（或等转换任务完成）再取件");
        }
        return vaultFileService.require(job.getOutputFileId());
    }

    @Override
    public PrintRequestVO get(Long id) {
        return toVO(requirePrint(id));
    }

    @Override
    public List<PrintRequestVO> list(String state, Long docRevisionId) {
        long tenantId = TenantContext.get();
        var q = Wrappers.<DocPrintRequest>lambdaQuery()
                .eq(DocPrintRequest::getTenantId, tenantId)
                .eq(state != null && !state.isBlank(), DocPrintRequest::getState, state)
                .eq(docRevisionId != null, DocPrintRequest::getDocRevisionId, docRevisionId)
                .orderByDesc(DocPrintRequest::getId);
        return printMapper.selectList(q).stream().map(this::toVO).toList();
    }

    @Override
    public List<PrintRequestVO> mine() {
        long tenantId = TenantContext.get();
        return printMapper.selectList(Wrappers.<DocPrintRequest>lambdaQuery()
                .eq(DocPrintRequest::getTenantId, tenantId)
                .eq(DocPrintRequest::getApplyUserId, UserContext.get())
                .orderByDesc(DocPrintRequest::getId)).stream().map(this::toVO).toList();
    }

    // ---------------- 内部 ----------------

    private DocPrintRequest requirePrint(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.PRINT_NOT_FOUND, "打印申请 id 不能为空");
        }
        DocPrintRequest e = printMapper.selectById(id);
        if (e == null || !Objects.equals(e.getTenantId(), TenantContext.get())) {
            throw BizException.of(ErrorCode.PRINT_NOT_FOUND, "打印申请单不存在：" + id);
        }
        return e;
    }

    private DocRevision requireRevision(Long id) {
        if (id == null) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "必须指定具体的文档版本");
        }
        DocRevision r = revisionMapper.selectById(id);
        if (r == null || !Objects.equals(r.getDeletedAt(), 0L)) {
            throw BizException.of(ErrorCode.DOC_NOT_FOUND, "文档版本不存在：" + id);
        }
        return r;
    }

    /** Builds the view, including how many copies may still be printed. */
    private PrintRequestVO toVO(DocPrintRequest e) {
        DocRevision rev = e.getDocRevisionId() == null ? null : revisionMapper.selectById(e.getDocRevisionId());
        Doc doc = rev == null ? null : docMapper.selectById(rev.getDocId());
        Integer remaining = null;
        if (e.getMaxCopies() != null) {
            remaining = Math.max(0, e.getMaxCopies() - (e.getPrintedCopies() == null ? 0 : e.getPrintedCopies()));
        }
        return new PrintRequestVO(
                str(e.getId()), e.getReqNo(), str(e.getDocRevisionId()),
                str(e.getPolicyId()), e.getPolicyId() == null ? null : policyCodeOf(e.getPolicyId()),
                e.getRequestedCopies(), e.getPrintedCopies(), e.getMaxCopies(), remaining,
                e.getState(), e.getWatermarkApplied(),
                P_PENDING.equals(e.getState()),
                str(e.getApplyUserId()), e.getApplyUserId() == null ? null : displayName(e.getApplyUserId()),
                str(e.getApprovedBy()), e.getApprovedAt(), e.getPurpose(),
                doc == null ? null : doc.getDocNumber(),
                doc == null ? null : doc.getName(),
                rev == null ? null : rev.getRevision(),
                e.getCreatedAt(),
                str(e.getPrintFileId()));
    }

    private String policyCodeOf(Long policyId) {
        MdAccessPolicy p = policyMapper.selectById(policyId);
        return p == null ? null : p.getPolicyCode();
    }

    private String displayName(Long userId) {
        SysUser u = userMapper.selectById(userId);
        if (u == null) {
            return "#" + userId;
        }
        return u.getDisplayName() != null ? u.getDisplayName() : u.getUsername();
    }

    private static Long parseId(String v) {
        return StringUtils.hasText(v) ? Long.valueOf(v.trim()) : null;
    }

    private static Integer intOf(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private static Boolean boolOf(Object v) {
        return v instanceof Boolean b ? b : null;
    }

    private static String str(Long v) {
        return v == null ? null : String.valueOf(v);
    }
}
