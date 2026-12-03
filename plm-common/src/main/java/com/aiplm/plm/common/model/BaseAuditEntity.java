package com.aiplm.plm.common.model;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 带审计字段的实体基类。
 *
 * <p>{@code created_at} / {@code updated_at} 标了 {@link FieldStrategy#NEVER} —— 即插入与更新时
 * <b>都不出现在 SQL 里</b>，交给 MySQL 的 {@code DEFAULT CURRENT_TIMESTAMP(3)} 与
 * {@code ON UPDATE CURRENT_TIMESTAMP(3)} 维护。
 *
 * <p>不用 MyBatis-Plus 自动填充（MetaObjectHandler）的原因：应用服务器与数据库可能不同机器、
 * 不同时钟，一旦时间由应用写入就会出现"审计时间早于实际提交时间"的争议。DB 侧时间只有一个来源，
 * 审计链才站得住。读取不受影响 —— {@code NEVER} 只作用于写语句。
 */
@Getter
@Setter
@ToString(callSuper = true)
public class BaseAuditEntity extends BaseEntity {

    private Long createdBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    private Long updatedBy;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
