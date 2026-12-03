package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 导入提交（COMMIT 阶段）的结果。
 *
 * <p>只在校验全通过后才会走到这里。若校验阶段有 ERROR，提交会直接被拒并
 * 原样返回那份错误清单 —— 提交接口不重复做一遍校验并给出一份不同的错误集，
 * 那会让用户困惑"到底该改哪些"。
 */
public record ImportResultVO(
        String jobNo,
        String tplCode,
        String state,
        Integer totalRows,
        Integer createdParts,
        Integer createdLines,
        Integer generatedCount,
        Integer updatedCount,
        /** 按模板 {@code partStateOnCreate} 落库的新建件数（0 = 全部留在默认状态 INWORK） */
        Integer stateOnCreateRows,
        Long structureId,
        Long rootPartRevisionId,
        List<ImportErrorVO> errors,
        List<String> notes
) {
}
