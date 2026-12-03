package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseTimeEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 外部域状态的投影（"两个事实并存互不覆盖"的落点）。对应 {@code sys_object_ext_state} 表。
 *
 * <p>★ <b>为什么不给 {@code part} 加一个 {@code purchase_enabled} 列</b>：
 * 那是"把 ERP 的事实搬进 PLM 的字段"，后果有两个，第二个才是致命的：
 * <ol>
 *   <li>接第三个域（质量、MES）又要加列，加第三次就该重构了；</li>
 *   <li><b>PLM 自己的「设计停用」会被 ERP 的「采购停用」覆盖掉</b> ——
 *       同一个物料同时处于"设计上停用"和"采购上停用"是完全可能的，
 *       塞进一个布尔列就只能表示一个，另一个事实被静默丢失。</li>
 * </ol>
 * 本表把外部状态存成独立行，于是两个事实各占一行、各自有来源域：
 * {@code domainCode} 说明"这是谁说的"，PLM 自己的状态仍然在 PLM 自己的列里。
 *
 * <p>{@code isBlocking} 表示该状态是否阻断本地业务（如采购停用阻断"可采购"闸门）。
 * 闸门读的是"有没有 blocking 的域"，而不是某个具体外部状态值 ——
 * 外部域新增一个状态值时不需要改 PLM 代码。
 *
 * <p>本表<b>没有 deleted_at</b>：外部事实变了就整行 UPDATE 覆盖
 * （{@code uk_obj_ext_state} 保证一个 owner + 一个域只有一条），
 * 软删在这里没有语义。这也解释了它为什么继承 {@code BaseTimeEntity} 而不是
 * {@code BaseAuditEntity} —— 有没有软删与有没有审计是两个独立维度。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_object_ext_state")
public class SysObjectExtState extends BaseTimeEntity {

    /** 对应列 owner_type（NOT NULL） */
    private String ownerType;

    /** 对应列 owner_id（NOT NULL） */
    private Long ownerId;

    /** 对应列 domain_code（NOT NULL） */
    private String domainCode;

    /** 外部域状态值，语义由外部域解释（如 ERP 的 PURCHASE_OBSOLETE）（NOT NULL） */
    private String stateCode;

    /** 对应列 state_label */
    private String stateLabel;

    /** 该状态是否阻断本地业务（如采购停用阻断"可采购"闸门）（NOT NULL） */
    private Boolean isBlocking;

    /** 对应列 valid_from */
    private java.time.LocalDateTime validFrom;

    /** 对应列 valid_to */
    private java.time.LocalDateTime validTo;

    /** 对应列 synced_at */
    private java.time.LocalDateTime syncedAt;

    /** 对应列 remark */
    private String remark;
}
