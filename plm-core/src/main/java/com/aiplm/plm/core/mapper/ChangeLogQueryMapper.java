package com.aiplm.plm.core.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 变更执行日志问答的取数（{@code query_change_log} 工具）。
 *
 * <p>一条日志的"对象"可能是变更单本身（target_type 为空）、物料版本或文档版本：
 * 把编码一起 join 出来 —— 模型回答里点名的编码要能被引用校验认出来，靠的就是这里给全。
 */
public interface ChangeLogQueryMapper {

    @Select("""
            <script>
            SELECT l.operated_at AS at, c.change_no AS changeNo, c.change_type AS changeType, c.name AS changeName,
                   l.action AS action, l.from_state AS fromState, l.to_state AS toState, l.target_type AS targetType,
                   p.part_number AS partNumber, pr.revision AS partRevision, d.doc_number AS docNumber,
                   dr.revision AS docRevision, u.display_name AS operator, l.detail_json AS detail
              FROM change_action_log l
              JOIN change_item c ON c.id = l.change_id AND c.deleted_at = 0
              LEFT JOIN part_revision pr ON l.target_type = 'PART_REVISION' AND pr.id = l.target_id
              LEFT JOIN part p ON p.id = pr.part_id
              LEFT JOIN doc_revision dr ON l.target_type = 'DOC_REVISION' AND dr.id = l.target_id
              LEFT JOIN doc d ON d.id = dr.doc_id
              LEFT JOIN sys_user u ON u.id = l.operator_id
             WHERE l.tenant_id = #{tenantId}
               AND l.operated_at &gt;= #{since}
               <if test="changeNo != null"> AND c.change_no = #{changeNo} </if>
               <if test="action != null"> AND l.action = #{action} </if>
               <if test="partNumber != null"> AND (p.part_number = #{partNumber}
                   OR EXISTS (SELECT 1 FROM change_affected_item a JOIN part_revision ar ON ar.id = a.target_id
                                JOIN part ap ON ap.id = ar.part_id
                               WHERE a.change_id = c.id AND a.target_type = 'PART_REVISION'
                                 AND ap.part_number = #{partNumber})) </if>
             ORDER BY l.operated_at DESC, l.id DESC
             LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> query(@Param("tenantId") long tenantId, @Param("since") LocalDateTime since,
                                    @Param("changeNo") String changeNo, @Param("partNumber") String partNumber,
                                    @Param("action") String action, @Param("limit") int limit);
}
