package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.BomClosure;
import com.aiplm.plm.core.dto.UsedByVO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * BOM 闭包表读写。
 *
 * <p>闭包表是"派生数据"，重建策略是<b>整体重算</b>而不是增量维护 ——
 * 增量维护看着省，但它要求每个改动 BOM 的入口都记得同步闭包表，
 * 漏一个入口就是"反查少一批父件"，而这种错不报错、只答错。
 * 整体重算只有一个入口（发布），漏不了。
 */
public interface BomClosureMapper extends BaseMapper<BomClosure> {

    @Delete("DELETE FROM bom_closure WHERE structure_id = #{structureId}")
    int deleteByStructure(@Param("structureId") Long structureId);

    @Select("SELECT COUNT(*) FROM bom_closure WHERE structure_id = #{structureId}")
    int countByStructure(@Param("structureId") Long structureId);

    /**
     * 闭包表里有多少条以该件为后代的记录。
     *
     * <p>反查接口要在"0 条"时区分两种原因：真的没人用，还是**闭包没建**。
     * 用 {@code idx_bc_desc_part} 走一次覆盖计数，成本可忽略，
     * 但能把"未发布"这个中间态从"没有父件"里摘出来。
     */
    @Select("SELECT COUNT(*) FROM bom_closure WHERE tenant_id = #{tenantId} AND descendant_part_id = #{partId}")
    int countByDescendant(@Param("tenantId") Long tenantId, @Param("partId") Long partId);

    /**
     * 批量写入闭包行。
     *
     * <p>一条 SQL 插 N 行，而不是 N 条 insert：3000 节点 BOM 的闭包有上万行，
     * 逐行插入光网络往返就够呛。这也要求 id 由调用方生成（见 IdWorker）。
     */
    @Insert("""
            <script>
            INSERT INTO bom_closure
                (id, tenant_id, structure_id, ancestor_part_id, descendant_part_id, depth, path_line)
            VALUES
            <foreach collection="list" item="c" separator=",">
                (#{c.id}, #{c.tenantId}, #{c.structureId}, #{c.ancestorPartId},
                 #{c.descendantPartId}, #{c.depth}, #{c.pathLine})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<BomClosure> list);

    /**
     * 全局反查：「这个零件被哪些父件用到」。
     *
     * <p>这是 P2 验收第 3 条。条件里<b>没有 structure_id</b>（问的是跨所有树），
     * 所以 V1.0 的 {@code idx_bc_desc(structure_id, descendant_part_id, depth)}
     * 用不上 —— 第一列不参与条件，索引失效。V1.9 因此补了
     * {@code idx_bc_desc_part(descendant_part_id, tenant_id, depth)}。
     *
     * <p>{@code state_code='RELEASED'} 的靠前排序是给用户的暗示：
     * 已发布的引用更要紧（改它必须走变更单）。
     */
    @Select("""
            SELECT c.structure_id      AS structureId,
                   c.ancestor_part_id  AS ancestorPartId,
                   c.depth             AS depth,
                   c.path_line         AS pathLine,
                   p.part_number       AS ancestorPartNumber,
                   p.name              AS ancestorPartName,
                   p.part_category     AS ancestorPartCategory,
                   s.view_code         AS viewCode,
                   s.state_code        AS stateCode,
                   (SELECT pr.revision FROM part_revision pr
                     WHERE pr.id = s.parent_part_revision_id) AS parentRevision
              FROM bom_closure c
              JOIN bom_structure s ON s.id = c.structure_id AND s.deleted_at = 0
              JOIN part p          ON p.id = c.ancestor_part_id AND p.deleted_at = 0
             WHERE c.tenant_id = #{tenantId}
               AND c.descendant_part_id = #{partId}
             ORDER BY (s.state_code = 'RELEASED') DESC, c.depth, p.part_number
             LIMIT #{limit}
            """)
    List<UsedByVO> reverseLookup(@Param("tenantId") Long tenantId,
                                 @Param("partId") Long partId,
                                 @Param("limit") int limit);

    /**
     * 内容里含这个件的所有结构 id（E7 祖先失效用）。
     *
     * <p>闭包行 {@code (structure_id=X, ancestor, descendant=P)} 的含义是
     * "在 X 展开的结果里 P 出现过"，也就是 <b>X 的内容 = 含 P 的整棵子树</b>。
     * 于是 P 自己的 BOM 一动，凡是这里有行的 X，它们的快照都不再等于"发布那一刻"。
     *
     * <p>为什么敢用闭包来圈定范围，而环检测不用（那里明确禁用了闭包）：
     * 环检测要的是<b>不允许漏</b>（漏一个 = 允许造出一个打不开的 BOM）；
     * 而这里是缓存失效，失效方向是<b>宁可多失效也不能漏</b>的同一边 ——
     * 多失效只会退回实时展开（慢一点、答案对），漏失效才会答错。
     * 闭包滞后于编辑态，滞后在这里恰好落在"多失效"那一侧，所以用得。
     */
    @Select("SELECT DISTINCT structure_id FROM bom_closure WHERE descendant_part_id = #{partId}")
    List<Long> structureIdsContaining(@Param("partId") Long partId);

    /**
     * 某零件在某棵树里的祖先链（含层号路径）。
     *
     * <p>变更影响分析（P3）要靠它把"影响到了哪一条装配路径"讲清楚 ——
     * 只说"影响 3 个父件"没用，用户要知道是哪条路径上的哪一行。
     */
    @Select("""
            SELECT c.ancestor_part_id AS ancestorPartId,
                   c.depth            AS depth,
                   c.path_line        AS pathLine
              FROM bom_closure c
             WHERE c.structure_id = #{structureId}
               AND c.descendant_part_id = #{partId}
             ORDER BY c.depth
            """)
    List<BomClosure> ancestorsOf(@Param("structureId") Long structureId,
                                 @Param("partId") Long partId);
}
