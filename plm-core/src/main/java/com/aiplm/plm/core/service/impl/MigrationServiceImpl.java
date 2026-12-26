package com.aiplm.plm.core.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysMigrationBatch;
import com.aiplm.plm.core.domain.SysMigrationStage;
import com.aiplm.plm.core.dto.CreateMigrationBatchCmd;
import com.aiplm.plm.core.dto.ImportErrorVO;
import com.aiplm.plm.core.dto.ImportPreviewVO;
import com.aiplm.plm.core.dto.MigrationBatchVO;
import com.aiplm.plm.core.dto.MigrationStageVO;
import com.aiplm.plm.core.mapper.SysMigrationBatchMapper;
import com.aiplm.plm.core.mapper.SysMigrationStageMapper;
import com.aiplm.plm.core.service.BomImportService;
import com.aiplm.plm.core.service.MigrationRunner;
import com.aiplm.plm.core.service.MigrationService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 历史数据迁移编排的实现。
 *
 * <p><b>三个刻意的取舍</b>：
 * <ol>
 *   <li><b>dry-run 复用 preview，不另写一套"预演"。</b>
 *       两阶段的 preview 本来就"只写 {@code sys_import_error}、不碰业务表"，
 *       再写一份预演就多一处需要跟正式校验保持同步的代码 ——
 *       而"两处不一致"正是最贵的那类缺陷；</li>
 *   <li><b>执行放独立 bean（{@link MigrationRunner}）。</b>
 *       {@code @Async} 依赖代理，同类内部调用不会异步（详见该接口注释）；</li>
 *   <li><b>失败即停，不做部分导入。</b>
 *       理由写在 {@link MigrationService} 的类注释里。</li>
 * </ol>
 */
@Service
public class MigrationServiceImpl implements MigrationService {

    private static final Logger log = LoggerFactory.getLogger(MigrationServiceImpl.class);

    private static final DateTimeFormatter SEQ_DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final SysMigrationBatchMapper batchMapper;
    private final SysMigrationStageMapper stageMapper;
    private final MigrationRunner runner;
    private final BomImportService importService;
    private final ObjectMapper objectMapper;
    private final AclService aclService;

    public MigrationServiceImpl(SysMigrationBatchMapper batchMapper,
                                SysMigrationStageMapper stageMapper,
                                MigrationRunner runner,
                                BomImportService importService,
                                ObjectMapper objectMapper,
                                AclService aclService) {
        this.batchMapper = batchMapper;
        this.stageMapper = stageMapper;
        this.runner = runner;
        this.importService = importService;
        this.objectMapper = objectMapper;
        this.aclService = aclService;
    }

