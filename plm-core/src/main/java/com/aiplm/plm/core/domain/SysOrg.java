package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 组织架构。对应 {@code sys_org} 表。
 *
 * <p>{@code orgPath} 是路径枚举（如 {@code /1/12/135/}），子树的"查所有下级"靠它一次 LIKE 搞定，
 * 不用递归 CTE。代价是移动节点要整棵子树重写路径 —— 组织架构极少变动，这个取舍是划算的。
 *
 * <p>本表存在的意义之一：ACL 可以授给 ORG，新入职员工只要挂到该组织就自动获得权限，
 * 不必逐个对象补授权。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_org")
public class SysOrg extends BaseAuditEntity {

    private String orgCode;

    private String name;

    private Long parentId;

    /** 路径枚举 /1/12/135/ */
    private String orgPath;

    private Integer sortOrder;

    private Boolean enabled;
}
