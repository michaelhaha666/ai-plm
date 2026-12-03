package com.aiplm.plm.common.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;

/**
 * 只有主键与租户的最小实体基类。
 *
 * <p><b>为什么要从 {@link BaseEntity} 里再拆出这一层</b>：
 * 库里的表在"有没有 {@code deleted_at}"上并不一致，而且是<em>有意</em>不一致的：
 * <ul>
 *   <li>{@code deleted_at} 的语义是「这一行支持被停用」—— 业务对象需要它；</li>
 *   <li>而 {@code sys_object_ext_state}（外部状态投影，外部一改就整行替换）、
 *       {@code sys_conversion_job}（转换任务，跑完即历史）这类表不需要软删，
 *       给它们加 {@code deleted_at} 只会多出一个永远为 0 的列。</li>
 * </ul>
 *
 * <p>但"没有 {@code deleted_at}"并不等于"没有审计列"—— 这两个维度是独立的。
 * 如果只有 {@link BaseEntity} 和 {@link BaseAuditEntity} 两个基类，
 * "有租户、有审计、无软删"这种形状就只能手写实体，
 * 而手写实体正是本轮事故的成因（字段与列对不上，且无人校验）。
 *
 * <p>所以拆成三层，形状与基类一一对应：
 * <pre>
 *   BaseIdEntity      id + tenant_id
 *     ├─ BaseEntity        + deleted_at
 *     │    └─ BaseAuditEntity  + created_by/created_at/updated_by/updated_at
 *     └─ BaseTimeEntity        + created_by/created_at/updated_by/updated_at
 * </pre>
 *
 * <p>依然有形状不能覆盖的表（例如无 {@code tenant_id} 且无审计列的纯子表
 * {@code bom_substitute_group_member}），那些表继续手写实体 ——
 * 但必须通过 {@code .workbuddy/tmp/check_entity_columns.py} 这道闸门。
 * <b>闸门才是保证，基类只是便利。</b>
 */
@Getter
@Setter
public class BaseIdEntity implements Serializable {

    /** 雪花 ID（MyBatis-Plus ASSIGN_ID 生成）。全库统一 BIGINT UNSIGNED，不用 UUID */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 多租户隔离键。P1 阶段固定 1，取值统一走 TenantContext */
    private Long tenantId;
}
