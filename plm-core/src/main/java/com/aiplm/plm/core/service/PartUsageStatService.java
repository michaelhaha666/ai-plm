package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.PartUsageStatVO;
import com.aiplm.plm.core.dto.RebuildUsageCmd;
import com.aiplm.plm.core.dto.UsageRebuildResultVO;

import java.util.List;

/**
 * 物料使用统计与通用件识别。
 *
 * <p>★ <b>本服务的结论是"建议"不是"事实"</b>：通用件认定会影响标准化推行范围，
 * 而它依赖一个可配置的阈值。所以接口必须把<b>阈值与理由一起返回</b>
 * （{@link PartUsageStatVO#generalThreshold()} / {@code generalReason}），
 * 让"为什么它是通用件"这个问题在界面上就能回答，而不是让人去翻配置。
 *
 * <p>★ <b>"被多少机型用到"必须由跨机型数（modelCount）判定，不能由引用次数（usageCount）判定</b>：
 * 一颗螺丝在同一台设备里用 300 次，usageCount=300 但它只服务于一个机型；
 * 一个电机被 8 个机型用到，usageCount 可能只有 8。
 * 通用件的价值在于跨机型复用，用 usageCount 判定会把所有紧固件都判成通用件 ——
 * 那个结论不假，但毫无用处。
 *
 * <p><b>统计必然滞后，所以必须显式回答"还算不算数"</b>：
 * {@link PartUsageStatVO#stale()} 由服务端判定（统计之后 BOM 是否又改过），
 * 不能让前端拿 refreshedAt 跟当前时间比 —— 那样刚重建完的统计会显示"几分钟前"，
 * 而三个月没动过的统计因为没人改 BOM 反而毫无提示。
 */
public interface PartUsageStatService {

    /** 单个物料的统计。没有统计行时返回全 0 且 stale=true（"没统计过"≠"没人用"） */
    PartUsageStatVO stat(Long partId);

    /**
     * 排行。{@code onlyGeneral=true} 时只返回被判定为通用件的；
     * false 时按跨机型数降序（这是"推行标准化先动哪些件"的排序依据）。
     */
    List<PartUsageStatVO> top(int limit, boolean onlyGeneral);

    /** 当前生效的通用件阈值（跨机型数下限），以及它来自哪里 */
    int threshold();

    /**
     * 重建统计。整体重建、幂等：同样的 BOM 数据跑两次，结果完全一致。
     *
     * <p>幂等是硬要求 —— 不幂等的统计在重跑后数字会跳，
     * 而"上次是 12 个机型、这次是 11 个"这种差异无法解释时，整个统计就没人信了。
     */
    UsageRebuildResultVO rebuild(RebuildUsageCmd cmd);
}
