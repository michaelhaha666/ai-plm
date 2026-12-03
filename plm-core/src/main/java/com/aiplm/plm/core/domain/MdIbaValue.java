package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 属性值。对应 {@code md_iba_value} 表。
 *
 * <p><b>三列一体的设计，是本项目最值得解释的一处：</b>
 * <ul>
 *   <li>{@code valueJson} —— 全量值，无损。任何类型的原值都在这里，是<b>唯一真相</b>。</li>
 *   <li>{@code valueText} —— 文本投影，给 {@code idx_iba_search} 用。
 *       数值会做<b>定宽偏移编码</b>，使字符串比较等价于数值比较（见 {@code IbaProjection}）。</li>
 *   <li>{@code valueNum} —— 数值投影，给范围查询用。</li>
 * </ul>
 * 对照 ck-plm：它只有 {@code value_json}，于是<b>无法建索引</b>，属性检索只能全表扫 JSON。
 * 这里拆出两个投影列是有意的代价 —— 空间换"10 万条物料下按材质检索 &lt;500ms"。
 *
 * <p><b>投影列必须与 JSON 在同一事务内写入</b>，否则三列会漂移，
 * 出现"详情页看得到、检索搜不到"这种最难查的脏数据。
 */
@Getter
@Setter
@ToString
@TableName("md_iba_value")
public class MdIbaValue {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    /** PART / DOCUMENT / CHANGE_ORDER … */
    private String entityType;

    private Long entityId;

    /**
     * 值最终归属的业务对象类型。见 V1_8 迁移的说明。
     *
     * <p>{@code entity_type='PART_ITERATION'} 时恒为 {@code "PART"}。
     */
    private String ownerType;

    /**
     * 值最终归属的业务对象 id。
     *
     * <p><b>这是冗余列</b>，与 {@code valueText} / {@code valueNum} 同一条纪律：
     * 必须与 {@code valueJson} 在同一事务内写入。它的作用是让"按属性检索"
     * 不必经三层 JOIN 回到 part —— 实测把 809ms 压到几十毫秒。
     * 漏写它不会报错，只会"搜不到这个件"，所以要靠自检断言钉住。
     */
    private Long ownerId;

    private String ibaCode;

    /** 全量值（JSON）。唯一真相 */
    private String valueJson;

    /** 文本投影，参与 idx_iba_search */
    private String valueText;

    /** 数值投影，参与 idx_iba_num 范围查询 */
    private BigDecimal valueNum;

    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    @TableField(insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
