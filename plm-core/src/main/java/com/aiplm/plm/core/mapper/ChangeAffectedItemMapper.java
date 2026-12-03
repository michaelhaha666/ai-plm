package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 变更影响项。 */
public interface ChangeAffectedItemMapper extends BaseMapper<ChangeAffectedItem> {

    @Select("SELECT COUNT(*) FROM change_affected_item WHERE change_id = #{changeId}")
    long countOf(@Param("changeId") Long changeId);

    /**
     * 还没执行完的影响项（UC-CHG-04 AC-1 要拿它拦住"执行变更"）。
     *
     * <p>{@code NO_CHANGE} 策略的行虽然不动对象，但它也是"已处置"——
     * 所以未完成只数 {@code exec_state = 'PENDING'}，不数 SKIPPED/DONE/FAILED。
     */
    @Select("SELECT COUNT(*) FROM change_affected_item WHERE change_id = #{changeId} AND exec_state = 'PENDING'")
    long countPending(@Param("changeId") Long changeId);

    /**
     * 一批变更单的影响项总数与未处置数（列表页用）。
     *
     * <p>一条 SQL 而不是逐个 count：列表页 20 行逐个查就是 40 条 SQL，
     * 而"批准了但影响项是空的"正是要靠这两列在列表上一眼看出来的异常态。
     */
    @Select("""
            <script>
            SELECT change_id AS changeId,
                   COUNT(*) AS cnt,
                   SUM(exec_state = 'PENDING') AS pending
              FROM change_affected_item
             WHERE change_id IN
               <foreach collection="ids" item="i" open="(" separator="," close=")">#{i}</foreach>
             GROUP BY change_id
            </script>
            """)
    List<Map<String, Object>> countByChangeIds(@Param("ids") Collection<Long> ids);

    /**
     * 按 sort_order 取还没处置的影响项 —— 执行顺序<b>必须由人排</b>，不能靠 id 顺序。
     *
     * <p>id 是雪花，顺序等于创建顺序；而"先升子件再升父件"这类次序是业务决定，
     * 评估时排好的顺序照着执行即可。
     */
    @Select("SELECT * FROM change_affected_item WHERE change_id = #{changeId} AND exec_state = 'PENDING' ORDER BY sort_order, id")
    List<ChangeAffectedItem> pendingOf(@Param("changeId") Long changeId);

    /**
     * 上业务锁（UC-CHG-03 AC-1）。
     *
     * <p>★ 条件里带 {@code locked = 0}：重复加锁不做任何事，
     * 而不是把 locked_at 刷成第二次的时间 —— 后者会让"谁在什么时候锁的"失真。
     */
    @Update("UPDATE change_affected_item SET locked = 1, locked_at = #{now}, locked_by = #{userId} "
            + "WHERE change_id = #{changeId} AND locked = 0")
    int lockAll(@Param("changeId") Long changeId, @Param("userId") Long userId,
                @Param("now") LocalDateTime now);

    /** 解锁（AC-3 取消时 / 验证通过时）。返回实际解锁行数，解锁了个寂寞也要能看出来 */
    @Update("UPDATE change_affected_item SET locked = 0, locked_at = NULL, locked_by = NULL "
            + "WHERE change_id = #{changeId} AND locked = 1")
    int unlockAll(@Param("changeId") Long changeId);

    /**
     * 这个对象正被哪些<b>未关闭</b>的变更影响（UC-CHG-03 AC-4 的"正在 ECO-xxx 变更中"）。
     *
     * <p>条件里刻意<b>不查 status 字段</b>而是用 change_item 的状态集合：
     * CLOSED / CANCELLED 之后的变更不再构成锁定，"曾经被改过"与"正在被改"是两回事。
     */
    @Select("""
            SELECT a.id
              FROM change_affected_item a
              JOIN change_item c ON c.id = a.change_id AND c.deleted_at = 0
             WHERE a.tenant_id = #{tenantId}
               AND a.target_type = #{targetType}
               AND a.target_id = #{targetId}
               AND c.state_code NOT IN ('CLOSED','CANCELLED','REJECTED')
             ORDER BY a.id
            """)
    List<Long> openItemsFor(@Param("tenantId") Long tenantId,
                            @Param("targetType") String targetType,
                            @Param("targetId") Long targetId);
}
