package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 生效性挂载关系。对应 {@code effectivity_ref} 表。
 *
 * <p>{@code (effectivity_id, target_type, target_id)} 唯一 —— 同一条生效性
 * 不会重复挂到同一个对象上。
 *
 * <p>{@code isExclusion=1} 表示<b>排除生效</b>（该区间内反而失效）。
 * 这个开关是必要的：现实里客户会说"2026 年 6 月到 8 月这批不用该件"，
 * 没有排除位就只能拆成两条区间，既难维护又容易漏。
 *
 * <p>本表无审计列（只有 created_at）：挂载关系是低价值的关联行，
 * 改挂载 = 删一行加一行，留 updated_by 没有意义。
 */
@Getter
@Setter
@ToString
@TableName("effectivity_ref")
public class EffectivityRef {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long effectivityId;

    /** BOM_LINE / PART_REVISION / DOCUMENT_REVISION */
    private String targetType;

    private Long targetId;

    /** 1 = 排除生效（该区间内失效） */
    private Boolean isExclusion;

    private LocalDateTime createdAt;
}
