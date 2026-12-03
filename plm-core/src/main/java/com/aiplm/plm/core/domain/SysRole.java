package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 角色。对应 {@code sys_role} 表。
 *
 * <p>{@code role_type} 只有两个取值，语义差别很大：
 * <ul>
 *   <li>{@code PLATFORM} —— 系统内置（管理员等），不可删不可改，防止把自己锁在门外</li>
 *   <li>{@code BUSINESS} —— 客户按岗位自定义</li>
 * </ul>
 * 判据是"改坏了会不会导致没人能配权限"。会 → PLATFORM。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_role")
public class SysRole extends BaseAuditEntity {

    private String roleCode;

    private String name;

    /** PLATFORM / BUSINESS */
    private String roleType;

    private String description;
}
