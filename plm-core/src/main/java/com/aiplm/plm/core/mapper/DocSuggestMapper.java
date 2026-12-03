package com.aiplm.plm.core.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 密级与发放范围建议的取数（V1_39）。只读；全部只看<b>其它</b>文档（不拿自己证明自己）。
 */
public interface DocSuggestMapper {

    /** 与本文档关联同一批物料的其它文档，及其密级 */
    @Select("""
            <script>
            SELECT DISTINCT d.doc_number AS docNumber, d.security_level_code AS level
              FROM doc_part_link l
              JOIN part_revision pr ON pr.id = l.part_revision_id
              JOIN doc d ON d.id = l.doc_id AND d.deleted_at = 0
             WHERE l.tenant_id = #{tenantId} AND l.deleted_at = 0 AND d.id &lt;&gt; #{docId}
               AND d.security_level_code IS NOT NULL
               AND pr.part_id IN <foreach collection="partIds" item="x" open="(" separator="," close=")">#{x}</foreach>
            </script>
            """)
    List<Map<String, Object>> peerLevels(@Param("tenantId") long tenantId, @Param("docId") long docId,
                                         @Param("partIds") Collection<Long> partIds);

    /** 同一文件夹里其它文档的密级分布 */
    @Select("""
            SELECT security_level_code AS level, COUNT(*) AS cnt
              FROM doc
             WHERE tenant_id = #{tenantId} AND deleted_at = 0 AND folder_id = #{folderId} AND id <> #{docId}
               AND security_level_code IS NOT NULL
             GROUP BY security_level_code
            """)
    List<Map<String, Object>> folderLevels(@Param("tenantId") long tenantId, @Param("folderId") long folderId,
                                           @Param("docId") long docId);

    /**
     * 历史发放对象：发过「关联同一批物料的文档」或「同类型文档」的对象，按发放次数排。
     * samePart = 其中有几次是同件文档（比同类文档更有说服力）。
     */
    @Select("""
            <script>
            SELECT t.grantee_type AS granteeType, t.grantee_id AS granteeId, t.grantee_name AS granteeName,
                   COUNT(DISTINCT t.distribution_id) AS times,
                   COUNT(DISTINCT CASE WHEN d.id IN (
                        SELECT l.doc_id FROM doc_part_link l JOIN part_revision pr ON pr.id = l.part_revision_id
                         WHERE l.deleted_at = 0
                           <if test="partIds != null and partIds.size() > 0">
                           AND pr.part_id IN <foreach collection="partIds" item="x" open="(" separator="," close=")">#{x}</foreach>
                           </if>
                           <if test="partIds == null or partIds.size() == 0"> AND 1 = 0 </if>
                   ) THEN t.distribution_id END) AS samePart,
                   SUBSTRING_INDEX(GROUP_CONCAT(DISTINCT d.doc_number ORDER BY d.doc_number SEPARATOR ','), ',', 3) AS docs
              FROM doc_distribution_target t
              JOIN doc_revision dr ON dr.id = t.doc_revision_id
              JOIN doc d ON d.id = dr.doc_id AND d.deleted_at = 0
             WHERE t.tenant_id = #{tenantId} AND d.id &lt;&gt; #{docId}
               AND (d.type_id = #{typeId}
                    <if test="partIds != null and partIds.size() > 0">
                    OR d.id IN (SELECT l.doc_id FROM doc_part_link l JOIN part_revision pr ON pr.id = l.part_revision_id
                                 WHERE l.deleted_at = 0
                                   AND pr.part_id IN <foreach collection="partIds" item="x" open="(" separator="," close=")">#{x}</foreach>)
                    </if>)
             GROUP BY t.grantee_type, t.grantee_id, t.grantee_name
             ORDER BY samePart DESC, times DESC
             LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> pastGrantees(@Param("tenantId") long tenantId, @Param("docId") long docId,
                                           @Param("typeId") Long typeId, @Param("partIds") Collection<Long> partIds,
                                           @Param("limit") int limit);
}
