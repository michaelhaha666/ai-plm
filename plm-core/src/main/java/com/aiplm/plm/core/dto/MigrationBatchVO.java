package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 迁移批次的状态与结果（含各阶段）。
 *
 * <p>★ {@code dryRun} 与 {@code mode} 要分开看：
 *   {@code mode=DRY_RUN} 的批次<b>永远不会写业务表</b>，可以放心反复跑；
 *   {@code mode=COMMIT} 的批次只在<b>所有阶段全绿</b>时才落库，
 *   任何一阶段有错就整体停住，不做"部分导入"。
 *   （部分导入是最难收拾的：库里一半是老数据一半是新数据，
 *    而没人说得清边界在哪。）
 */
public record MigrationBatchVO(
        Long id,
        String batchNo,
        String name,
        String mode,
        String state,
        Integer stageCount,
        Integer stageDone,
        Integer totalRows,
        Integer okRows,
        Integer errorRows,
        Long reportFileId,
        String remark,
        List<MigrationStageVO> stages,
        List<String> notes
) {
}
