package com.aiplm.plm.core.service;

import com.aiplm.plm.core.service.impl.BomWalkSupport;

/**
 * BOM 内容指纹（E7，docs/13 §11）。
 *
 * <p>解决的问题：快照新鲜度以前靠"结构头的 {@code updated_at} 是否晚于快照"来判。
 * 两条常见操作会让这条判据<b>说谎</b>：
 * <ol>
 *   <li><b>手工刷新计数器</b>（{@code BomTreeService.refreshCounters}）—— 内容一行没变，
 *       时间戳照样前进 ⇒ 明明新鲜的快照被判过期，已发布 BOM 白跑一次递归展开；</li>
 *   <li><b>改完又改回</b>（数量 2→3→2）—— 快照与编辑态内容其实完全一致，
 *       时间戳却前进了两次 ⇒ 同样误报。</li>
 * </ol>
 * 今天这只是"性能浪费"，但 P3 的变更单要允许改<b>已发布</b>的 BOM ——
 * 到那时"基线到底动没动"是可信性问题，不能靠不可信的判据。所以换成内容指纹：
 * <b>内容同 ⇒ 指纹同 ⇒ 快照新鲜</b>，与"中间发生过多少次写"无关。
 *
 * <p><b>指纹落在两个地方，发布时它们必然相等：</b>
 * <ul>
 *   <li>{@code bom_structure.content_hash}：当前内容（每次改行时被清 NULL，
 *       可被重算出来）；</li>
 *   <li>{@code bom_snapshot.content_hash}：快照内容（发布那一刻写入，写死不再变）。</li>
 * </ul>
 * 判新鲜就是比这两个字符串相不相等，没有第三种解释。
 */
public interface BomFingerprintService {

    /**
     * 从一次展开结果算指纹。纯函数，不查库、不写库。
     *
     * @param structureId 结构 id（参与计算：换一棵树就算内容一样也不该复用）
     * @param viewCode    视图（设计/制造…）
     * @param walk        {@code walk(structureId, MAX_SAFE_DEPTH)} 的结果
     */
    String of(Long structureId, String viewCode, BomWalkSupport.WalkResult walk);

    /**
     * 重算并写回 {@code bom_structure.content_hash}。
     *
     * <p>只在<b>已经做过一次完整展开</b>或"反正是重量级操作"的地方调用
     * （发布、{@code refreshCounters}）。普通行变更走 {@link #markDirty} 的
     * 清空路径，不额外付一次展开的成本。
     */
    String recompute(Long structureId);

    /**
     * 自身 + 所有祖先结构的指纹清 NULL。
     *
     * <p>一次 UPSERT 级别的开销，不做展开。行变更后调用：</p>
     * <ul>
     *   <li>自身：内容确实变了，旧指纹不能再用；</li>
     *   <li>祖先：它们的展开结果<b>包含你这棵子树</b>，父件的快照也随之失真。
     *      漏掉祖先是最难发现的一类错 —— 改的是子组件，错的却是另一个产品的
     *      已发布基线，而且不报错。</li>
     * </ul>
     *
     * @return 受影响的结构数（含自身）
     */
    int markDirty(Long structureId);

    /**
     * 外部触发的失效：某个物料的内容变了（目前用于<b>升版</b>）。
     *
     * <p>为什么升版要让别人的结构失效：行上写着"跟随最新"，
     * 展开时才决定解析到哪个大版本。物料出了新版本，所有跟随它的行解析结果
     * 就从 A 版变成了 B 版 —— 一行数据没动，父件的展开内容却变了。
     * 这类"看不见的写"正是时间戳判据彻底无能为力的地方。
     *
     * <p>只找 {@code child_revision_id IS NULL} 的行（跟随最新的那些）：
     * 已经锁死大版本的行解析结果不受新版本影响，失效它们纯属浪费。
     *
     * @return 受影响的结构数
     */
    int invalidateWherePartUsed(Long partId);

    /**
     * 某物料出新版本时，展开结果会变的结构：跟随最新引用它的结构 + 这些结构的全部祖先。
     * {@link #invalidateWherePartUsed} 清的就是这一批；ECO 关闭后刷新快照也按同一批找（两处口径不能分叉）。
     */
    java.util.Set<Long> structuresAffectedByNewRevision(Long partId);
}
