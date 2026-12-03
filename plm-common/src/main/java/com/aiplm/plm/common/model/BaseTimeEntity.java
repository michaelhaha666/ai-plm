package com.aiplm.plm.common.model;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 「有租户、有审计、<b>无</b>软删」的实体基类。
 *
 * <p>适用形状：{@code tenant_id} 有、四个审计列有、{@code deleted_at} 没有。
 * 典型表：{@code sys_object_ext_state}（外部状态投影）、{@code sys_conversion_job}（转换任务）。
 *
 * <p><b>为什么这些表不需要 {@code deleted_at}</b>：
 * 它们的行不表达"业务对象的存在"，而表达"某个外部事实此刻是什么"或"某次作业跑过没有"。
 * 外部事实变了就整行替换（{@code uk_obj_ext_state} 保证一个 owner 一条），
 * 作业跑完就是历史 —— 软删这两个语义都是多余的。
 * 硬要加，唯一的效果是多一个永远为 0 的列，以及让后来人以为这里有软删逻辑。
 *
 * <p>审计时间的处理与 {@link BaseAuditEntity} 完全一致：标 {@link FieldStrategy#NEVER}，
 * 由 DB 的 {@code DEFAULT CURRENT_TIMESTAMP(3)} / {@code ON UPDATE} 维护，
 * 不用应用时钟。理由见 {@link BaseAuditEntity}。
 */
@Getter
@Setter
public class BaseTimeEntity extends BaseIdEntity {

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    private Long updatedBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
