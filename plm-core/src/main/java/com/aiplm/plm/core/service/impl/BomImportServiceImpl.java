package com.aiplm.plm.core.service.impl;

import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.domain.MdClassification;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.MdIba;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.domain.MdUnit;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.enums.LifecycleState;
import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.SysImportError;
import com.aiplm.plm.core.domain.SysImportJob;
import com.aiplm.plm.core.domain.SysImportTemplate;
import com.aiplm.plm.core.domain.VaultFile;
import com.aiplm.plm.core.dto.AddBomLineCmd;
import com.aiplm.plm.core.dto.BomLineVO;
import com.aiplm.plm.core.dto.CreatePartCmd;
import com.aiplm.plm.core.dto.CreateStructureCmd;
import com.aiplm.plm.core.dto.ImportErrorVO;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.dto.ImportPreviewVO;
import com.aiplm.plm.core.dto.ImportResultVO;
import com.aiplm.plm.core.dto.ImportTreeNodeVO;
import com.aiplm.plm.core.dto.SaveObjectRefCmd;
import com.aiplm.plm.core.iba.IbaProjection;
import com.aiplm.plm.core.imports.ExcelReader;
import com.aiplm.plm.core.imports.ImportTemplate;
import com.aiplm.plm.core.imports.RuleExpr;
import com.aiplm.plm.core.mapper.MdIbaMapper;
import com.aiplm.plm.core.mapper.MdClassificationMapper;
import com.aiplm.plm.core.mapper.MdTypeDefinitionMapper;
import com.aiplm.plm.core.mapper.MdUnitMapper;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.mapper.SysImportErrorMapper;
import com.aiplm.plm.core.mapper.SysImportJobMapper;
import com.aiplm.plm.core.mapper.SysImportTemplateMapper;
import com.aiplm.plm.core.mapper.MdLifecycleStateMapper;
import com.aiplm.plm.core.service.BomClosureService;
import com.aiplm.plm.core.service.BomImportService;
import com.aiplm.plm.core.service.BomStructureService;
import com.aiplm.plm.core.service.BomTreeService;
import com.aiplm.plm.core.service.CapabilityService;
import com.aiplm.plm.core.service.DupRuleService;
import com.aiplm.plm.core.service.MdDictService;
import com.aiplm.plm.core.service.ObjectRefService;
import com.aiplm.plm.core.service.PartService;
import com.aiplm.plm.core.service.VaultFileService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import static com.aiplm.plm.core.service.AuditService.kv;

/**
 * Two-phase BOM import: the preview validates every row and reports all errors, then the commit
 * writes everything in one transaction. Columns and rules come from the template, not from code.
 */
@Service
public class BomImportServiceImpl implements BomImportService {

    private static final Logger log = LoggerFactory.getLogger(BomImportServiceImpl.class);

    /** 能力门：导入本身也是能力（BOM_IMPORT_EXCEL），关掉它导入入口就整体不可用 */
    private static final String CAP_IMPORT = "BOM_IMPORT_EXCEL";
    private static final String CAP_AUTO_NUMBER = "MD_BATCH_IMPORT";
    private static final String CAP_PROCESS_REF = "PROCESS_REF";

    /** 断言表达式开头的标识符；用于把规则报错落到具体列上 */
    private static final Pattern FIRST_IDENT = Pattern.compile("^\\s*([A-Za-z_][A-Za-z0-9_]*)");

    /** 断言里这些开头是"函数名"不是字段名，不能当列名用 */
    private static final java.util.Set<String> NON_FIELD_HEADS = java.util.Set.of(
            "inSet", "prefixIn", "unique", "not", "len", "equalsParentLevel", "true", "false");

    private static final String ST_READY = "READY";
    private static final String ST_COMMITTING = "COMMITTING";
    private static final String ST_DONE = "DONE";
    private static final String ST_FAILED = "FAILED";

    private final SysImportTemplateMapper templateMapper;
    private final SysImportJobMapper jobMapper;
    private final SysImportErrorMapper errorMapper;
    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;
    private final MdTypeDefinitionMapper typeMapper;
    private final MdDictService dictService;
    private final MdUnitMapper unitMapper;
    private final MdIbaMapper ibaMapper;
    private final VaultFileService vaultFileService;
    private final PartService partService;
    private final BomStructureService structureService;
    private final BomTreeService treeService;
    private final BomClosureService closureService;
    private final ObjectRefService objectRefService;
    private final CapabilityService capabilityService;
    private final ObjectMapper objectMapper;
    private final AclService aclService;
    private final AuditService auditService;
    private final MdLifecycleStateMapper lifecycleStateMapper;
    private final MdClassificationMapper classificationMapper;
    private final DupRuleService dupRuleService;
    /** More notes than this about suspected duplicates would hide the other notes */
    private static final int MAX_DUP_NOTES = 20;
    /** Runs in its own transaction, so what it writes survives a rollback of the caller. */
    private final TransactionTemplate independentTx;

    public BomImportServiceImpl(SysImportTemplateMapper templateMapper,
                                SysImportJobMapper jobMapper,
                                SysImportErrorMapper errorMapper,
                                PartMapper partMapper,
                                PartRevisionMapper revisionMapper,
                                MdTypeDefinitionMapper typeMapper,
                                MdDictService dictService,
                                MdUnitMapper unitMapper,
                                MdIbaMapper ibaMapper,
                                VaultFileService vaultFileService,
                                PartService partService,
                                BomStructureService structureService,
                                BomTreeService treeService,
                                BomClosureService closureService,
                                ObjectRefService objectRefService,
                                CapabilityService capabilityService,
                                ObjectMapper objectMapper,
                                AclService aclService,
                                AuditService auditService,
                                MdLifecycleStateMapper lifecycleStateMapper,
                                MdClassificationMapper classificationMapper,
                                DupRuleService dupRuleService,
                                PlatformTransactionManager txManager) {
        this.templateMapper = templateMapper;
        this.jobMapper = jobMapper;
        this.errorMapper = errorMapper;
        this.partMapper = partMapper;
        this.revisionMapper = revisionMapper;
        this.typeMapper = typeMapper;
        this.dictService = dictService;
        this.unitMapper = unitMapper;
        this.ibaMapper = ibaMapper;
        this.vaultFileService = vaultFileService;
        this.partService = partService;
        this.structureService = structureService;
        this.treeService = treeService;
        this.closureService = closureService;
        this.objectRefService = objectRefService;
        this.capabilityService = capabilityService;
        this.objectMapper = objectMapper;
        this.aclService = aclService;
        this.auditService = auditService;
        this.lifecycleStateMapper = lifecycleStateMapper;
        this.classificationMapper = classificationMapper;
        this.dupRuleService = dupRuleService;
        this.independentTx = new TransactionTemplate(txManager);
        this.independentTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ==================================================================
    // 第一阶段：校验
    // ==================================================================

    @Override
    public ImportPreviewVO preview(String tplCode, byte[] xlsx, boolean autoNumber) {
        return preview(tplCode, xlsx, autoNumber, null);
    }

    @Override
    public ImportTemplate templateOf(String tplCode) {
        return loadTemplate(tplCode, TenantContext.get());
    }

    @Override
    public ImportPreviewVO preview(String tplCode, byte[] xlsx, boolean autoNumber, Map<String, String> colToField) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        capabilityService.requireEffective(CAP_IMPORT);
        if (autoNumber) {
            // 自动发号是独立能力：两扇门分开关，"能导入但禁止自动发号"是真实运维需求
            capabilityService.requireEffective(CAP_AUTO_NUMBER);
        }
        long tenantId = TenantContext.get();

        ImportTemplate tpl = loadTemplate(tplCode, tenantId);
        assertPartStateKnown(tpl);
        Map<String, String> cols = effectiveColToField(tpl, colToField);

        // 源文件先入 vault：preview 与 commit 之间用户可能关掉浏览器，
        // commit 需要能凭 jobNo 拿回原始字节（内容寻址，同文件重复上传不占第二份空间）
        VaultFile file = vaultFileService.store("import-" + tplCode + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsx, "IMPORT");

        List<Map<String, String>> rawRows = toFieldRows(cols, ExcelReader.read(
                xlsx, tpl.sheetIndex, tpl.headerRow, tpl.dataStartRow, cols));

        SysImportJob job = new SysImportJob();
        job.setTenantId(tenantId);
        job.setJobNo(newJobNo());
        job.setTplCode(tplCode);
        job.setFileId(file.getId());
        job.setMode("VALIDATE_THEN_COMMIT");
        job.setAutoNumber(autoNumber);
        // ★ 映射要跟着任务落库：commit 是第二次请求，那时拿不到"当时传的映射参数"。
        //   不存就会退回模板默认映射 —— 表现是"预览全绿、提交时必填列全空"，
        //   而 total_rows 还是对的，看上去像文件坏了。
        job.setColMappingJson(colToField == null || colToField.isEmpty() ? null : jsonMap(colToField));
        job.setDeletedAt(0L);
        job.setCreatedBy(UserContext.get());
        job.setSubmittedAt(LocalDateTime.now());
        jobMapper.insert(job);

        ValidationOut out = validate(tpl, rawRows, autoNumber);
        persistErrors(job.getId(), out.errors());
        persistTreeMarkers(job, rawRows, out);

        job.setTotalRows(rawRows.size());
        job.setOkRows(rawRows.size() - errorRowCount(out.errors()));
        job.setErrorRows(errorRowCount(out.errors()));
        job.setState(out.errors().isEmpty() ? ST_READY : ST_FAILED);
        job.setFinishedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        List<String> notes = new ArrayList<>(out.notes());
        if (!out.errors().isEmpty()) {
            notes.add("共 " + out.errors().size() + " 处错误，已全部列出（两阶段导入不在第一个错误处停下）；"
                    + "业务表未做任何写入。修正后请重新上传，生成新任务");
        } else {
            // Only released parts may have a BOM, so new parents created with any other state make
            // the commit fail. Say so now instead of letting a "valid" file be rejected later.
            long blockedParents = tpl.buildBom && !LifecycleState.RELEASED.equalsIgnoreCase(tpl.partStateOnCreate)
                    ? out.rows().stream().map(r -> r.parent).filter(p -> p != null && p.part == null).distinct().count()
                    : 0;
            notes.add(blockedParents == 0
                    ? "校验全部通过，可提交。提交时将重新校验一遍（防止这期间模板或物料库发生变化）"
                    : "内容校验通过，但提交会被拒绝：有 " + blockedParents + " 个父件是新物料，而模板把新物料建成 "
                    + tpl.partStateOnCreate + "，只有已发布（RELEASED）的物料才能建 BOM。请先导入并发布父件，"
                    + "或在导入模板的默认值里设置 partStateOnCreate 为 RELEASED");
        }

        return new ImportPreviewVO(job.getJobNo(), tplCode, tplName(tplCode, tenantId),
                rawRows.size(), job.getOkRows(), job.getErrorRows(), job.getState(),
                out.errors(), buildTreePreview(tpl, rawRows, out), notes, true);
    }

