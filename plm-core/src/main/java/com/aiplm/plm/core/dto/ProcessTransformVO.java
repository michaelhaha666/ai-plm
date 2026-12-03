package com.aiplm.plm.core.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * EBOM → PBOM 转换的**候选清单**。
 *
 * <p><b>为什么必须有这一层，而不是"点了转换就直接写库"</b>：
 * 七类动作里，虚拟件消解（CONFIRM 档）一旦判断错，车间就少一件实物，
 * 而系统不会有任何报错 —— 少的那件会一路漏到装配现场才被发现。
 * 把"算出来的结果"和"落库的事实"分成两步，是这类不可逆操作唯一靠谱的做法。
 *
 * <p>{@code todos} 与 {@code candidates} 是两种东西，前端不能混着展示：
 * candidates 是"系统算好了，你确认"；todos 是"系统算不了，你来补"
 * （工艺件新增、父子重构、辅料补充）。把 todo 做成一条候选，等于假装能自动。
 */
public record ProcessTransformVO(
        Long routeId,
        String routeCode,
        Long structureId,
        String structureViewCode,
        int ebomLineCount,
        List<CandidateVO> candidates,
        List<TodoVO> todos
) {

    /**
     * @param selectedByDefault AUTO 档默认勾选；CONFIRM 档默认<b>不</b>勾选（必须逐条看）
     * @param action            ADD_LINE（继承/新增）/ DROP_LINE（消解/剥离）/ 空=保持
     */
    public record CandidateVO(
            int no,
            String ruleCode,
            String strategy,
            String review,
            boolean selectedByDefault,
            String action,
            String sourceLineNumber,
            Long childPartId,
            String childPartNumber,
            String childPartName,
            BigDecimal quantity,
            String unit,
            BigDecimal scrapRate,
            String itemRole,
            String note
    ) {
    }

    public record TodoVO(
            String ruleCode,
            String name,
            String review,
            String note
    ) {
    }
}
