package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * ECO → 它要落实的 ECR（{@code change_order_request}，N:M）。
 *
 * <p>一个 ECO 可以合并多个 ECR 一起改（三家客户都反馈同一个轴承断货，
 * 三个 ECR 并成一个 ECO 执行一次），这就是"合并执行"的凭据。
 *
 * <p>ECO 由人工直接创建（紧急变更）时本表为空 ——
 * 空不是脏数据，它如实表示"这个变更不是从 ECR 来的"。
 * 报表上要能分开统计"有申请依据的变更"与"直接开的变更"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_order_request")
public class ChangeOrderRequest extends BaseIdEntity {

    /** 指向 change_item 中 change_type=ECO 的行 */
    private Long ecoId;

    private Long ecrId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
