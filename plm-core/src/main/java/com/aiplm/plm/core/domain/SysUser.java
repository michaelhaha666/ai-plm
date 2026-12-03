package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 用户。对应 {@code sys_user} 表。
 *
 * <p>{@code password} 存 <b>BCrypt</b> 散列（60 字符，自带盐与代价因子），绝不存明文、
 * 也不存可逆加密 —— 后者等于给拖库者直接送口令。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_user")
public class SysUser extends BaseAuditEntity {

    private String username;

    /**
     * BCrypt 散列。标 {@code NEVER} 让它在所有 <b>写</b> 语句里被显式控制 ——
     * 见 {@code UserServiceImpl}：改资料时不带它，改口令时才带。
     *
     * <p>为什么不靠"查出来再改"：那样会把散列一路带到前端 DTO 里，
     * 一次疏忽就泄露。这里从映射层就禁止它被顺手带进 UPDATE。
     */
    @TableField(insertStrategy = FieldStrategy.NOT_NULL, updateStrategy = FieldStrategy.NEVER)
    private String password;

    private String displayName;

    private String email;

    private String phone;

    /** 人员密级上限 → md_dict(SECURITY_LEVEL)。ACL 校验时比较 rank */
    @TableField("clearance_level")
    private String clearanceLevel;

    private Long orgId;

    private Boolean enabled;

    private Boolean locked;
}
