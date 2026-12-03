package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 变更基表（ECR / ECO 共用）。
 *
 * <p>查询一律走 {@code change_type} + 软删条件：ECR 与 ECO 在同一张表里，
 * 漏掉 {@code change_type} 的查询会把"申请"和"单"混在一个列表里 ——
 * 用户在列表里看到两个同名编号，无法判断哪个是要执行的。
 */
public interface ChangeItemMapper extends BaseMapper<ChangeItem> {

    /**
     * ★ 待补签的紧急变更 —— 一张"先斩后奏还没补票"的清单。
     *
     * <p>它能不能被单独筛出来，决定了快车道到底有没有审计：
     * 补签不是装饰，它是"有人事后复核过"的证据。缺了这张清单，
     * 快车道就成了一条绕过审批的合法通道，而没人知道上面欠着多少笔。
     */
    @Select("""
            SELECT * FROM change_item
             WHERE tenant_id = #{tenantId} AND deleted_at = 0
               AND countersign_state = 'PENDING'
             ORDER BY emergency_at
            """)
    List<ChangeItem> pendingCountersign(@Param("tenantId") Long tenantId);
}
