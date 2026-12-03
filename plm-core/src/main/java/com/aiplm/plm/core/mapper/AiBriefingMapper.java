package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.AiBriefing;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 工作台简报：缓存读写 + 简报事实的几条专用查询。
 *
 * <p>事实查询放在这里而不是各领域 Mapper：口径（"什么算我的待办"）是简报专用的，
 * 不该让改物料 / 变更列表的人顺手影响到它。
 */
public interface AiBriefingMapper extends BaseMapper<AiBriefing> {

    /** 我检出中的物料（最新迭代、未删） */
    @Select("""
            SELECT p.part_number AS code, p.name AS name, pr.revision AS revision, pi.display_version AS version,
                   pi.checked_out_at AS checkedOutAt
              FROM part_iteration pi
              JOIN part_revision pr ON pr.id = pi.part_revision_id AND pr.deleted_at = 0
              JOIN part p ON p.id = pr.part_id AND p.deleted_at = 0
             WHERE pi.tenant_id = #{tenantId} AND pi.deleted_at = 0
               AND pi.checked_out = 1 AND pi.checked_out_by = #{userId}
             ORDER BY pi.checked_out_at
             LIMIT #{limit}
            """)
    List<Map<String, Object>> myPartCheckouts(@Param("tenantId") long tenantId, @Param("userId") long userId,
                                              @Param("limit") int limit);

    /** 我检出中的文档 */
    @Select("""
            SELECT d.doc_number AS code, d.name AS name, dr.revision AS revision, di.display_version AS version,
                   di.checked_out_at AS checkedOutAt
              FROM doc_iteration di
              JOIN doc_revision dr ON dr.id = di.doc_revision_id AND dr.deleted_at = 0
              JOIN doc d ON d.id = dr.doc_id AND d.deleted_at = 0
             WHERE di.tenant_id = #{tenantId} AND di.deleted_at = 0
               AND di.checked_out = 1 AND di.checked_out_by = #{userId}
             ORDER BY di.checked_out_at
             LIMIT #{limit}
            """)
    List<Map<String, Object>> myDocCheckouts(@Param("tenantId") long tenantId, @Param("userId") long userId,
                                             @Param("limit") int limit);

    /**
     * 未结束的变更单：我发起 / 我负责的，或处于给定状态（待审批）的。
     * 结束态（CLOSED / CANCELLED / REJECTED）不算待办。
     */
    @Select("""
            <script>
            SELECT id, change_no AS changeNo, change_type AS changeType, name, state_code AS stateCode,
                   priority, target_date AS targetDate, emergency, author_id AS authorId, assignee_id AS assigneeId
              FROM change_item
             WHERE tenant_id = #{tenantId} AND deleted_at = 0
               AND state_code NOT IN ('CLOSED','CANCELLED','REJECTED')
               AND (author_id = #{userId} OR assignee_id = #{userId}
                    <if test="approveStates != null and approveStates.size() > 0">
                    OR state_code IN <foreach collection="approveStates" item="s" open="(" separator="," close=")">#{s}</foreach>
                    </if>)
             ORDER BY target_date IS NULL, target_date, id
             LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> openChanges(@Param("tenantId") long tenantId, @Param("userId") long userId,
                                          @Param("approveStates") List<String> approveStates,
                                          @Param("limit") int limit);
}
