package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 物料复用统计（通用件识别的事实依据）。
 *
 * <p>★ <b>本表是派生数据，不是业务事实</b>。它的每一行都能从 {@code bom_line} 重算出来，
 * 因此：
 * <ul>
 *   <li><b>不进软删体系</b>（表里没有 {@code deleted_at}）—— 一条统计行的"不存在"
 *       意思是"还没统计过"，与"被删掉了"是两回事，混起来会让"要不要重算"无法判断；</li>
 *   <li><b>必须能整体重建且结果幂等</b>，见 {@link #refreshedAt}；</li>
 *   <li>物料被删时这里会留下孤儿行，靠 {@code refreshed_at} 过期自然淘汰，
 *       不值得为它做级联 —— 级联是给"删了会出事"的关系准备的。</li>
 * </ul>
 *
 * <p>★ <b>{@code modelCount} 与 {@code usageCount} 为什么是两个数</b>：
 * "被 30 个产品用到"和"被引用了 300 次"指向完全不同的结论。
 * 前者说明它是通用件（跨机型复用），后者可能只是一颗螺丝在同一台设备里用了 300 次。
 * 通用件认定看的是<b>跨机型数</b>，所以 {@link #isGeneralPart} 必须由
 * {@code modelCount} 判定而不是 {@code usageCount} ——
 * 用后者会把所有紧固件都判成通用件，那个结论虽然不假，但毫无用处。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_usage_stat")
public class PartUsageStat extends BaseIdEntity {

    private Long partId;

    /** 被多少个产品型号（容器）使用 —— 通用件判定的依据 */
    private Integer modelCount;

    /** 被引用的 BOM 行总数（同一父件下多行算多次） */
    private Integer usageCount;

    /** 最近一次被引用（用于识别"长期无人使用的沉淀物料"） */
    private LocalDateTime lastUsedAt;

    private Boolean isGeneralPart;

    /**
     * 最后一次重建时间。
     *
     * <p>它是"这份统计还算不算数"的唯一凭据说：BOM 每时每刻都在改，
     * 统计必然滞后。没有它，前端无法区分"这个物料真的没人用"与
     * "统计是上周跑的"。 <b>宁可显示一个明确的时间，也不要假装是实时的。</b>
     */
    private LocalDateTime refreshedAt;
}
