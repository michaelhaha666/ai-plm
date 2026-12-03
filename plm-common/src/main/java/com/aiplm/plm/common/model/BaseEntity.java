package com.aiplm.plm.common.model;

import lombok.Getter;
import lombok.Setter;

/**
 * 「有租户、有软删、无审计」的实体基类。
 *
 * <p>字段拆到了 {@link BaseIdEntity}（id + tenantId），本类只加 {@code deleted_at}。
 * 这样做的原因见 {@link BaseIdEntity} 的类注释：库里的表在
 * 「有没有 deleted_at」与「有没有审计列」两个维度上各自独立，
 * 基类必须能拼出这些组合，否则就只能手写实体 —— 而手写正是本轮事故的成因。
 *
 * <p><b>为什么不做成 MyBatis-Plus 的 {@code @TableLogic} 自动逻辑删除？</b>
 * 因为本方案的约定是 {@code deleted_at} = 0 表示存活、非 0 表示删除时刻的毫秒时间戳，
 * 且它参与唯一索引 {@code (tenant_id, code, deleted_at)}。若用 MyBatis-Plus 默认的
 * "删除值 = 1" 语义，第二条被删除的记录会撞上第一条（都是 1）——唯一索引直接失效。
 * 所以软删必须写各自的当前时间戳，由 Service 层显式执行，不走框架默认值。
 */
@Getter
@Setter
public class BaseEntity extends BaseIdEntity {

    /** 0 = 存活；非 0 = 删除时刻毫秒时间戳 */
    private Long deletedAt;
}