    @Override
    public ImportPreviewVO job(String jobNo) {
        SysImportJob job = requireJob(jobNo);
        List<ImportErrorVO> errors = listErrors(job.getId());
        return new ImportPreviewVO(job.getJobNo(), job.getTplCode(), tplName(job.getTplCode(), job.getTenantId()),
                job.getTotalRows(), job.getOkRows(), job.getErrorRows(), job.getState(),
                errors, null,
                List.of("树形预览只在 preview 响应里返回；此接口用于事后查错误清单"), true);
    }

    // ==================================================================
    // 第二阶段：提交
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ImportResultVO commit(String jobNo) {
        try (var scope = auditService.scope()) {
            ImportResultVO r = doCommit(jobNo);
            // 内层的建件 / 建结构 / 加行都在本作用域里，被抑制：一次导入 = 一条审计
            auditService.human("IMPORT_COMMIT", AclTargets.BOM, r.structureId(), jobNo,
                    kv("tplCode", r.tplCode(), "totalRows", r.totalRows(),
                            "createdParts", r.createdParts(), "createdLines", r.createdLines(),
                            "stateOnCreateRows", r.stateOnCreateRows()));
            return r;
        }
    }

    /**
     * Imports a validated job. The file is validated again because data may have changed since the
     * preview. Parts, structures, lines and attributes are written in one transaction, so a failure
     * leaves nothing behind.
     */
    private ImportResultVO doCommit(String jobNo) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        capabilityService.requireEffective(CAP_IMPORT);
        long tenantId = TenantContext.get();
        SysImportJob job = requireJob(jobNo);

        // 只接受"校验全绿"的任务。FAILED 的任务不能提交 ——
        // 否则"一次列出全部错误"就退化成了"看一眼报告强行入库"
        if (!ST_READY.equalsIgnoreCase(job.getState())) {
            throw BizException.of(ErrorCode.IMPORT_JOB_STATE_INVALID,
                    "任务 " + jobNo + " 状态为 " + job.getState() + "，只有 " + ST_READY + "（校验全绿）才能提交");
        }

        ImportTemplate tpl = loadTemplate(job.getTplCode(), tenantId);
        assertPartStateKnown(tpl);
        byte[] xlsx = vaultFileService.read(job.getFileId());
        Map<String, String> cols = effectiveColToField(tpl, readColMapping(job.getColMappingJson()));
        List<Map<String, String>> rawRows = toFieldRows(cols, ExcelReader.read(
                xlsx, tpl.sheetIndex, tpl.headerRow, tpl.dataStartRow, cols));

        // ★ 重新校验，不信任 preview 的结论：
        // preview 到 commit 之间，模板可能被改、编码可能被别人注册、
        // 已存在的物料可能被删。零残留靠的就是"提交前再验一遍 + 事务"。
        ValidationOut out = validate(tpl, rawRows, Boolean.TRUE.equals(job.getAutoNumber()));
        if (!out.errors().isEmpty()) {
            job.setErrorRows(errorRowCount(out.errors()));
            job.setOkRows(rawRows.size() - errorRowCount(out.errors()));
            job.setState(ST_FAILED);
            job.setFinishedAt(LocalDateTime.now());
            // The exception below rolls back this transaction. The new error list and the FAILED state
            // are what the user is told to look at, so they are committed separately.
            independentTx.executeWithoutResult(status -> {
                persistErrors(job.getId(), out.errors());
                jobMapper.updateById(job);
            });
            throw BizException.of(ErrorCode.IMPORT_HAS_ERRORS,
                    "提交前复查发现 " + out.errors().size() + " 处问题（preview 之后数据或模板发生了变化），已重新生成错误清单");
        }

        // Compare-and-set: of two concurrent commits of the same job only one may proceed,
        // otherwise every BOM line would be imported twice.
        int claimed = jobMapper.update(null, Wrappers.<SysImportJob>lambdaUpdate()
                .eq(SysImportJob::getId, job.getId())
                .eq(SysImportJob::getState, ST_READY)
                .set(SysImportJob::getState, ST_COMMITTING));
        if (claimed == 0) {
            throw BizException.of(ErrorCode.IMPORT_JOB_STATE_INVALID, "任务 " + jobNo + " 正在提交或已提交，请刷新查看结果");
        }
        job.setState(ST_COMMITTING);

        // ---- 落库 ----
        MdTypeDefinition type = requireType(tpl.typeCode, tenantId);
        boolean refEnabled = capabilityService.isEffective(CAP_PROCESS_REF);
        List<String> notes = new ArrayList<>();

        // 按模板状态落库的行数（收尾审计用：不记数的话"为什么这批件是已发布"无从追溯）。
        // ★ 必须是局部变量：本类是单例，字段会被并发的第二次导入改掉
        int importedStateRows = 0;
        int createdParts = 0;
        int updatedParts = 0;
        int createdLines = 0;
        int generatedCount = 0;
        Long rootStructureId = null;
        Long rootRevisionId = null;

        // 结构头缓存：同一父件大版本下 openOrCreate 只该发生一次
        Map<Long, Long> structureByRevision = new HashMap<>();
        // ★ 待加行按**结构**分组收集，循环结束后每棵树批量插一次。
        //   不逐行调 addLine：那个方法每行都会全量刷新计数器 + 做环检测，
        //   3000 行会退化成 O(n²)（实测 284 秒），而且长事务把导入任务行锁住几分钟。
        Map<Long, List<AddBomLineCmd>> linesByStructure = new LinkedHashMap<>();
        Map<Long, List<RowCtx>> rowsByStructure = new LinkedHashMap<>();

