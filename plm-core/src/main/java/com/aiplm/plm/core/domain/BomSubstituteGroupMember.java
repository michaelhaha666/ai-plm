package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 成组替代的成员行（N:M 的某一侧）。对应 {@code bom_substitute_group_member} 表。
 *
 * <p>★ <b>本表没有 tenant_id、没有 deleted_at、没有任何审计列</b> ——
 * 全库唯一一张这样的业务表，<b>不是漏了</b>：
 * 它是组头的从表，租户由组头决定、生命周期跟随组头（组头没了成员就没有意义），
 * 所以不需要这些列。写代码时不要按"其它表都这样"的习惯给它加租户过滤条件 ——
 * 那会拼出一条引用不存在列的 SQL。这也是本类<b>不继承任何基类</b>的原因。
 *
 * <p>{@code memberSide} 两侧的填法由 CHECK 约束强制，两侧不同是因为语义不同：
 * <ul>
 *   <li>{@code SOURCE} 侧填 {@code bom_line_id} —— 原料侧是"<b>某一行 BOM</b>"，
 *       离开那一行就没有意义（同一物料在另一张 BOM 上不一定要跟着换）。</li>
 *   <li>{@code SUBSTITUTE} 侧填 {@code part_id} —— 替代侧是"<b>某个物料</b>"，
 *       它常常是临时拿来顶一下的库存件，压根还没进任何 BOM，所以不能要求它是一行。</li>
 * </ul>
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("bom_substitute_group_member")
public class BomSubstituteGroupMember {

    /** 雪花 ID */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 对应列 group_id（NOT NULL） */
    private Long groupId;

    /** SOURCE=原料侧 / SUBSTITUTE=替代侧（NOT NULL） */
    private String memberSide;

    /** SOURCE 侧填此项 */
    private Long bomLineId;

    /** SUBSTITUTE 侧填此项 */
    private Long partId;

    /** 对应列 quantity（NOT NULL） */
    private java.math.BigDecimal quantity;

    /** 对应列 unit */
    private String unit;

    /** 对应列 sort_order（NOT NULL） */
    private Integer sortOrder;
}
