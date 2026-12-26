package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.PartUsageStat;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Data access for {@code part_usage_stat}. */
public interface PartUsageStatMapper extends BaseMapper<PartUsageStat> {

    /**
     * 每个物料被引用的次数与最后引用时间。
     *
     * <p>{@code last_changed_at} 取 {@code MAX(bl.updated_at)} 而不是 created_at ——
     * "统计还算不算数"要比的是"BOM 最后一次改动"，
     * 用创建时间会得到"这行是去年建的、所以统计没过期"这个错误结论。
     */
    @Select("""
            SELECT bl.child_part_id AS part_id,
                   COUNT(*)         AS usage_count,
                   MAX(bl.created_at) AS last_used_at,
                   MAX(bl.updated_at) AS last_changed_at
              FROM bom_line bl
              JOIN bom_structure bs
                ON bs.id = bl.structure_id AND bs.tenant_id = #{tenantId} AND bs.deleted_at = 0
             WHERE bl.tenant_id = #{tenantId} AND bl.deleted_at = 0
             GROUP BY bl.child_part_id
            """)
    List<Map<String, Object>> aggregateUsage(@Param("tenantId") long tenantId);

    /**
     * 引用边（子件 → 父件）。重建时用它把 BOM 图装进内存，一次装载而不是逐层递归查询。
     *
     * <p>DISTINCT 是必要的：同一个父子对可能出现在多个视图（设计/制造）的结构里，
     * 不去重会让"跨机型数"被视图数量放大 —— 而视图数量是可配的，
     * 于是加一个视图会让一批物料凭空变成通用件。
     */
    @Select("""
            SELECT DISTINCT bl.child_part_id AS child_part_id, prv.part_id AS parent_part_id
              FROM bom_line bl
              JOIN bom_structure bs
                ON bs.id = bl.structure_id AND bs.tenant_id = #{tenantId} AND bs.deleted_at = 0
              JOIN part_revision prv
                ON prv.id = bs.parent_part_revision_id AND prv.tenant_id = #{tenantId} AND prv.deleted_at = 0
             WHERE bl.tenant_id = #{tenantId} AND bl.deleted_at = 0
            """)
    List<Map<String, Object>> parentEdges(@Param("tenantId") long tenantId);

    /** 单个物料的 BOM 最后改动时间，用于判定已有统计是否过期 */
    @Select("""
            SELECT MAX(bl.updated_at)
              FROM bom_line bl
              JOIN bom_structure bs
                ON bs.id = bl.structure_id AND bs.tenant_id = #{tenantId} AND bs.deleted_at = 0
             WHERE bl.tenant_id = #{tenantId} AND bl.deleted_at = 0 AND bl.child_part_id = #{partId}
            """)
    LocalDateTime lastChangedAtOf(@Param("tenantId") long tenantId, @Param("partId") long partId);

    /**
     * 批量 upsert（按 {@code uk_pus_part(part_id)} 冲突即更新）。
     *
     * <p>为什么不用"先删再插"：删除瞬间窗口里统计是空的，
     * 而这是会被定时任务与界面同时读的表 —— 空窗口表现为"所有物料的使用数都是 0"。
     *
     * <p>行别名语法 {@code AS nr}（MySQL 8.0.19+）而不是已废弃的 {@code VALUES(col)}。
     */
    @Insert("""
            <script>
            INSERT INTO part_usage_stat
                (id, tenant_id, part_id, model_count, usage_count, last_used_at, is_general_part, refreshed_at)
            VALUES
                <foreach collection="rows" item="r" separator=",">
                (#{r.id}, #{r.tenantId}, #{r.partId}, #{r.modelCount}, #{r.usageCount},
                 #{r.lastUsedAt}, #{r.isGeneralPart}, #{r.refreshedAt})
                </foreach>
            AS nr
            ON DUPLICATE KEY UPDATE
                model_count   = nr.model_count,
                usage_count   = nr.usage_count,
                last_used_at  = nr.last_used_at,
                is_general_part = nr.is_general_part,
                refreshed_at  = nr.refreshed_at
            </script>
            """)
    int batchUpsert(@Param("rows") List<PartUsageStat> rows);
}
