package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 两阶段导入的产物（VALIDATE_ONLY 阶段的返回）。
 *
 * <p>★ 验收第 6 条（P1.5）/ P2 验收第 1 条的关键点在这里：
 * {@code errors} 必须<b>一次给全</b>，而不是遇到第一条错误就返回。
 * 300 行里错 5 处，用户改一轮就该过；改成"改一处报下一处"要跑 5 轮。
 *
 * <p>{@code tree} 是树结构预览 —— 见 {@link ImportTreeNodeVO} 说明。
 *
 * <p>{@code persisted} 恒为 false：校验阶段<b>不写任何业务表</b>，
 * 只写 {@code sys_import_job} / {@code sys_import_error}。
 * "库中零残留"因此是结构性保证，不靠回滚。
 */
public record ImportPreviewVO(
        String jobNo,
        String tplCode,
        String tplName,
        Integer totalRows,
        Integer okRows,
        Integer errorRows,
        String state,
        /** 全部错误，已按 rowNo, colKey 排序 */
        List<ImportErrorVO> errors,
        /** 结构预览（校验通过的部分才带 partId；未落库时 partId 为 null） */
        List<ImportTreeNodeVO> tree,
        List<String> notes,
        Boolean persisted
) {
}
