package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 快照元信息（不含快照内容本身）。
 *
 * <p>{@code stale} 是一个容易漏掉但很要紧的信号：快照是**发布那一刻**的展开结果，
 * 之后若有人撤销发布又改了行，快照就与编辑态不一致了。
 * 不告诉用户这件事，他会拿着旧快照去备料 —— 而界面上一切正常。
 *
 * <p>另一种 stale 来源更隐蔽：允许直接编辑已发布 BOM 的"后门"。
 * 本实现把发布态 BOM 锁住了（改必须先撤销发布），所以 stale 只会在
 * "撤销发布后编辑"这条路径上出现 —— 但仍然必须显示。
 */
public record BomSnapshotVO(
        Long structureId,
        String viewCode,
        String stateCode,
        Integer nodeCount,
        Integer maxDepth,
        String contentHash,
        LocalDateTime createdAt,
        /** 快照生成时间早于结构最后修改时间 → 快照已过期 */
        Boolean stale,
        /** 人话提示；过期时非空 */
        String hint
) {
}
