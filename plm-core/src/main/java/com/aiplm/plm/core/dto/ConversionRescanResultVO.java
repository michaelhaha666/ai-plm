package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 批量重扫的结果。
 *
 * <p>★ {@code requeued} 与 {@code stillUnsupported} <b>必须分开</b>：
 * 合并成一个"处理了 N 条"，运维看到的是"重扫成功"，
 * 而真实情况可能是"300 条里 290 条仍然没有转换器" ——
 * 那意味着插件其实没装好，而界面上完全看不出来。
 *
 * <p>{@code sampleJobIds} 给前几条任务 id：让人能立刻点开一条去看
 * "它现在是什么状态"，而不是再去构造一条查询。
 */
public record ConversionRescanResultVO(
        /** 重新排回队列的条数 */
        int requeued,
        /** 重扫之后仍然没有可用转换器的条数（这些任务被原地标成 UNSUPPORTED） */
        int stillUnsupported,
        /** 扫描到的候选条数（受 limit 截断） */
        int scanned,
        String targetFormat,
        List<Long> sampleJobIds
) {
}
