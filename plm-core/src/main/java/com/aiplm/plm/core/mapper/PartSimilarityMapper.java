package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.Part;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 相似件候选召回：走 {@code ft_part_name}（V1_36，ngram 全文索引），按相关度取前 N。
 *
 * <p>单独一个 Mapper 而不是加进 {@link PartMapper}：召回口径是相似件提示专用的，
 * 不该让物料列表 / 检索的人改 PartMapper 时顺手影响到它。
 */
public interface PartSimilarityMapper {

    @Select("""
            <script>
            SELECT id, part_number, name, type_id
              FROM part
             WHERE tenant_id = #{tenantId}
               AND deleted_at = 0
               AND MATCH(name) AGAINST(#{query} IN NATURAL LANGUAGE MODE)
               <if test="excludeId != null"> AND id &lt;&gt; #{excludeId} </if>
             ORDER BY MATCH(name) AGAINST(#{query} IN NATURAL LANGUAGE MODE) DESC
             LIMIT #{limit}
            </script>
            """)
    List<Part> recall(@Param("tenantId") long tenantId, @Param("query") String query,
                      @Param("excludeId") Long excludeId, @Param("limit") int limit);
}
