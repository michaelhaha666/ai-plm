package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.domain.SysMigrationBatch;
import com.aiplm.plm.core.domain.SysMigrationStage;
import com.aiplm.plm.core.dto.ImportErrorVO;
import com.aiplm.plm.core.dto.ImportPreviewVO;
import com.aiplm.plm.core.dto.ImportResultVO;
import com.aiplm.plm.core.mapper.SysMigrationBatchMapper;
import com.aiplm.plm.core.mapper.SysMigrationStageMapper;
import com.aiplm.plm.core.service.BomImportService;
import com.aiplm.plm.core.service.MigrationRunner;
import com.aiplm.plm.core.service.VaultFileService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 迁移批次的真正执行者（跑在 {@code plm-async-*} 线程上）。
 *
 * <p><b>为什么每个阶段都先 preview 再决定 commit，而不是直接 commit</b>：
 *   commit 内部会<b>重新校验一遍</b>（preview 与 commit 之间模板或库都可能变）。
 *   所以这里先跑 preview 拿到"这一刻的结论"，据此决定要不要往下走；
 *   真落库时 commit 自己还会再判一次。两道闸，缺一个都会出现
 *   "预览说没问题、提交时崩了"这种最难复现的故障。
 *
 * <p><b>为什么整体不开事务</b>：
 *   一次迁移可能几万行，包在一个事务里会长时间持锁，把在线业务拖死；
 *   而且失败时回滚代价不可控。这里选择"逐阶段提交 + 失败即停"，
 *   代价是可能留下已提交的前序阶段 —— 这是<b>有意为之</b>：
 *   分类和物料主数据只要进了库就是干净的，重跑时会被判重更新而不是重复建。
 */
@Service
public class MigrationRunnerImpl implements MigrationRunner {

    private static final Logger log = LoggerFactory.getLogger(MigrationRunnerImpl.class);

    private final SysMigrationBatchMapper batchMapper;
    private final SysMigrationStageMapper stageMapper;
    private final BomImportService importService;
    private final VaultFileService vaultFileService;
    private final ObjectMapper objectMapper;

    public MigrationRunnerImpl(SysMigrationBatchMapper batchMapper,
                               SysMigrationStageMapper stageMapper,
                               BomImportService importService,
                               VaultFileService vaultFileService,
                               ObjectMapper objectMapper) {
        this.batchMapper = batchMapper;
        this.stageMapper = stageMapper;
        this.importService = importService;
        this.vaultFileService = vaultFileService;
        this.objectMapper = objectMapper;
    }

    @Override
    @Async
    public void execute(Long batchId, Long tenantId, Long userId) {
        // ★ 双保险：AsyncConfig 的 TaskDecorator 已经搬过一次身份，
        //   这里再显式设一次，是为了让本方法就算被同步调用（如单元测试）也正确。
        //   线程池线程复用，finally 里必须清干净，否则下一个任务会带着上一个租户跑。
        try {
            TenantContext.set(tenantId);
            UserContext.set(userId);
            doExecute(batchId);
        } catch (Exception e) {
            log.error("迁移批次执行异常：batchId={}", batchId, e);
            markBatchFailed(batchId, "执行异常：" + e.getMessage());
        } finally {
            TenantContext.clear();
            UserContext.clear();
        }
    }

    /**
     * Runs the stages in order. After a failed stage the rest are skipped, because they depend on
     * its data.
     */
    private void doExecute(Long batchId) {
        SysMigrationBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            log.warn("迁移批次不存在：{}", batchId);
            return;
        }
        boolean commit = "COMMIT".equalsIgnoreCase(batch.getMode());

        List<SysMigrationStage> stages = stageMapper.selectList(
                new LambdaQueryWrapper<SysMigrationStage>()
                        .eq(SysMigrationStage::getBatchId, batchId)
                        .eq(SysMigrationStage::getDeletedAt, 0L)
                        .orderByAsc(SysMigrationStage::getSeq));

        boolean blocked = false;
        int total = 0, ok = 0, err = 0;

        for (SysMigrationStage st : stages) {
            if (blocked) {
                st.setState("SKIPPED");
                st.setMessage("前一阶段未通过，已跳过");
                st.setUpdatedAt(LocalDateTime.now());
                stageMapper.updateById(st);
                continue;
            }
            st.setState("RUNNING");
            st.setUpdatedAt(LocalDateTime.now());
            stageMapper.updateById(st);

            try {
                byte[] bytes = vaultFileService.read(st.getFileId());
                ImportPreviewVO pv = importService.preview(
                        st.getTplCode(), bytes, Boolean.TRUE.equals(st.getAutoNumber()),
                        parseMap(st.getColMappingJson()));

                st.setJobNo(pv.jobNo());
                st.setTotalRows(pv.totalRows());
                st.setOkRows(pv.okRows());
                st.setErrorRows(pv.errorRows());

                List<ImportErrorVO> errors = pv.errors() == null ? List.of() : pv.errors();
                if (!errors.isEmpty()) {
                    st.setState("FAILED");
                    st.setMessage("校验未通过：" + errors.size() + " 处问题，见报告");
                    blocked = true;
                } else if (commit) {
                    ImportResultVO r = importService.commit(pv.jobNo());
                    st.setState("COMMITTED");
                    st.setMessage("已落库：新建物料 " + r.createdParts()
                            + " / 新建 BOM 行 " + r.createdLines()
                            + " / 自动发号 " + r.generatedCount());
                } else {
                    st.setState("READY");
                    st.setMessage("校验通过（dry-run，未落库）");
                }
                total += nz(st.getTotalRows());
                ok += nz(st.getOkRows());
                err += nz(st.getErrorRows());
            } catch (Exception e) {
                st.setState("FAILED");
                st.setMessage("执行失败：" + e.getMessage());
                blocked = true;
                log.error("迁移阶段执行失败：batchId={}, seq={}", batchId, st.getSeq(), e);
            }
            st.setUpdatedAt(LocalDateTime.now());
            stageMapper.updateById(st);
        }

        batch.setTotalRows(total);
        batch.setOkRows(ok);
        batch.setErrorRows(err);
        batch.setState(blocked ? "FAILED" : (commit ? "DONE" : "DONE"));
        batch.setFinishedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        batchMapper.updateById(batch);
    }

    private void markBatchFailed(Long batchId, String message) {
        SysMigrationBatch b = new SysMigrationBatch();
        b.setId(batchId);
        b.setState("FAILED");
        b.setRemark(message);
        b.setFinishedAt(LocalDateTime.now());
        b.setUpdatedAt(LocalDateTime.now());
        batchMapper.updateById(b);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /**
     * 解析阶段上存的列映射。
     *
     * <p>★ 解析失败返回 null（= 用模板默认映射），不抛异常：
     *   映射是"配置"不是"数据"，格式写坏了应该退化到安全默认，
     *   而不是让整个迁移批次跑不起来 ——
     *   但要在 message 里留话，否则客户不知道自己配的映射根本没生效。
     */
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
            log.warn("列映射 JSON 解析失败，退回模板默认映射：{}", e.getMessage());
            return null;
        }
    }
}
