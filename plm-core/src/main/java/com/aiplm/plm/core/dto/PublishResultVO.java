package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * BOM 发布结果。
 *
 * <p>发布是关键动作，返回体要说清"这次发布实际做了什么"：
 * 展开出多少节点、闭包表写了几行、有没有被跳过的行。
 * 只回一个 {@code ok} 的话，发布了但闭包表没写成功这类问题要等到反查失效才发现。
 *
 * <p>{@code warnings} 不是错误 —— 例如"有 3 行引用了未发布状态的子件"。
 * 这种情况允许发布（客户经常先发父件），但必须提示，
 * 否则下游按这份 BOM 备料时才发现子件还在改。
 */
public record PublishResultVO(
        Long structureId,
        String stateCode,
        Integer nodeCount,
        Integer maxDepth,
        /** SHA-256 前 16 位，界面上给用户看"这两次发布是同一份" */
        String contentHash,
        Integer closureRows,
        List<String> warnings
) {
}