        for (RowCtx ctx : out.rows()) {
            boolean isNew = ctx.part == null;
            Part part = ensurePart(tpl, ctx, type);
            if (isNew) {
                createdParts++;
                if (ctx.generatedNumber) {
                    generatedCount++;
                }
            } else {
                updatedParts++;
            }

            PartRevision revision = resolveRevision(ctx, part, tenantId);
            if (isNew) {
                // ★ 模板声明了落库状态就在这里兑现 —— 必须**在建结构之前**：
                //   建结构要过 20022（父件已发布），加行要过 20021（子件已发布），
                //   两道闸门都在下面几行，放到循环外统一改会全部撞上。
                if (applyImportedState(revision, tpl.partStateOnCreate)) {
                    importedStateRows++;
                }
            }
            // ★ 回填：子行建 BOM 时要用"父件的大版本 id"去定位/创建结构头。
            //   不回填的话 ctx.parent.revisionId 恒为 null（validate 只在"物料已存在"时赋值），
            //   而导入的绝大多数行都是新建物料 —— 于是第 2 行就报"大版本 id 不能为空"。
            ctx.revisionId = revision.getId();

            if (ctx.isRoot) {
                rootRevisionId = revision.getId();
                rootStructureId = structureByRevision.computeIfAbsent(revision.getId(),
                        rid -> structureService.openOrCreate(new CreateStructureCmd(
                                rid, tpl.viewCode, "IMPORT", job.getJobNo(), null, null)).id());
                continue;
            }

            RowCtx parent = ctx.parent;
            if (parent == null) {
                // 校验阶段本应已用 PARENT_NOT_FOUND 挡住（父件先于子件出现，或 G 列给层级）。
                // 这里兜底只为"把 NPE 变成一条能照着改的提示" ——
                // 走到这里说明解析层与提交层的判断不一致，属于 bug，但用户不该看到 500。
                throw BizException.of(ErrorCode.IMPORT_HAS_ERRORS,
                        "第 " + ctx.rowNo + " 行找不到父件，无法建 BOM："
                                + "请确认父项编码与父项版本正确，且父件所在行排在子件之前");
            }
            Long parentStructureId = structureByRevision.computeIfAbsent(parent.revisionId,
                    rid -> structureService.openOrCreate(new CreateStructureCmd(
                            rid, tpl.viewCode, "IMPORT", job.getJobNo(), null, null)).id());

            linesByStructure.computeIfAbsent(parentStructureId, k -> new ArrayList<>())
                    .add(new AddBomLineCmd(
                            parentStructureId,
                            ctx.seqNo,
                            part.getId(),
                            revision.getId(),
                            ctx.quantity,
                            ctx.unit,
                            null, null, null,
                            "PHANTOM".equals(ctx.resolved.get("partSourceType")),
                            null,
                            ctx.raw.get("remark")));
            rowsByStructure.computeIfAbsent(parentStructureId, k -> new ArrayList<>()).add(ctx);
        }

        // ---- 每棵树批量落行，再把行 id 按序发回各自的行上下文 ----
        for (Map.Entry<Long, List<AddBomLineCmd>> e : linesByStructure.entrySet()) {
            List<Long> ids = treeService.addLinesBulk(e.getKey(), e.getValue());
            List<RowCtx> rs = rowsByStructure.get(e.getKey());
            for (int i = 0; i < ids.size(); i++) {
                rs.get(i).lineId = ids.get(i);
            }
            createdLines += ids.size();
        }

        // ---- 工艺路线引用（放在批量插行之后，因为要用新行 id） ----
        // PROCESS_REF 没启用就记 note，不硬挂 ——
        // 引用位数据在没有能力开关护航时会变成"看得到点不开"的死链接
        for (RowCtx ctx : out.rows()) {
            if (ctx.lineId == null) {
                continue;
            }
            String route = trimToNull(ctx.raw.get("processRoute"));
            if (route == null) {
                continue;
            }
            if (refEnabled) {
                ImportTemplate.RefBinding rb = tpl.refMap.get("processRoute");
                objectRefService.save(new SaveObjectRefCmd(
                        "BOM_LINE", ctx.lineId,
                        rb == null ? "CAPP" : rb.domain(),
                        rb == null ? "PROCESS_ROUTE" : rb.refType(),
                        route, null, null, null,
                        Boolean.TRUE, 0, "BOM 导入自动挂接"));
            } else {
                notes.add("第 " + ctx.rowNo + " 行有工艺路线 " + route
                        + "，但 PROCESS_REF 能力未启用，未挂引用（启用后可重新导入或手工补挂）");
            }
        }

        // 最后一道闸：导入产出的树必须无环。按构造父件先于子件出现，环本不可能，
        // 但"不可能"要靠断言兜底而不是靠自信 —— 真出现环说明解析层有 bug，
        // 这时整体回滚比带着环上线好得多
        if (rootStructureId != null) {
            List<String> cycles = closureService.detectCycles(rootStructureId);
            if (cycles != null && !cycles.isEmpty()) {
                throw BizException.of(ErrorCode.BOM_CYCLE_DETECTED,
                        "导入结果检测到环：" + String.join("；", cycles) + "。已整体回滚，请检查层级列");
            }
        }

        job.setState(ST_DONE);
        job.setGeneratedCount(generatedCount);
        job.setRootPartRevisionId(rootRevisionId);
        job.setResultJson("{\"createdParts\":" + createdParts
                + ",\"updatedParts\":" + updatedParts
                + ",\"createdLines\":" + createdLines + "}");
        job.setFinishedAt(LocalDateTime.now());
        jobMapper.updateById(job);

