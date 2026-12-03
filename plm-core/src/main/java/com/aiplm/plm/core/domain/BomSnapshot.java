package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * BOM 快照（已发布 BOM 的预展开结果）。对应 {@code bom_snapshot} 表。
 *
 * <p><b>为什么必须有它：</b>一台设备 3000+ 行，用递归 CTE 现算要几秒，
 * 而"打开已发布 BOM"是最频繁的读操作。发布时预计算整棵树落 JSON，
 * 运行时一次主键读取，零递归。
 *
 * <p>{@code contentHash} 的作用不是防篡改，而是<b>快速判等</b>：
 * 两个版本是否结构相同，比 64 位十六进制串比 1MB 的 JSON 快几百倍。
 * 差异对比（{@code bom_diff}）与一致性巡检都靠它先做粗筛。
 *
 * <p>本表**不保留历史版本**（重发布走"覆盖 + 改动时间和人"），
 * 历史 BOM 由 {@code bom_structure} 的旧 revision 承载。
 * 但审计列是齐的（{@code created_at/updated_at} 由 V1_10 补齐）——
 * {@code updated_at} 不只是审计：它是"快照是否还新鲜"的判据（见
 * {@code BomSnapshotServiceImpl.isStale}），少了它就只能拿 {@code created_at} 去比，
 * 而重发布走的是 UPDATE，{@code created_at} 不会变 —— 于是重发布之后
 * 这份快照会被永久误判为过期。
 */
@Getter
@Setter
@ToString
@TableName("bom_snapshot")
public class BomSnapshot {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    /** 一个 BOM 头只能有一份快照（uk_bom_snap） */
    private Long structureId;

    /** 展开后的整棵树；节点含 line/depth/path/partNumber/qty/findNo */
    private String snapshotJson;

    private Integer nodeCount;

    private Integer maxDepth;

    /** SHA-256，用于快速判等与差异比对 */
    private String contentHash;

    private Long createdBy;

    private LocalDateTime createdAt;

    private Long updatedBy;

    /** 由 DB 维护（ON UPDATE CURRENT_TIMESTAMP(3)）；应用不写，只读它判新鲜度 */
    private LocalDateTime updatedAt;
}
