package com.aiplm.plm.core.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 分类建议 / 分类树起草的取数（V1_39）。只读。
 */
public interface ClassifyQueryMapper {

    /** 未归类物料（最近的在前）。起草分类树只看这些：已归类的不该被一棵新树重新切一遍 */
    @Select("""
            SELECT id, name FROM part
             WHERE tenant_id = #{tenantId} AND deleted_at = 0 AND classification_id IS NULL
             ORDER BY id DESC
             LIMIT #{limit}
            """)
    List<Map<String, Object>> unclassified(@Param("tenantId") long tenantId, @Param("limit") int limit);

    /** 未归类物料按 id 倒序分页（键集分页：beforeId 为上一页最小 id，首页传 null）—— 预览与执行都要扫全量，不能只看一页 */
    @Select("""
            <script>
            SELECT id, name FROM part
             WHERE tenant_id = #{tenantId} AND deleted_at = 0 AND classification_id IS NULL
               <if test="beforeId != null"> AND id &lt; #{beforeId} </if>
             ORDER BY id DESC
             LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> unclassifiedPage(@Param("tenantId") long tenantId, @Param("beforeId") Long beforeId,
                                               @Param("limit") int limit);

    /** 已归类的相似件（ngram 全文索引按相关度召回，V1_36）：分类建议的近邻投票依据 */
    @Select("""
            <script>
            SELECT p.id AS id, p.part_number AS partNumber, p.name AS name, p.classification_id AS clsId,
                   MATCH(p.name) AGAINST(#{query} IN NATURAL LANGUAGE MODE) AS score
              FROM part p
             WHERE p.tenant_id = #{tenantId} AND p.deleted_at = 0 AND p.classification_id IS NOT NULL
               AND MATCH(p.name) AGAINST(#{query} IN NATURAL LANGUAGE MODE)
               <if test="excludeId != null"> AND p.id &lt;&gt; #{excludeId} </if>
             ORDER BY score DESC
             LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> classifiedNeighbors(@Param("tenantId") long tenantId, @Param("query") String query,
                                                  @Param("excludeId") Long excludeId, @Param("limit") int limit);
}
