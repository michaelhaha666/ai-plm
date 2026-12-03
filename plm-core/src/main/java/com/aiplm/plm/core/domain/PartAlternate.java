package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 全局替代（物料主数据级替代）。对应 {@code part_alternate} 表。
 *
 * <p>与行级替代（{@code bom_substitute}）的差别是<b>作用域</b>：
 * 本表挂在物料上，不限 BOM —— "这个牌子的轴承可以用那个牌子的"是物料属性，
 * 不是某张图的属性。行级替代则只在父件那一行的上下文里有效。
 *
 * <p>★ <b>{@code partLowId} / {@code partHighId} 是把无序对强行变成有序对的存储技巧</b>，
 * 不是"低优先级/高优先级"。写库前必须做规范化：
 * {@code low = min(a,b)}、{@code high = max(a,b)}。
 * 这样 {@code uk_part_alt(low, high, deleted_at)} 才能真正保证
 * 「A 可以用 B 替代」与「B 可以用 A 替代」不会各存一条 ——
 * 否则同一件事在库里有两个表示，反查时必然漏掉一半。
 * 规范化必须集中在一处（Service 层唯一入口），任何绕过它的写入都会重新制造这个问题。
 *
 * <p><b>方向性怎么办</b>：本表存的是"对称的等同关系"。若有真正的单向替代
 * （A 可代替 B，但 B 不能代替 A），{@code alternateType} 必须能表达它，
 * 且查询侧要按需过滤 —— 不要因为存储是对称的就默认语义也是对称的。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_alternate")
public class PartAlternate extends BaseAuditEntity {

    /** 恒取 id 较小者，保证有序对唯一（NOT NULL） */
    private Long partLowId;

    /** 对应列 part_high_id（NOT NULL） */
    private Long partHighId;

    /**
     * 单向替代（SUBSTITUTE / UPGRADE）时的<b>被替代方（旧料）</b>；双向替代为 null。
     *
     * <p>★ 有序对 (low, high) 解决了"A 替 B"与"B 替 A"重复存储的问题，
     * 代价是<b>方向信息没了</b>。这一列就是把方向补回来 ——
     * 没有它，单向替代只能靠 id 大小猜方向，而猜错的后果是
     * 把已停产的旧料重新领回产线（台账上看起来只是"用了一个替代料"）。
     */
    private Long sourcePartId;

    /** 对应列 alternate_type（NOT NULL） */
    private String alternateType;

    /** 对应列 alternate_quantity（NOT NULL） */
    private java.math.BigDecimal alternateQuantity;

    /** 对应列 enabled（NOT NULL） */
    private Boolean enabled;

    /** 对应列 remark */
    private String remark;
}
