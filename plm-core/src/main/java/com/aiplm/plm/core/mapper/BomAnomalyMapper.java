package com.aiplm.plm.core.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * BOM 语义异常提示的取数（V1_38）。
 *
 * <p>「历史」一律只看<b>其它父件</b>、<b>已发布</b>、<b>父件最新大版本</b>、<b>同一视图</b>的结构：
 * 自己的旧版本会把"一直这么写"误当成"大家都这么写"；同一父件的多个大版本只能算一票。
 * 只有 COUNT / 明细行，没有 MIN/MAX 聚合（坑 31），resultType=map 安全。
 */
public interface BomAnomalyMapper {

    /** 结构头：父件 id / 编码与视图 */
    @Select("""
            SELECT s.id AS structureId, s.view_code AS viewCode, s.state_code AS stateCode,
                   pr.part_id AS parentPartId, p.part_number AS parentPartNumber, p.name AS parentPartName
              FROM bom_structure s
              JOIN part_revision pr ON pr.id = s.parent_part_revision_id
              JOIN part p ON p.id = pr.part_id
             WHERE s.id = #{structureId} AND s.tenant_id = #{tenantId} AND s.deleted_at = 0
            """)
    Map<String, Object> structureHead(@Param("tenantId") long tenantId, @Param("structureId") long structureId);

    /** 子件的类型名与材质（取所引用大版本的最新小版本上的 MATERIAL 属性） */
    @Select("""
            <script>
            SELECT r.id AS revisionId, p.id AS partId, p.part_number AS partNumber, p.name AS name,
                   t.name AS typeName, COALESCE(v.value_text, JSON_UNQUOTE(v.value_json)) AS material
              FROM part_revision r
              JOIN part p ON p.id = r.part_id
              LEFT JOIN md_type_definition t ON t.id = p.type_id
              LEFT JOIN part_iteration i ON i.part_revision_id = r.id AND i.latest = 1 AND i.deleted_at = 0
              LEFT JOIN md_iba_value v ON v.entity_type = 'PART_ITERATION' AND v.entity_id = i.id
                                      AND v.iba_code = 'MATERIAL'
             WHERE r.tenant_id = #{tenantId}
               AND r.id IN <foreach collection="revisionIds" item="x" open="(" separator="," close=")">#{x}</foreach>
            </script>
            """)
    List<Map<String, Object>> childInfo(@Param("tenantId") long tenantId,
                                        @Param("revisionIds") Collection<Long> revisionIds);

    /** 这些子件在其它父件的已发布 BOM 里的用量（每个父件只算最新大版本） */
    @Select("""
            <script>
            SELECT l.child_part_id AS childPartId, l.quantity AS qty, l.unit AS unit, pp.part_number AS parent
              FROM bom_line l
              JOIN bom_structure s ON s.id = l.structure_id AND s.deleted_at = 0 AND s.state_code = 'RELEASED'
                                  AND s.view_code = #{viewCode}
              JOIN part_revision pr ON pr.id = s.parent_part_revision_id AND pr.latest = 1 AND pr.deleted_at = 0
              JOIN part pp ON pp.id = pr.part_id
             WHERE l.tenant_id = #{tenantId} AND l.deleted_at = 0
               AND pr.part_id &lt;&gt; #{parentPartId}
               AND l.child_part_id IN <foreach collection="childIds" item="x" open="(" separator="," close=")">#{x}</foreach>
            </script>
            """)
    List<Map<String, Object>> historyQuantities(@Param("tenantId") long tenantId, @Param("viewCode") String viewCode,
                                                @Param("parentPartId") long parentPartId,
                                                @Param("childIds") Collection<Long> childIds);

    /** 含这些子件中任一个的其它已发布 BOM（结构 id），用于算"常一起用的件" */
    @Select("""
            <script>
            SELECT DISTINCT l.structure_id
              FROM bom_line l
              JOIN bom_structure s ON s.id = l.structure_id AND s.deleted_at = 0 AND s.state_code = 'RELEASED'
                                  AND s.view_code = #{viewCode}
              JOIN part_revision pr ON pr.id = s.parent_part_revision_id AND pr.latest = 1 AND pr.deleted_at = 0
             WHERE l.tenant_id = #{tenantId} AND l.deleted_at = 0
               AND pr.part_id &lt;&gt; #{parentPartId}
               AND l.child_part_id IN <foreach collection="childIds" item="x" open="(" separator="," close=")">#{x}</foreach>
             LIMIT #{limit}
            </script>
            """)
    List<Long> peerStructures(@Param("tenantId") long tenantId, @Param("viewCode") String viewCode,
                              @Param("parentPartId") long parentPartId, @Param("childIds") Collection<Long> childIds,
                              @Param("limit") int limit);

    /** 这些结构的全部子件（带编码、名称、父件编码） */
    @Select("""
            <script>
            SELECT l.structure_id AS structureId, l.child_part_id AS childPartId, c.part_number AS partNumber,
                   c.name AS name, pp.part_number AS parent
              FROM bom_line l
              JOIN part c ON c.id = l.child_part_id
              JOIN bom_structure s ON s.id = l.structure_id
              JOIN part_revision pr ON pr.id = s.parent_part_revision_id
              JOIN part pp ON pp.id = pr.part_id
             WHERE l.tenant_id = #{tenantId} AND l.deleted_at = 0
               AND l.structure_id IN <foreach collection="structureIds" item="x" open="(" separator="," close=")">#{x}</foreach>
            </script>
            """)
    List<Map<String, Object>> structureChildren(@Param("tenantId") long tenantId,
                                                @Param("structureIds") Collection<Long> structureIds);
}
