package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 用户-角色关联。对应 {@code sys_user_role} 表。
 *
 * <p>纯关联表：没有 {@code deleted_at}（解除关联就是物理删除，这张表不需要审计痕迹，
 * 变更留下的记录在 {@code sys_audit_log} 里），所以不继承 BaseEntity。
 */
@Getter
@Setter
@ToString
@TableName("sys_user_role")
public class SysUserRole {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private Long roleId;

    /** 只读，由 DB 默认值写入 */
    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