    @Override
    public MigrationBatchVO create(CreateMigrationBatchCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        if (cmd == null || cmd.stages() == null || cmd.stages().isEmpty()) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "迁移批次至少要有一个阶段");
        }
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        SysMigrationBatch batch = new SysMigrationBatch();
        batch.setTenantId(tenantId);
        batch.setBatchNo(nextBatchNo(tenantId));
        batch.setName(cmd.name());
        batch.setMode(cmd.commitMode() ? "COMMIT" : "DRY_RUN");
        batch.setState("PENDING");
        batch.setStageCount(cmd.stages().size());
        batch.setStageDone(0);
        batch.setTotalRows(0);
        batch.setOkRows(0);
        batch.setErrorRows(0);
        batch.setRemark(cmd.remark());
        batch.setDeletedAt(0L);
        batch.setCreatedBy(userId);
        batch.setUpdatedBy(userId);
        batchMapper.insert(batch);

        List<SysMigrationStage> stages = new ArrayList<>();
        for (CreateMigrationBatchCmd.StageDef def : cmd.stages()) {
            SysMigrationStage st = new SysMigrationStage();
            st.setTenantId(tenantId);
            st.setBatchId(batch.getId());
            st.setSeq(def.seq());
            st.setStageCode(def.stageCode());
            st.setTplCode(def.tplCode());
            st.setFileId(def.fileId());
            st.setColMappingJson(def.colMapping() == null || def.colMapping().isEmpty()
                    ? null : toJson(def.colMapping()));
            st.setAutoNumber(Boolean.TRUE.equals(def.autoNumber()));
            st.setState("PENDING");
            st.setDeletedAt(0L);
            st.setCreatedBy(userId);
            st.setUpdatedBy(userId);
            stageMapper.insert(st);
            stages.add(st);
        }

        return toVo(batch, stages);
    }

    @Override
    public MigrationBatchVO run(String batchNo, boolean commitMode) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.CREATE);
        SysMigrationBatch batch = requireBatch(batchNo);
        if ("RUNNING".equalsIgnoreCase(batch.getState())) {
            throw BizException.of(ErrorCode.MIGRATION_STATE_INVALID,
                    "批次 " + batchNo + " 正在执行中，不能重复触发");
        }
        long tenantId = batch.getTenantId();
        long userId = UserContext.get();

        // mode 只在首次执行（仍是 PENDING）时定下来，之后不再随请求变化。
        if ("PENDING".equalsIgnoreCase(batch.getState())) {
            batch.setMode(commitMode ? "COMMIT" : "DRY_RUN");
        }

        // 先把这一轮的结果清零：重跑时如果沿用上一次的统计，
        // 会出现"这次全绿但界面还显示 37 处错误"的幽灵数据。
        batch.setTotalRows(0);
        batch.setOkRows(0);
        batch.setErrorRows(0);
        batch.setState("RUNNING");
        batch.setStartedAt(LocalDateTime.now());
        batch.setFinishedAt(null);
        batch.setUpdatedAt(LocalDateTime.now());
        batch.setUpdatedBy(userId);
        batchMapper.updateById(batch);
        // updateById skips null fields, so results of a previous run are cleared explicitly;
        // otherwise a rerun would still show the old finish time, job number and message.
        batchMapper.update(null, Wrappers.<SysMigrationBatch>lambdaUpdate()
                .eq(SysMigrationBatch::getId, batch.getId())
                .set(SysMigrationBatch::getFinishedAt, null));

        List<SysMigrationStage> stages = listStages(batch.getId());
        for (SysMigrationStage st : stages) {
            st.setState("PENDING");
            st.setJobNo(null);
            st.setTotalRows(0);
            st.setOkRows(0);
            st.setErrorRows(0);
            st.setMessage(null);
            st.setUpdatedAt(LocalDateTime.now());
            stageMapper.updateById(st);
            stageMapper.update(null, Wrappers.<SysMigrationStage>lambdaUpdate()
                    .eq(SysMigrationStage::getId, st.getId())
                    .set(SysMigrationStage::getJobNo, null)
                    .set(SysMigrationStage::getMessage, null));
        }

        // 异步：15 万行同步跑必然超时。方法立即返回，进度查 detail。
        runner.execute(batch.getId(), tenantId, userId);
        return toVo(batch, stages);
    }

    @Override
    public MigrationBatchVO detail(String batchNo) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        SysMigrationBatch batch = requireBatch(batchNo);
        return toVo(batch, listStages(batch.getId()));
    }

    @Override
    public List<MigrationBatchVO> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        long tenantId = TenantContext.get();
        List<SysMigrationBatch> batches = batchMapper.selectList(
                new LambdaQueryWrapper<SysMigrationBatch>()
                        .eq(SysMigrationBatch::getTenantId, tenantId)
                        .eq(SysMigrationBatch::getDeletedAt, 0L)
                        .orderByDesc(SysMigrationBatch::getId));
        List<MigrationBatchVO> out = new ArrayList<>();
        for (SysMigrationBatch b : batches) {
            out.add(toVo(b, listStages(b.getId())));
        }
        return out;
    }

    @Override
    public byte[] report(String batchNo) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        SysMigrationBatch batch = requireBatch(batchNo);
        List<SysMigrationStage> stages = listStages(batch.getId());

        StringBuilder sb = new StringBuilder();
        // ★ BOM 不是"为了兼容老软件"，是**让 Excel 认出这是 UTF-8**。
        //   不加 BOM，Excel 按本地 ANSI（GBK）打开，中文错误说明会变成乱码 ——
        //   而错误报告的读者恰恰是最需要看清中文的人。
        sb.append('\uFEFF');
        sb.append("batch_no,seq,stage_code,tpl_code,job_no,row_no,col_key,field_name,rule_code,severity,raw_value,message\n");

        int rows = 0;
        for (SysMigrationStage st : stages) {
            if (st.getJobNo() == null || st.getJobNo().isBlank()) {
                continue;
            }
            List<ImportErrorVO> errors;
            try {
                ImportPreviewVO pv = importService.job(st.getJobNo());
                errors = pv.errors() == null ? List.of() : pv.errors();
            } catch (Exception e) {
                sb.append(csv(batch.getBatchNo())).append(',')
                        .append(st.getSeq()).append(',')
                        .append(csv(st.getStageCode())).append(',')
                        .append(csv(st.getTplCode())).append(',')
                        .append(csv(st.getJobNo())).append(',')
                        .append(",,,,,,")
                        .append(csv("取错误清单失败：" + e.getMessage())).append('\n');
                rows++;
                continue;
            }
            for (ImportErrorVO e : errors) {
                sb.append(csv(batch.getBatchNo())).append(',')
                        .append(st.getSeq()).append(',')
                        .append(csv(st.getStageCode())).append(',')
                        .append(csv(st.getTplCode())).append(',')
                        .append(csv(st.getJobNo())).append(',')
                        .append(e.rowNo() == null ? "" : e.rowNo()).append(',')
                        .append(csv(e.colKey())).append(',')
                        .append(csv(e.fieldName())).append(',')
                        .append(csv(e.ruleCode())).append(',')
                        .append(csv(e.severity())).append(',')
                        .append(csv(e.rawValue())).append(',')
                        .append(csv(e.message())).append('\n');
                rows++;
            }
        }

        if (rows == 0) {
            sb.append(csv(batch.getBatchNo())).append(',').append(",,,,,,,,,")
                    .append(csv("无错误")).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    // ==================================================================
    // 内部
    // ==================================================================

    private List<SysMigrationStage> listStages(Long batchId) {
        return stageMapper.selectList(
                new LambdaQueryWrapper<SysMigrationStage>()
                        .eq(SysMigrationStage::getBatchId, batchId)
                        .eq(SysMigrationStage::getDeletedAt, 0L)
                        .orderByAsc(SysMigrationStage::getSeq));
    }

    private SysMigrationBatch requireBatch(String batchNo) {
        SysMigrationBatch b = batchMapper.selectOne(
                new LambdaQueryWrapper<SysMigrationBatch>()
                        .eq(SysMigrationBatch::getBatchNo, batchNo)
                        .eq(SysMigrationBatch::getDeletedAt, 0L)
                        .last("LIMIT 1"));
        if (b == null) {
            throw BizException.of(ErrorCode.MIGRATION_BATCH_NOT_FOUND, "迁移批次不存在：" + batchNo);
        }
        return b;
    }

    private MigrationBatchVO toVo(SysMigrationBatch b, List<SysMigrationStage> stages) {
        List<MigrationStageVO> sv = new ArrayList<>();
        for (SysMigrationStage st : stages) {
            sv.add(new MigrationStageVO(st.getId(), st.getSeq(), st.getStageCode(),
                    st.getTplCode(), st.getFileId(), parseMap(st.getColMappingJson()),
                    st.getAutoNumber(), st.getJobNo(), st.getState(),
                    st.getTotalRows(), st.getOkRows(), st.getErrorRows(), st.getMessage()));
        }
        return new MigrationBatchVO(b.getId(), b.getBatchNo(), b.getName(), b.getMode(),
                b.getState(), b.getStageCount(), b.getStageDone(),
                b.getTotalRows(), b.getOkRows(), b.getErrorRows(),
                b.getReportFileId(), b.getRemark(), sv, List.of());
    }

    private String nextBatchNo(long tenantId) {
        String day = LocalDate.now().format(SEQ_DAY);
        String prefix = "MIG-" + day + "-";
        Long n = batchMapper.selectCount(
                new LambdaQueryWrapper<SysMigrationBatch>()
                        .eq(SysMigrationBatch::getTenantId, tenantId)
                        .likeRight(SysMigrationBatch::getBatchNo, prefix));
        return prefix + String.format("%04d", (n == null ? 0 : n) + 1);
    }

    private String toJson(Map<String, String> m) {
        try {
            return objectMapper.writeValueAsString(m);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "列映射无法序列化为 JSON");
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json,
                    objectMapper.getTypeFactory()
                            .constructMapType(LinkedHashMap.class, String.class, String.class));
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * CSV 单元格转义。
     *
     * <p>★ 为什么不能简单拼接：错误说明里<b>什么字符都可能有</b>——客户填的物料描述
     * 带逗号、带引号、甚至换行。不转义会让整行列数错位，
     * 客户按行号去改数据，改到的是另一行。
     * 错误报告本身出错，是最坏的一种错。
     */
    private static String csv(String v) {
        if (v == null) {
            return "";
        }
        boolean needQuote = v.indexOf(',') >= 0 || v.indexOf('"') >= 0
                || v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0;
        String s = v.replace("\"", "\"\"");
        return needQuote ? "\"" + s + "\"" : s;
    }
}
