package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.EffectivityVO;
import com.aiplm.plm.core.dto.SaveEffectivityCmd;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 生效性（四种粒度：DATE / SERIAL / LOT / UNIT）。
 *
 * <p><b>为什么是"单表 + 判别列"而不是 docdoku 的 JOINED 继承</b>：
 * 生效性在 BOM 展开的<b>最热路径</b>上（每一行都要判）。JOINED 继承要把四种粒度拆四张表，
 * 展开时就得 UNION 或按类型挑表 —— 换来的是"字段更整齐"这种纸面收益，代价却是
 * 每次展开多若干次 JOIN。单表的代价是四个粒度的起止字段混在一张表里、
 * 大部分行有 6 个 NULL 列，这个代价只在存储上（很小），不在查询路径上。
 */
public interface EffectivityService {

    /**
     * 新建或修改一条生效性，并挂到目标对象上。
     *
     * <p>同一目标可以挂多条（不同粒度、不同区间），它们之间是"或"：
     * 任一条判为生效，这一行就显示。要表达"某区间内失效"用 {@code isExclusion}，
     * 不要用"两条互相矛盾的生效性" —— 那在语义上是不可判定的。
     */
    EffectivityVO save(SaveEffectivityCmd cmd);

    /** 改一条已存在的生效性本身（不重挂） */
    EffectivityVO update(Long effectivityId, SaveEffectivityCmd cmd);

    List<EffectivityVO> listByTarget(String targetType, Long targetId);

    /** 批量：按挂载目标取回。BOM 树读取用它一次取全，避免逐行查 */
    Map<Long, List<EffectivityVO>> mapByTargets(String targetType, Collection<Long> targetIds);

    /** 解除挂载（删 effectivity_ref）。生效性定义本身保留，可能还挂在别处 */
    void unbind(String targetType, Long targetId, Long effectivityId);

    /** 直接删除生效性定义（连同它的全部挂载） */
    void delete(Long effectivityId);

    /**
     * 按上下文筛选出"应当显示"的目标 id 集合。
     *
     * <p>语义：<b>没有任何生效性约束的目标 → 保留</b>；
     * 有约束的 → 至少一条非排除的判为 YES 且没有任何排除的判为 YES。
     * 判定不了（UNKNOWN）的保留，理由见 {@link EffectivityQuery}。
     */
    Set<Long> filterVisible(String targetType, Collection<Long> targetIds, EffectivityQuery query);

    /**
     * 存量体检：统计「UNIT 型但没有配置项」的生效性，**一个字都不改**。
     *
     * <p>★ 为什么必须提供一个"只看改"的口子：写侧一旦强制 UNIT 必须带配置项，
     * 存量里那些没填的行就成了"现在不合法的历史数据"。它们到底是
     * "当时就没想限定"还是"当年漏填"，只有客户看着清单才说得清。
     * 系统自己把它们改掉（比如统统删掉、或塞一个默认配置项）会让
     * 展开结果在某一天突然变化，而客户现场看到的就是
     * "上个月装配清单里有的件，这个月没了" —— 这类变化没有任何告警，只能事后被人发现。
     *
     * @param limit 最多返回多少条明细（只给样品，不主张一次看全）
     */
    EffectivityAuditVO unitAudit(int limit);

    /**
     * UNIT 型生效性体检结果。
     *
     * @param enabled      写侧强制是否开着（关着时 {@code missing} 只是提醒，不影响任何操作）
     * @param total        UNIT 型总数
     * @param missing      缺配置项的条数 —— 这个数字要拿给客户看
     * @param samples      前若干条样例（编码 / 名称 / 挂在哪种目标上），够定位到具体哪几行
     */
    record EffectivityAuditVO(boolean enabled, long total, long missing, List<AuditRow> samples,
                              String advice) {
    }

    record AuditRow(Long id, String effectivityCode, String name, String targetType, Long targetId) {
    }
}
