package com.aiplm.plm.core.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * 成组替代的执行结果（一次执行的产物）。
 *
 * <p><b>为什么要返回"每行换了什么"而不只是一个成功标记</b>：
 * 执行是在<b>目标 BOM 上改数据</b>，不是登记一条关系。
 * 调用方（前端、将来的 APS 自动替代）必须拿得到"哪些行的子件从 A 变成了 B、
 * 数量从 2 变成 3"，否则出了错只能翻审计日志 —— 而翻日志需要知道要找什么。
 *
 * <p><b>为什么有 {@code failures}（2026-10-23 客户拍板：部分失败不回退）</b>：
 * 逐行落库、逐行独立成败。一行失败不再把已成功的行一起回滚 ——
 * 换型现场的事实是"4 个件已经换好、第 5 个件还没到货"，
 * 把这 4 行退回去等于让车间把已经装好的拆下来。
 * 代价是调用方必须看 {@code failedCount}，不能只看 HTTP 200。
 *
 * <p>{@code lineCount} = 成功行数，恒等于 {@code lines().size()}；
 * {@code requestedCount} = 本次请求要动的行数。
 * 同一行重复映射在预校验阶段就被整体拒，所以不会出现"一行既成功又失败"，
 * {@code requestedCount - failedCount == lineCount} 恒成立。
 */
public record SubstituteExecResultVO(
        Long groupId,
        String groupCode,
        String groupName,
        Long structureId,
        /** 本次实际改掉的行数（成功） */
        int lineCount,
        /** 本次请求要改的行数 */
        int requestedCount,
        /** 失败行数 */
        int failedCount,
        List<SubstituteExecLineVO> lines,
        /** 失败明细：哪一行、想换成哪个件、为什么没成 */
        List<SubstituteExecFailureVO> failures
) {

    /**
     * 单行替换结果。{@code fromPartNumber} / {@code toPartNumber} 直接给编码，
     * 是因为调用方拿它做展示和比对，不该为了显示一个编码再去查一次物料。
     */
    public record SubstituteExecLineVO(
            Long lineId,
            String lineNumber,
            Long fromPartId,
            String fromPartNumber,
            Long toPartId,
            String toPartNumber,
            BigDecimal fromQuantity,
            BigDecimal toQuantity
    ) {
    }

    /**
     * 单行失败明细。
     *
     * <p>{@code code} 是业务错误码（如 20021 替代件未发布），不是 HTTP 状态码 ——
     * 前端要能按码给出"去发布这个件"这类可操作提示，而不是只显示一句红字。
     * {@code lineNumber} 可能为空：行本身就不存在时，只能给出请求里那个 id。
     */
    public record SubstituteExecFailureVO(
            Long lineId,
            String lineNumber,
            Long substitutePartId,
            Integer code,
            String message
    ) {
    }
}
