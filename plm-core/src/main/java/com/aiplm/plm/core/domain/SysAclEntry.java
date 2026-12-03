package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 对象级 ACL 条目。对应 {@code sys_acl_entry} 表。
 *
 * <p>这是"容器 → 对象"两级授权模型（对齐 Windchill 的 Domain + ACL）：
 * {@code target_type='CONTAINER', target_id=0} 是租户级默认权限，对象上的条目按更具体者优先覆写。
 *
 * <p>没有 {@code deleted_at}：撤权是物理删除。
 * 唯一键 {@code (target_type, target_id, grantee_type, grantee_id)} 保证
 * "同一主体对同一对象只有一行"，避免多条权限互相打架导致判定结果依赖行序。
 */
@Getter
@Setter
@ToString
@TableName("sys_acl_entry")
public class SysAclEntry {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    /** CONTAINER / DOCUMENT / PART / ... */
    private String targetType;

    private Long targetId;

    /** USER / ROLE / ORG */
    private String granteeType;

    private Long granteeId;

    /** 位图，见 {@code PermBits}。**位序不可重排** */
    private Long permBits;

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
