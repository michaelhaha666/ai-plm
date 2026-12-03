package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeNoticeRecipient;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 变更通知的收件人与回执。 */
public interface ChangeNoticeRecipientMapper extends BaseMapper<ChangeNoticeRecipient> {

    @Select("""
            SELECT * FROM change_notice_recipient
             WHERE notice_id = #{noticeId}
             ORDER BY id
            """)
    List<ChangeNoticeRecipient> ofNotice(@Param("noticeId") Long noticeId);

    /**
     * 我收到的通知（USER 直比 + ROLE 展开）。
     *
     * <p>ORG 刻意不展开：组织是层级结构，一层层展开会把"通知了某个部门"
     * 变成几百行回执，而真正要签收的是具体的人。
     */
    // ★ sys_user_role **没有 deleted_at 列**（V1_10 只给它补了审计列）——
    //   照抄别处的 `AND ur.deleted_at = 0` 会直接 SQL 报错，而且是在"我收到的通知"
    //   这种天天要用的页面上炸。引用一张表之前先确认它有哪些列。
    @Select("""
            SELECT r.* FROM change_notice_recipient r
             WHERE r.tenant_id = #{tenantId}
               AND ((r.recipient_type = 'USER' AND r.recipient_id = #{userId})
                 OR (r.recipient_type = 'ROLE' AND r.recipient_id IN
                    (SELECT ur.role_id FROM sys_user_role ur WHERE ur.user_id = #{userId})))
             ORDER BY r.id DESC
            """)
    List<ChangeNoticeRecipient> mine(@Param("tenantId") Long tenantId, @Param("userId") Long userId);
}