        if (rootStructureId != null) {
            notes.add("导入完成：新建物料 " + createdParts + "（自动发号 " + generatedCount + "），"
                    + "复用已有物料 " + updatedParts + "，BOM 行 " + createdLines);
        }
        return new ImportResultVO(job.getJobNo(), job.getTplCode(), ST_DONE, rawRows.size(),
                createdParts, createdLines, generatedCount, updatedParts, importedStateRows,
                rootStructureId, rootRevisionId, List.of(), notes);
    }

    // ==================================================================
    // 校验引擎
    // ==================================================================

    /** 一行的解析上下文：校验结论在这里攒，提交阶段直接消费，不重复解析 */
    private static final class RowCtx {
        int rowNo;
        Map<String, String> raw = new LinkedHashMap<>();
        Map<String, Object> resolved = new LinkedHashMap<>();
        RowCtx parent;          // 文件内的父行（root 行为 null）
        boolean isRoot;
        int level;
        BigDecimal quantity;
        String unit;
        String seqNo;
        Part part;              // 已存在的物料（新物料为 null）
        Long revisionId;        // 已存在物料时：目标大版本 id
        Long lineId;            // 批量落行后按序回填的 BOM 行 id（挂引用要用）
        PartRevision revision;  // 本事务刚建出来的大版本（避免再查一次 latest）
        boolean generatedNumber;

    }

    private record ValidationOut(List<ImportErrorVO> errors, List<RowCtx> rows, List<String> notes) {
    }

    /**
     * ★ 列字母 → 字段名 的一次性归一化（读取边界，只此一处）。
     *
     * <p>{@link ExcelReader} 返回的是「列字母 → 文本」（键为 A/B/C…），
     * 因为「哪一列对应哪个字段」由模板数据 {@code columns_json} 决定、客户可改；
     * 而下游 validate / commit / 树预览 通篇按<b>字段名</b>取值
     * （{@code raw.get("partNumber")}、{@code raw.get(col.field())}）。
     *
     * <p>两边必须在读取边界对齐一次。漏了这一步不会报错、也不会崩，
     * 症状是「文件明明读进来 300 行，每一行的所有必填列都报空」——
     * 因为 {@code raw.get("clsCode")} 在一个键为 {@code "A"} 的 map 里永远是 null，
     * 而 total_rows 又是对的（行数来自 Excel 的行对象，与映射无关），
     * 所以看上去像"文件没读进来"，实际是"读进来了没改名"。
     *
     * <p>为什么不塞进 {@link ExcelReader}：读取器只认列，不该知道业务字段名；
     * 同时握着"列"和"字段"两边的只有模板，所以对齐落在模板的消费者这一侧。
     */
    /**
     * 本次实际使用的「列字母 → 字段」。覆盖映射为空则用模板默认 —— 既有行为一字不变。
     *
     * <p>覆盖映射只<b>改字段名</b>，不动列字母集合：读取范围由传进来的键决定，
     * 校验规则（必填、正则、跨字段）也全部按字段名走，所以覆盖是安全的。
     */
    private static Map<String, String> effectiveColToField(ImportTemplate tpl, Map<String, String> override) {
        if (override == null || override.isEmpty()) {
            return tpl.colToField();
        }
        Map<String, String> m = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : override.entrySet()) {
            m.put(e.getKey().toUpperCase(Locale.ROOT), e.getValue());
        }
        return m;
    }

    private String jsonMap(Map<String, String> m) {
        try {
            return objectMapper.writeValueAsString(new TreeMap<>(m));
        } catch (Exception e) {
            throw new IllegalStateException("列映射序列化失败：" + e.getMessage(), e);
        }
    }

    private Map<String, String> readColMapping(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> m = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructMapType(TreeMap.class, String.class, String.class));
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            // 库里的映射坏了就退回模板默认，并说清楚 —— 静默退回会让"为什么提交结果和预览不一样"无从查起
            log.error("导入任务 {} 的列映射无法解析：{}", json, e.getMessage());
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND,
                    "该任务保存的列映射无法解析，请重新上传文件（映射内容：" + json + "）");
        }
    }

    private static List<Map<String, String>> toFieldRows(Map<String, String> colToField,
                                                         List<Map<String, String>> byCol) {
        List<Map<String, String>> out = new ArrayList<>(byCol.size());
        for (Map<String, String> r : byCol) {
            Map<String, String> m = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : colToField.entrySet()) {
                m.put(e.getValue(), r.get(e.getKey().toUpperCase(Locale.ROOT)));
            }
            // 行号必须带过去：报错里的"第 N 行"、以及按 Excel 行号回显都靠它，丢了就变成"第 0 行"
            m.put(ExcelReader.ROW_NO_KEY, r.get(ExcelReader.ROW_NO_KEY));
            out.add(m);
        }
        return out;
    }

    /**
     * Validates all rows and collects every error instead of stopping at the first. Also resolves
     * dictionary values, existing parts and parent rows for the commit step.
     */
    private ValidationOut validate(ImportTemplate tpl, List<Map<String, String>> rawRows, boolean autoNumber) {
        long tenantId = TenantContext.get();
        List<ImportErrorVO> errors = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        DictResolver dicts = new DictResolver(dictService, unitMapper, objectMapper);

        // 模板 ibaMap 里用到的属性定义，一次查完（校验要用 constraints_json 验枚举/范围/正则）
        Map<String, MdIba> ibaDefs = new HashMap<>();
        if (!tpl.ibaMap.isEmpty()) {
            List<MdIba> defs = ibaMapper.selectList(Wrappers.<MdIba>lambdaQuery()
                    .eq(MdIba::getTenantId, tenantId)
                    .eq(MdIba::getDeletedAt, 0L)
                    .in(MdIba::getIbaCode, new ArrayList<>(new LinkedHashSet<>(tpl.ibaMap.values()))));
            for (MdIba d : defs) {
                ibaDefs.put(d.getIbaCode(), d);
            }
        }

        // env 里放字典集合（inSet 用）。REVISION 是 R-05 的写法，字典名是 REVISION_SET —— 在这里对齐一次
        Map<String, Object> dictEnv = new HashMap<>();
        for (String type : dicts.loadedTypes()) {
            dictEnv.put("dict$" + type, dicts.codesOf(type));
        }
        dictEnv.put("dict$REVISION", dicts.codesOf("REVISION_SET"));

        // 文件内父件索引：partNumber|partRevision -> 行号（父件必须先出现）
        Map<String, RowCtx> byNumberRev = new LinkedHashMap<>();
        // 同父判重：parentKey -> 首次出现的行号
        Map<String, Integer> sameParentSeen = new LinkedHashMap<>();

        // 已存在物料（编码 → 实体），一次批量查出，不在循环里逐行查库
        Set<String> numbers = new HashSet<>();
        for (Map<String, String> r : rawRows) {
            String n = trimToNull(r.get("partNumber"));
            if (n != null) {
                numbers.add(n);
            }
        }
        Map<String, Part> existing = loadExistingParts(numbers, tenantId);

        List<RowCtx> rows = new ArrayList<>();

        for (Map<String, String> raw : rawRows) {
            RowCtx ctx = new RowCtx();
            ctx.rowNo = Integer.parseInt(raw.getOrDefault(ExcelReader.ROW_NO_KEY, "0"));
            ctx.raw = raw;
            rows.add(ctx);

            // ---- 列级：required / 字典绑定 / DEFAULT: 填充 ----
            for (ImportTemplate.Column col : tpl.columns) {
                String v = trimToNull(raw.get(col.field()));
                if (v == null) {
                    if (col.required()) {
                        errors.add(err(ctx.rowNo, col.col(), col.field(), "REQUIRED",
                                "第 " + ctx.rowNo + " 行的「" + nvl(col.label(), col.field()) + "」不能为空", null));
                    } else if (col.rule() != null && col.rule().startsWith("DEFAULT:")) {
                        ctx.resolved.put(col.field(), col.rule().substring("DEFAULT:".length()));
                    }
                    continue;
                }
                String dictType = tpl.dictBind.get(col.field());
                if (dictType != null) {
                    String code = dicts.resolve(dictType, v);
                    if (code == null) {
                        errors.add(err(ctx.rowNo, col.col(), col.field(), "IN_DICT",
                                "第 " + ctx.rowNo + " 行的「" + nvl(col.label(), col.field())
                                        + "」取值「" + v + "」不在字典 " + dictType + " 的取值范围内", v));
                    } else {
                        ctx.resolved.put(col.field(), code);
                    }
                } else {
                    ctx.resolved.put(col.field(), v);
                }
            }

            // ---- IBA 取值合法性（枚举 / 范围 / 正则） ----
            // ★ 必须在**校验阶段**做。这些约束由 md_iba.constraints_json 决定，
            //   而提交阶段是直接写库的：不在预览时拦住，用户会先看到"预览全绿(READY)"、
            //   再看到"提交失败"，两阶段导入的承诺（一次列全错误、库中零残留）就破了。
            //   规则不另写一份 —— 直接复用 IbaProjection.project(...)，与写入路径同源。
            //   取值口径也要和提交阶段一致：resolved 优先，没有则用原文
            //   （与 ensurePart 里的 attributes 组装保持一致，否则会出现"校验说合法、提交说非法"）。
            for (Map.Entry<String, String> im : tpl.ibaMap.entrySet()) {
                MdIba def = ibaDefs.get(im.getValue());
                String rawV = trimToNull(raw.get(im.getKey()));
                if (def == null || rawV == null) {
                    continue;
                }
                Object iv = ctx.resolved.getOrDefault(im.getKey(), rawV);
                try {
                    IbaProjection.project(def.getDataType(), iv, def.getConstraintsJson(),
                            false, objectMapper);
                } catch (Exception e) {
                    errors.add(err(ctx.rowNo, tpl.fieldToCol().get(im.getKey()), im.getKey(),
                            "IBA_INVALID",
                            "第 " + ctx.rowNo + " 行的「" + nvl(def.getName(), im.getValue())
                                    + "」取值不合法：" + e.getMessage(), rawV));
                }
            }

            // ---- 编码：空 + 自动发号 → 标记；空 + 不发号 → 报错 ----
            String number = trimToNull(raw.get("partNumber"));
            if (number == null) {
                if (autoNumber) {
                    ctx.generatedNumber = true;
                    notes.add("第 " + ctx.rowNo + " 行编码为空，提交时将自动发号");
                } else {
                    errors.add(err(ctx.rowNo, tpl.fieldToCol().get("partNumber"), "partNumber",
                            "AUTO_NUMBER",
                            "第 " + ctx.rowNo + " 行编码为空且未开启自动发号；来图制造场景请在导入时勾选自动发号", null));
                }
            } else {
                ctx.part = existing.get(number);
            }

            // ---- 父件定位 ----
            String parentCode = trimToNull(raw.get("parentCode"));
            String parentRev = trimToNull(raw.get("parentRevision"));
            Integer levelNo = parseIntOrNull(raw.get("levelNo"));
            if (parentCode != null && "root".equalsIgnoreCase(parentCode.trim())) {
                ctx.isRoot = true;
                ctx.level = levelNo == null ? 1 : levelNo;
            } else {
                RowCtx p = parentCode == null ? null : byNumberRev.get(parentCode + "|" + parentRev);
                if (p == null && levelNo != null && levelNo > 1) {
                    // ★ 空编码导入的回退路径：整份文件都没有物料编码时（来图制造、
                    //   新料首次导入），层级列是**唯一的**结构信息。
                    //   层级列可用来恢复父子关系，
                    //   所以这里按"最近的上一层行"认父，而不是报错。
                    //   只在按编码找不到时才走这条路：编码存在时编码优先，
                    //   否则"某行编码写错但层级对"会静默挂到别人下面。
                    p = lastAtLevel(rows, levelNo - 1);
                }
                // Commit cannot attach a row without a parent row in this file, so report it here:
                // a preview that says READY must not fail later on the same data.
                if (p == null && parentCode != null) {
                    errors.add(err(ctx.rowNo, tpl.fieldToCol().get("parentCode"), "parentCode",
                            "PARENT_NOT_FOUND",
                            "第 " + ctx.rowNo + " 行的父项 " + parentCode + "/" + nvl(parentRev, "")
                                    + " 在它之前的行里不存在，按层级也找不到上一层的行"
                                    + "（BOM 导入要求父件先于子件出现）", parentCode));
                }
                ctx.parent = p;
                ctx.level = levelNo != null ? levelNo : (p == null ? 1 : p.level + 1);
            }
            if (number != null) {
                byNumberRev.putIfAbsent(number + "|" + trimToNull(raw.get("partRevision")), ctx);
            }

            // ---- 数量 / 单位 / 序号（提交阶段要用的派生值） ----
            String qtyRaw = trimToNull(raw.get("nodeQty"));
            ctx.quantity = parseDecimalOr(qtyRaw, BigDecimal.ONE);
            // An empty cell means 1. Text that is not a number must not silently become 1 as well.
            if (qtyRaw != null && (parseDecimalOr(qtyRaw, null) == null || ctx.quantity.signum() < 0)) {
                errors.add(err(ctx.rowNo, tpl.fieldToCol().get("nodeQty"), "nodeQty", "QTY_INVALID",
                        "第 " + ctx.rowNo + " 行的用量「" + qtyRaw + "」不是有效的非负数字", qtyRaw));
            }
            ctx.unit = (String) ctx.resolved.get("unit");
            ctx.seqNo = trimToNull(raw.get("seqNo"));

            // ---- 行内 R-xx 规则 ----
            Map<String, Object> env = rulesEnv(ctx, dictEnv);
            // ⚠️ 这里必须显式包 Integer：写成 `ctx.isRoot ? 0 : (ctx.parent == null ? null : ctx.parent.level)`
            // 会因为三元表达式两侧一个是 int、一个是 Integer 而做**二元数值提升**，
            // 于是 null 分支被拆箱 → 父件找不到（正常的报错路径）时抛 NPE 变成 500。
            // 这类 bug 只在"父件缺失"这条路上出现，正常数据永远测不到。
            Object parentLevel = ctx.isRoot ? Integer.valueOf(0)
                    : (ctx.parent == null ? null : Integer.valueOf(ctx.parent.level));
            env.put("parentLevel", parentLevel);
            // 按模板配置的祖先规则执行层级校验，
            // 即**任意祖先**是零件就不能再挂零件 —— 只判直接父件会让
            // 「零件 → 组合 → 零件」这种隔代结构漏网，而它本质上还是"零件下面挂了零件"。
            // 所以这里给两样东西：
            //   ancestorCategory   = 直接父件的种类（旧规则继续可用，语义不变）
            //   ancestorCategories = 自直接父件一路向上的全部祖先种类（供 anyAncestorCategory 判隔代）
            env.put("ancestorCategory", ctx.parent == null ? null : ctx.parent.resolved.get("partCategory"));
            env.put("ancestorCategories", ancestorCategories(ctx));

            String clsCode = trimToNull(raw.get("clsCode"));
            String ownCategory = (String) ctx.resolved.get("partCategory");

            for (ImportTemplate.Rule rule : tpl.rules) {
                if (rule.scope() != null) {
                    continue;   // 跨行规则单独处理
                }
                if (!ruleMatches(rule, ctx, clsCode, ownCategory)) {
                    continue;
                }
                if (rule.whenField() != null) {
                    env.put("__self", ctx.raw.get(rule.whenField()));
                    env.put("len", lengthOf(ctx.raw.get(rule.whenField())));
                    env.put("actualLen", lengthOf(ctx.raw.get(rule.whenField())));
                } else {
                    env.put("__self", null);
                }
                // 版本存在性：引用非首版且物料不存在 → 行内规则表达不了库状态，这里补一道
                if (!RuleExpr.eval(rule.assertExpr(), env)) {
                    errors.add(err(ctx.rowNo, colOf(tpl, rule), fieldOf(rule),
                            rule.code(), fillTemplate(rule.errorTemplate(), env), raw.get(fieldOf(rule))));
                }
            }

            // ---- 数据存在性（模板表达不了库状态，引擎内置） ----
            String revRaw = trimToNull(raw.get("partRevision"));
            String letter = revRaw == null ? null : revisionMap(dicts, revRaw);
            if (revRaw != null && ctx.part == null) {
                // 新建物料只能产 A 版：行声明 11/12/13 且库里没有这个件 → 造不出那个版本
                if (letter != null && !"A".equals(letter)) {
                    errors.add(err(ctx.rowNo, tpl.fieldToCol().get("partRevision"), "partRevision",
                            "REVISION_NOT_FIRST",
                            "第 " + ctx.rowNo + " 行物料 " + number + " 在库中不存在，导入只能创建首版（A），"
                                    + "不能直接创建 " + letter + " 版；请先导入该物料的 A 版", revRaw));
                }
            }
            if (ctx.part != null && letter != null) {
                // 已存在物料：目标大版本必须真的在，并把 id 记下来供提交阶段直接用
                PartRevision target = findRevision(ctx.part.getId(), letter, tenantId);
                if (target == null) {
                    errors.add(err(ctx.rowNo, tpl.fieldToCol().get("partRevision"), "partRevision",
                            "REVISION_MISSING",
                            "第 " + ctx.rowNo + " 行物料 " + number + " 没有 " + letter + " 版", revRaw));
                } else {
                    ctx.revisionId = target.getId();
                }
            }
        }

        // ---- 跨行规则（第二遍：需要全量行上下文） ----
        for (RowCtx ctx : rows) {
            for (ImportTemplate.Rule rule : tpl.rules) {
                if (rule.scope() == null) {
                    continue;
                }
                if ("SAME_PARENT".equals(rule.scope())) {
                    String key = trimToNull(ctx.raw.get("parentCode")) + "|"
                            + trimToNull(ctx.raw.get("parentRevision")) + "|"
                            + trimToNull(ctx.raw.get("partNumber")) + "|"
                            + trimToNull(ctx.raw.get("partRevision"));
                    Integer first = sameParentSeen.putIfAbsent(key, ctx.rowNo);
                    if (first != null && trimToNull(ctx.raw.get("partNumber")) != null) {
                        Map<String, Object> env = rulesEnv(ctx, null);
                        env.put("conflictRow", first);
                        env.put("uniqueKeys$" + bracketOf(rule.assertExpr()), Boolean.TRUE);
                        // 命中冲突 → 断言必失败 → 走统一报错路径
                        if (!RuleExpr.eval(rule.assertExpr(), env)) {
                            errors.add(err(ctx.rowNo, null, "partNumber", rule.code(),
                                    fillTemplate(rule.errorTemplate(), env),
                                    trimToNull(ctx.raw.get("partNumber"))));
                        }
                    }
                } else if ("HIERARCHY".equals(rule.scope())) {
                    Map<String, Object> env = rulesEnv(ctx, null);
                    env.put("ancestorCategory", ctx.parent == null ? null : ctx.parent.resolved.get("partCategory"));
                    // ★ 隔代判定要的祖先链必须在这里也放一份。
                    //   行内 env（上面那个循环）放了，但这个分支是**重新构造** env 的 ——
                    //   漏了这一句，anyAncestorCategory 拿不到祖先链 ⇒
                    //   按"判定不了就放过"返回 false ⇒ not(...) 恒真 ⇒ R-31 一条都不报。
                    //   故障形态极难发现：规则改了、数据改了、自检也绿，只有导入不拦。
                    env.put("ancestorCategories", ancestorCategories(ctx));
                    if (!RuleExpr.eval(rule.assertExpr(), env)) {
                        errors.add(err(ctx.rowNo, null, "partCategory", rule.code(),
                                fillTemplate(rule.errorTemplate(), env),
                                (String) ctx.resolved.get("partCategory")));
                    }
                }
            }
        }

        checkDuplicates(tpl, rows, errors, notes);
        return new ValidationOut(errors, rows, notes);
    }

    /**
     * Applies the duplicate-check rules to the parts this file would create. A blocking rule gives an
     * error, a warning rule a note. Rows with the number of an existing part or of an earlier row reuse
     * that part and are not checked.
     */
    private void checkDuplicates(ImportTemplate tpl, List<RowCtx> rows, List<ImportErrorVO> errors, List<String> notes) {
        MdTypeDefinition type = requireType(tpl.typeCode, TenantContext.get());
        Set<String> seen = new HashSet<>();
        List<RowCtx> fresh = rows.stream().filter(r -> {
            String number = trimToNull(r.raw.get("partNumber"));
            return r.part == null && trimToNull(r.raw.get("name")) != null && (number == null || seen.add(number));
        }).toList();
        List<DupRuleService.Result> results = dupRuleService.findAll(fresh.stream().map(r -> {
            CreatePartCmd c = createCmd(tpl, r, type);
            return new DupRuleService.Candidate(c.name(), c.typeId(), c.classificationId(), c.unit(), c.sourceType(),
                    c.attributes());
        }).toList());
        int warned = 0;
        for (int i = 0; i < fresh.size(); i++) {
            DupRuleService.Result r = results.get(i);
            if (r.matches().isEmpty()) {
                continue;
            }
            RowCtx ctx = fresh.get(i);
            DupRuleService.Match m = r.matches().get(0);
            String msg = "第 " + ctx.rowNo + " 行「" + trimToNull(ctx.raw.get("name")) + "」与"
                    + (m.id() == null ? "本文件前面的一行" : "已有物料 " + m.partNumber() + "（" + m.name() + "）")
                    + "疑似重复（规则「" + r.ruleName() + "」）";
            if (r.blocked()) {
                errors.add(err(ctx.rowNo, tpl.fieldToCol().get("name"), "name", "DUPLICATE", msg,
                        trimToNull(ctx.raw.get("name"))));
            } else if (++warned <= MAX_DUP_NOTES) {
                notes.add(msg);
            }
        }
        if (warned > MAX_DUP_NOTES) {
            notes.add("另有 " + (warned - MAX_DUP_NOTES) + " 行疑似与已有物料重复，未逐条列出");
        }
    }

    /**
     * 找"最近的上一层行"。空编码导入时用它认父。
     *
     * <p>取<b>最近</b>而不是第一个：BOM 表是深度优先铺开的，
     * 同一层的上一行就是这棵子树当前要挂的父件；取第一个会把第 3 个总成下的零件
     * 全挂到第 1 个总成下 —— 树能建出来但是错的，而且看图很难发现。
     */
    private static RowCtx lastAtLevel(List<RowCtx> rows, int level) {
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).level == level && !rows.get(i).isRoot) {
                return rows.get(i);
            }
        }
        return null;
    }

    private static Integer parseIntOrNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether a conditional rule applies to this row (row number, classification and category
     * conditions).
     */
    private boolean ruleMatches(ImportTemplate.Rule rule, RowCtx ctx, String clsCode, String ownCategory) {
        if (rule.whenRowNo() != null && rule.whenRowNo() != ctx.rowNo) {
            return false;
        }
        if (rule.whenField() != null && trimToNull(ctx.raw.get(rule.whenField())) == null) {
            return false;
        }
        if (rule.clsPrefix() != null && (clsCode == null || !clsCode.startsWith(rule.clsPrefix()))) {
            return false;
        }
        if (rule.notPrefix() != null && clsCode != null && clsCode.startsWith(rule.notPrefix())) {
            return false;
        }
        if (rule.partCategory() != null && !rule.partCategory().equals(ownCategory)) {
            return false;
        }
        return true;
    }

    // ==================================================================
    // 提交阶段的物料与版本解析
    // ==================================================================

    /** Returns the part of a row, or creates it with its attributes when it does not exist yet. */
    private Part ensurePart(ImportTemplate tpl, RowCtx ctx, MdTypeDefinition type) {
        if (ctx.part != null) {
            return ctx.part;
        }
        PartDetailVO created = partService.createWithNumber(
                createCmd(tpl, ctx, type), trimToNull(ctx.raw.get("partNumber")));
        Long partId = created.header().id();


        // E1 的落地：material_text 存脏原文（导入通道的真实输入），
        // MATERIAL IBA 已随 createWithNumber 的 saveForIteration 写入归一化值。
        // 两个真相从此只经一个写通道产生，不再漂移
        Part patch = new Part();
        patch.setId(partId);
        patch.setClsCode(trimToNull(ctx.raw.get("clsCode")));
        patch.setPartCategory((String) ctx.resolved.get("partCategory"));
        patch.setDrawingNo(trimToNull(ctx.raw.get("drawingNo")));
        patch.setProdDrawingNo(trimToNull(ctx.raw.get("prodDrawingNo")));
        patch.setMaterialText(trimToNull(ctx.raw.get("materialText")));
        // 这几列都是选填。全空时不能调 updateById：SET 子句为空会直接抛异常，整批导入失败
        if (patch.getClsCode() != null || patch.getPartCategory() != null || patch.getDrawingNo() != null
                || patch.getProdDrawingNo() != null || patch.getMaterialText() != null) {
            partMapper.updateById(patch);
        }

        // 不再 selectById 回查：那一次查询只是把刚写进去的值再读一遍。
        // 单行编辑模式下无所谓，但导入是**批量**场景 —— 3000 行就是 3000 次纯往返，
        // 这类"自己写、自己读回来"是最容易攒出几十秒的地方。
        Part p = new Part();
        p.setId(partId);
        p.setPartNumber(created.header().partNumber());
        p.setName(created.header().name());
        p.setTypeId(created.header().typeId());
        p.setUnit(created.header().unit());
        p.setSourceType(created.header().sourceType());
        p.setClsCode(patch.getClsCode());
        p.setPartCategory(patch.getPartCategory());
        p.setMaterialText(patch.getMaterialText());
        p.setDrawingNo(patch.getDrawingNo());
        p.setProdDrawingNo(patch.getProdDrawingNo());
        ctx.part = p;
        // 创建响应里就带着当前大版本，顺手缓存：resolveRevision 因此不必再查一次 latest
        ctx.revision = created.currentRevision();
        return p;
    }

    /** The part that a row describes. Preview and commit both use it, so they judge the same data. */
    private CreatePartCmd createCmd(ImportTemplate tpl, RowCtx ctx, MdTypeDefinition type) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : tpl.ibaMap.entrySet()) {
            String v = trimToNull(ctx.raw.get(e.getKey()));
            if (v != null) {
                // 字典绑定的字段写解析后的 code（SUPPLY_TYPE → WAREHOUSE），
                // 自由文本写原文 —— IBA 的检索语义建立在 code 上
                Object resolved = ctx.resolved.get(e.getKey());
                attributes.put(e.getValue(), resolved != null ? resolved : v);
            }
        }
        return new CreatePartCmd(
                nvl(trimToNull(ctx.raw.get("name")), "导入物料-第" + ctx.rowNo + "行"),
                type.getId(),
                classificationIdOf(trimToNull(ctx.raw.get("clsCode"))),
                ctx.unit,
                nvl((String) ctx.resolved.get("partSourceType"), "BUY"),
                null, null, null,
                trimToNull(ctx.raw.get("remark")),
                attributes.isEmpty() ? null : attributes);
    }

    /**
     * 分类编码 → 分类 id。导入落完成后零件要走"分类有自己的号段"这条路径，
     * 靠的是 id 而不是编码（库里的关系是 id 建的）。
     *
     * <p>查不到返回 null：**这是如实表达**，不该报错 ——
     * 填了一个不存在的分类编码是另外一条校验规则的事，这里只负责"能不能给出 id"。
     */
    private Long classificationIdOf(String clsCode) {
        if (clsCode == null) {
            return null;
        }
        MdClassification c = classificationMapper.selectOne(Wrappers.<MdClassification>lambdaQuery()
                .eq(MdClassification::getTenantId, TenantContext.get())
                .eq(MdClassification::getClsCode, clsCode)
                .eq(MdClassification::getDeletedAt, 0L)
                .last("LIMIT 1"));
        return c == null ? null : c.getId();
    }

    /**
     * 把导入新建的版本落到模板声明的状态上（默认 INWORK = 不动）。
     *
     * <p>★ 为什么<b>不走</b> {@code partService.changeState}：那条路上有 ACL、闸门、
     * 逐条审计，一次导入要调它 6000 次（3000 件 × 2 步流转），而导入本身已经是
     * 一条 {@code IMPORT_COMMIT} 审计记下的一次人工操作。这里是<b>批量初值</b>，
     * 不是"人逐个审批通过" —— 该由谁签字是模板上 {@code partStateOnCreate} 这一项
     * 回答的问题，答案由客户在配模板时给，不是导入引擎替他猜。
     *
     * <p>★ 只作用于<b>本次导入新建</b>的件：库里已有的件本来就有自己的状态，
     * 改它是改别人的数据，而导入的语义是"补录 BOM"，不是"批量改状态"。
     */
    private boolean applyImportedState(PartRevision revision, String stateCode) {
        if (stateCode == null || stateCode.isBlank()
                || LifecycleState.INWORK.equalsIgnoreCase(stateCode)
                || stateCode.equalsIgnoreCase(revision.getStateCode())) {
            return false;
        }
        PartRevision patch = new PartRevision();
        patch.setId(revision.getId());
        patch.setStateCode(stateCode.toUpperCase());
        if (LifecycleState.RELEASED.equalsIgnoreCase(stateCode)) {
            patch.setReleasedAt(LocalDateTime.now());
            patch.setReleasedBy(UserContext.get());
        }
        revisionMapper.updateById(patch);
        // 内存对象同步：下面建结构 / 加行读的就是它，不同步的话闸门看到的还是 INWORK
        revision.setStateCode(patch.getStateCode());
        revision.setReleasedAt(patch.getReleasedAt());
        revision.setReleasedBy(patch.getReleasedBy());
        return true;
    }

    private PartRevision resolveRevision(RowCtx ctx, Part part, long tenantId) {
        // 本事务刚建的物料：创建响应里已经带着大版本，不必再查一次 latest
        if (ctx.revision != null && part.getId().equals(ctx.revision.getPartId())) {
            return ctx.revision;
        }
        // 校验阶段已把已存在物料的目标大版本解析进 revisionId；
        // 新建物料必然是 A 版（createWithNumber 只产 A），走 latest 即可
        if (ctx.revisionId != null && ctx.part != null
                && ctx.part.getId().equals(part.getId())) {
            return revisionMapper.selectById(ctx.revisionId);
        }
        return latestRevision(part.getId(), tenantId);
    }

    // ==================================================================
    // 小工具
    // ==================================================================

    private ImportTemplate loadTemplate(String tplCode, long tenantId) {
        SysImportTemplate t = templateMapper.selectOne(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, tenantId)
                .eq(SysImportTemplate::getDeletedAt, 0L)
                .eq(SysImportTemplate::getTplCode, tplCode)
                .last("LIMIT 1"));
        if (t == null) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND, "导入模板不存在：" + tplCode);
        }
        if (!Boolean.TRUE.equals(t.getEnabled())) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND,
                    "导入模板 " + tplCode + " 已停用");
        }
        return ImportTemplate.parse(t, objectMapper);
    }

    /**
     * 校验模板里的 {@code partStateOnCreate}。
     *
     * <p>★ 必须在<b>预览阶段</b>就报错，不能等到提交：模板配置是客户/顾问手写的，
     * 拼错一个字母（{@code RELEASE}、{@code RELEASD}）若到提交才炸，
     * 3000 行已经校验通过、用户看到的是"整批失败"，而它其实是**一个配置项**写错了。
     * 更重要的是：静默当成 INWORK 的结果更糟 —— 导入"成功"了，
     * 但一棵 BOM 都没建起来（20022），用户只会以为系统坏了。
     */
    private void assertPartStateKnown(ImportTemplate tpl) {
        String s = tpl.partStateOnCreate;
        if (s == null || s.isBlank()) {
            return;
        }
        Long n = lifecycleStateMapper.selectCount(Wrappers.<MdLifecycleState>lambdaQuery()
                .eq(MdLifecycleState::getStateCode, s));
        if (n == null || n == 0) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND,
                    "导入模板 " + tpl.tplCode + " 的 defaults_json.partStateOnCreate 取值不合法：“" + s
                            + "”。它不是本租户已定义的生命周期状态（md_lifecycle_state）；"
                            + "请改成模板里真实存在的状态编码，或删掉这一项（默认 INWORK）");
        }
    }

    private SysImportJob requireJob(String jobNo) {
        long tenantId = TenantContext.get();
        SysImportJob job = jobMapper.selectOne(Wrappers.<SysImportJob>lambdaQuery()
                .eq(SysImportJob::getTenantId, tenantId)
                .eq(SysImportJob::getDeletedAt, 0L)
                .eq(SysImportJob::getJobNo, jobNo)
                .last("LIMIT 1"));
        if (job == null) {
            throw BizException.of(ErrorCode.IMPORT_JOB_NOT_FOUND, "导入任务不存在：" + jobNo);
        }
        return job;
    }

    private MdTypeDefinition requireType(String typeCode, long tenantId) {
        MdTypeDefinition type = typeMapper.selectOne(Wrappers.<MdTypeDefinition>lambdaQuery()
                .eq(MdTypeDefinition::getTenantId, tenantId)
                .eq(MdTypeDefinition::getDeletedAt, 0L)
                .eq(MdTypeDefinition::getTypeCode, typeCode)
                .last("LIMIT 1"));
        if (type == null) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND,
                    "模板指定的软类型不存在：" + typeCode);
        }
        return type;
    }

    /** Loads existing parts by number in chunks. */
    private Map<String, Part> loadExistingParts(Set<String> numbers, long tenantId) {
        Map<String, Part> out = new HashMap<>();
        if (numbers.isEmpty()) {
            return out;
        }
        List<String> batch = new ArrayList<>(numbers);
        for (int i = 0; i < batch.size(); i += 500) {
            List<String> slice = batch.subList(i, Math.min(i + 500, batch.size()));
            List<Part> parts = partMapper.selectList(Wrappers.<Part>lambdaQuery()
                    .eq(Part::getTenantId, tenantId)
                    .eq(Part::getDeletedAt, 0L)
                    .in(Part::getPartNumber, slice));
            for (Part p : parts) {
                out.put(p.getPartNumber(), p);
            }
        }
        return out;
    }

    private PartRevision findRevision(Long partId, String letter, long tenantId) {
        return revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getDeletedAt, 0L)
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getRevision, letter)
                .last("LIMIT 1"));
    }

    private PartRevision latestRevision(Long partId, long tenantId) {
        PartRevision r = revisionMapper.selectOne(Wrappers.<PartRevision>lambdaQuery()
                .eq(PartRevision::getTenantId, tenantId)
                .eq(PartRevision::getDeletedAt, 0L)
                .eq(PartRevision::getPartId, partId)
                .eq(PartRevision::getLatest, Boolean.TRUE)
                .last("LIMIT 1"));
        if (r == null) {
            throw BizException.of(ErrorCode.PART_NOT_FOUND,
                    "物料 " + partId + " 没有任何大版本（数据异常）");
        }
        return r;
    }

    private List<ImportErrorVO> listErrors(Long jobId) {
        List<SysImportError> rows = errorMapper.selectList(Wrappers.<SysImportError>lambdaQuery()
                .eq(SysImportError::getJobId, jobId)
                .orderByAsc(SysImportError::getRowNo));
        List<ImportErrorVO> out = new ArrayList<>();
        for (SysImportError e : rows) {
            out.add(new ImportErrorVO(e.getRowNo(), e.getColKey(), e.getFieldName(),
                    e.getRuleCode(), e.getMessage(), e.getRawValue(), e.getSeverity()));
        }
        return out;
    }

    /** Replaces the stored error list of the job. */
    private void persistErrors(Long jobId, List<ImportErrorVO> errors) {
        long tenantId = TenantContext.get();
        // 重新提交前清掉旧错误：一份任务永远只留"最后一次校验"的报告，
        // 否则用户会把上一轮已修正的错误又看一遍
        errorMapper.delete(Wrappers.<SysImportError>lambdaQuery()
                .eq(SysImportError::getTenantId, tenantId)
                .eq(SysImportError::getJobId, jobId));
        for (ImportErrorVO e : errors) {
            SysImportError row = new SysImportError();
            row.setTenantId(tenantId);
            row.setJobId(jobId);
            row.setRowNo(e.rowNo());
            row.setColKey(e.colKey());
            row.setFieldName(e.fieldName());
            row.setRuleCode(e.ruleCode());
            row.setMessage(e.message());
            row.setRawValue(e.rawValue());
            row.setSeverity("ERROR");
            errorMapper.insert(row);
        }
    }

    private void persistTreeMarkers(SysImportJob job, List<Map<String, String>> rawRows, ValidationOut out) {
        job.setResultJson("{\"totalRows\":" + rawRows.size()
                + ",\"errorCount\":" + out.errors().size() + "}");
    }

    /** Builds the tree shown in the preview from the resolved parent rows. */
    private List<ImportTreeNodeVO> buildTreePreview(ImportTemplate tpl, List<Map<String, String>> rawRows,
                                                    ValidationOut out) {
        Map<Integer, RowCtx> byRowNo = new HashMap<>();
        for (RowCtx r : out.rows()) {
            byRowNo.put(r.rowNo, r);
        }
        Set<Integer> errorRows = new HashSet<>();
        for (ImportErrorVO e : out.errors()) {
            if (e.rowNo() != null) {
                errorRows.add(e.rowNo());
            }
        }
        Set<Integer> parents = new HashSet<>();
        for (RowCtx r : out.rows()) {
            if (r.parent != null) {
                parents.add(r.parent.rowNo);
            }
        }
        List<ImportTreeNodeVO> tree = new ArrayList<>();
        for (RowCtx ctx : out.rows()) {
            tree.add(new ImportTreeNodeVO(
                    ctx.rowNo, ctx.level,
                    ctx.parent == null ? null : ctx.parent.part == null ? null : ctx.parent.part.getId(),
                    ctx.parent == null ? null : trimToNull(ctx.parent.raw.get("partNumber")),
                    ctx.part == null ? null : ctx.part.getId(),
                    trimToNull(ctx.raw.get("partNumber")),
                    trimToNull(ctx.raw.get("name")),
                    trimToNull(ctx.raw.get("clsCode")),
                    (String) ctx.resolved.get("partCategory"),
                    ctx.quantity,
                    ctx.unit,
                    ctx.seqNo,
                    errorRows.contains(ctx.rowNo),
                    parents.contains(ctx.rowNo)));
        }
        return tree;
    }

    private String tplName(String tplCode, long tenantId) {
        SysImportTemplate t = templateMapper.selectOne(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, tenantId)
                .eq(SysImportTemplate::getDeletedAt, 0L)
                .eq(SysImportTemplate::getTplCode, tplCode)
                .last("LIMIT 1"));
        return t == null ? tplCode : t.getName();
    }

    private String newJobNo() {
        return "IMP" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000));
    }

    private int errorRowCount(List<ImportErrorVO> errors) {
        // error_rows 语义是"出错的行数"不是"错误条数"：一行可能同时报两处错
        Set<Integer> rows = new HashSet<>();
        for (ImportErrorVO e : errors) {
            if (e.rowNo() != null) {
                rows.add(e.rowNo());
            }
        }
        return rows.size();
    }

    private ImportErrorVO err(int rowNo, String col, String field, String rule, String msg, String raw) {
        return new ImportErrorVO(rowNo, col, field, rule, msg, raw, "ERROR");
    }

    private String colOf(ImportTemplate tpl, ImportTemplate.Rule rule) {
        String f = fieldOf(rule);
        return f == null ? null : tpl.fieldToCol().get(f);
    }

    /**
     * 规则报错要挂在哪个字段（→ 前端把红框画在哪个单元格）。
     *
     * <p>{@code when} 里没有 {@code field} 的规则（R-21/R-23/R-24…）如果没有字段，
     * 前端只能整行标红 —— 而用户真正要的是"改哪个格子"。
     * 从断言表达式的第一个标识符推：{@code unit==PCS} → unit、{@code nodeQty!=null} → nodeQty。
     *
     * <p>明确排除掉那些"函数名不是字段名"的开头（inSet:/unique:[…]/not(…)/len…），
     * 否则会把 inSet 当成一列去查，前端拿到一个不存在的列名。
     */
    private String fieldOf(ImportTemplate.Rule rule) {
        if (rule.whenField() != null) {
            return rule.whenField();
        }
        String a = rule.assertExpr();
        if (a == null) {
            return null;
        }
        Matcher m = FIRST_IDENT.matcher(a);
        if (!m.find()) {
            return null;
        }
        String f = m.group(1);
        if (NON_FIELD_HEADS.contains(f)) {
            return null;
        }
        return f;
    }

    /**
     * 规则求值环境（行内规则与跨行规则共用）。
     *
     * <p>★ 必须**同时**给 {@code row} 与 {@code rowNo}：模板 errorTemplate 里的占位符写的是
     * {@code ${row}}（顾问写规则时最自然的名字），而引擎内部一直用 rowNo。
     * 只给其中一个的后果不是崩溃，而是把 "第 ${row} 行..." 这种**模板源码**原样吐给用户 ——
     * 而"哪一行错了"恰恰是导入功能唯一的产出。多 put 一个键的成本，换掉一整类静默体验缺陷。
     */
    private static Map<String, Object> rulesEnv(RowCtx ctx, Map<String, Object> dictEnv) {
        Map<String, Object> env = new HashMap<>(ctx.resolved);
        env.put("row", ctx.rowNo);
        env.put("rowNo", ctx.rowNo);
        if (dictEnv != null) {
            env.putAll(dictEnv);
        }
        return env;
    }

    /**
     * 本行**全部祖先**的种类（自直接父件一路向上，去重保序）。
     *
     * <p>★ 为什么在文件内的父子链上回溯，而不是查 {@code bom_closure}：
     * 校验发生在<b>落库之前</b> —— 此刻这批行还没写进数据库，闭包里自然是空的。
     * 拿库里的闭包来判，等于用一份还没生成的数据去校验生成它的输入，
     * 结果必然是"什么都不命中"。
     *
     * <p>顺带一个有意的副作用：同一份 Excel 里"父行在文件内"的结构才算祖先。
     * 若某行的父件是库里已有的件，它的上层约束由<b>加行时的服务端校验</b>负责，
     * 不在这里重复一遍 —— 两处都判不会更严，只会让报错信息变得难以解释。
     */
    private static List<String> ancestorCategories(RowCtx ctx) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        RowCtx p = ctx.parent;
        while (p != null) {
            Object c = p.resolved.get("partCategory");
            if (c != null) {
                out.add(String.valueOf(c));
            }
            p = p.parent;
        }
        return new java.util.ArrayList<>(out);
    }

    private String fillTemplate(String template, Map<String, Object> env) {
        String out = template;
        for (Map.Entry<String, Object> e : env.entrySet()) {
            if (e.getValue() != null) {
                out = out.replace("${" + e.getKey() + "}", String.valueOf(e.getValue()));
            }
        }
        return out;
    }

    private String bracketOf(String assertExpr) {
        int i = assertExpr == null ? -1 : assertExpr.indexOf('[');
        int j = assertExpr == null ? -1 : assertExpr.lastIndexOf(']');
        return i >= 0 && j > i ? assertExpr.substring(i, j + 1) : "[]";
    }

    /** REVISION_SET 的外部版本代码 → PLM 版本，映射来自 ext_json */
    private String revisionMap(DictResolver dicts, String code) {
        List<MdDict> rs = dicts.raw("REVISION_SET");
        if (rs == null) {
            return null;
        }
        for (MdDict d : rs) {
            if (code.equals(d.getDictCode()) && d.getExtJson() != null) {
                try {
                    JsonNode n = objectMapper.readTree(d.getExtJson());
                    if (n.hasNonNull("plmRevision")) {
                        return n.get("plmRevision").asText();
                    }
                } catch (Exception e) {
                    log.warn("REVISION_SET ext_json 解析失败（dict_code={}）：{}", d.getDictCode(), e.getMessage());
                }
            }
        }
        return null;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String nvl(String s, String dft) {
        return s == null ? dft : s;
    }

    private static int lengthOf(String s) {
        return s == null ? 0 : s.trim().length();
    }

    private static int parseIntOr(String s, int dft) {
        if (s == null || s.isBlank()) {
            return dft;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return dft;
        }
    }

    private static BigDecimal parseDecimalOr(String s, BigDecimal dft) {
        if (s == null || s.isBlank()) {
            return dft;
        }
        try {
            return new BigDecimal(s.trim());
        } catch (NumberFormatException e) {
            return dft;
        }
    }

    // ==================================================================
    // 字典解析器：code 与 label 双向、大小写不敏感
    // ==================================================================

    static final class DictResolver {

        /**
         * 单位不是"平铺码值"，而是主数据（md_unit 带 quantity_type / factor / is_si）。
         * 所以它**不在 md_dict 里**，却在模板的 dict_bind_json 里被写成 MD_UNIT。
         * 这里显式承认这件事：MD_UNIT 走 md_unit，其余走 md_dict。
         */
        private static final String UNIT_TYPE = "MD_UNIT";

        private final MdDictService dictService;
        private final MdUnitMapper unitMapper;
        private final ObjectMapper om;
        private final Map<String, List<MdDict>> byType = new LinkedHashMap<>();
        private final Map<String, Map<String, String>> lookup = new LinkedHashMap<>();
        /** 类型 → 合法 code 集合。与 lookup 分开，因为单位不是 MdDict，塞不进 byType */
        private final Map<String, Set<String>> codes = new LinkedHashMap<>();

        DictResolver(MdDictService dictService, MdUnitMapper unitMapper, ObjectMapper om) {
            this.dictService = dictService;
            this.unitMapper = unitMapper;
            this.om = om;
        }

        List<String> loadedTypes() {
            ensure(new ArrayList<>());
            return new ArrayList<>(byType.keySet());
        }

        List<MdDict> raw(String type) {
            ensure(List.of(type));
            return byType.get(type);
        }

        Set<String> codesOf(String type) {
            ensure(List.of(type));
            return new HashSet<>(codes.getOrDefault(type, Set.of()));
        }

        /** "零件" 和 "PART" 都解析成 PART；解析不出返回 null */
        String resolve(String type, String value) {
            ensure(List.of(type));
            return lookup.getOrDefault(type, Map.of()).get(value.trim().toLowerCase());
        }

        private synchronized void ensure(List<String> types) {
            ensureUnits();

            List<String> missing = new ArrayList<>();
            Set<String> want = new HashSet<>(types);
            want.addAll(List.of("PART_CATEGORY", "PART_SOURCE_TYPE",
                    "SUPPLY_TYPE", "ADVANCE_MATERIAL", "REVISION_SET", "UNIT_GROUP", "MATERIAL"));
            // 单位单独从 md_unit 载入，不进 md_dict，所以也不能进这次批量查询
            want.remove(UNIT_TYPE);
            for (String t : want) {
                if (!byType.containsKey(t)) {
                    missing.add(t);
                }
            }
            if (!missing.isEmpty()) {
                Map<String, List<MdDict>> loaded = dictService.listByTypes(missing);
                for (Map.Entry<String, List<MdDict>> e : loaded.entrySet()) {
                    byType.putIfAbsent(e.getKey(), e.getValue());
                    Map<String, String> m = new HashMap<>();
                    Set<String> cs = new HashSet<>();
                    for (MdDict d : e.getValue()) {
                        cs.add(d.getDictCode());
                        m.put(d.getDictCode().toLowerCase(Locale.ROOT), d.getDictCode());
                        if (d.getDictLabel() != null) {
                            m.put(d.getDictLabel().toLowerCase(Locale.ROOT), d.getDictCode());
                        }
                    }
                    lookup.putIfAbsent(e.getKey(), m);
                    codes.putIfAbsent(e.getKey(), cs);
                }
                for (String t : missing) {
                    byType.putIfAbsent(t, List.of());
                    lookup.putIfAbsent(t, Map.of());
                    codes.putIfAbsent(t, Set.of());
                }
            }
        }

        /**
         * 从 md_unit 载入单位，语义与字典完全一致（code ↔ 名称，双向、大小写不敏感）。
         *
         * <p>为什么不"把 md_unit 的 12 条补进 md_dict 造一个 MD_UNIT 字典类型"：
         * 那是给同一份数据造第二个真相来源。单位在 md_unit 里带着量纲与换算因子，
         * 两边一旦各自被改（有人只改了一边），导入校验就会按一个已经作废的口径放行或拦截，
         * 而且没有任何报错。E1「材质双真相来源」就是这么来的。
         */
        private void ensureUnits() {
            if (lookup.containsKey(UNIT_TYPE)) {
                return;
            }
            Map<String, String> m = new HashMap<>();
            Set<String> cs = new HashSet<>();
            for (MdUnit u : unitMapper.selectList(
                    Wrappers.<MdUnit>query().eq("deleted_at", 0))) {
                if (u.getUnitCode() == null) {
                    continue;
                }
                cs.add(u.getUnitCode());
                m.put(u.getUnitCode().toLowerCase(Locale.ROOT), u.getUnitCode());
                if (u.getName() != null) {
                    m.put(u.getName().toLowerCase(Locale.ROOT), u.getUnitCode());
                }
            }
            lookup.put(UNIT_TYPE, m);
            codes.put(UNIT_TYPE, cs);
        }
    }
}
