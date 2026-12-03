package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.AlternateVO;
import com.aiplm.plm.core.dto.SaveAlternateCmd;

import java.util.List;

/**
 * 替代料管理（物料主数据级 + 成组替代的<b>管理面</b>）。
 *
 * <p>与 {@link BomSubstituteService} 的分工：
 * <ul>
 *   <li>{@code BomSubstituteService} —— <b>使用面</b>："BOM 这一行还能用什么"，
 *       三种替代（行级/全局/成组）合并成一次回答；</li>
 *   <li>本服务 —— <b>管理面</b>："这个物料与哪些物料建立了替代关系"，
 *       按物料组织、带方向与当量语义、可启用停用。</li>
 * </ul>
 *
 * <p>★ <b>本服务不自己写 {@code part_alternate}</b>，全部写操作委派给
 * {@link BomSubstituteService}。这不是绕路，而是必须的：
 * {@code (low, high)} 有序对规范化<b>只能有一处实现</b>，
 * 多一条写入路径就会重新制造"同一对物料存了两行"的问题 ——
 * 而它的表现是"反查漏掉一半"，没人会想到是写入口多了一个。
 *
 * <p><b>方向性是本服务要解释清楚的头一件事</b>：
 * 存储是对称有序对，"谁替谁"在库里根本不存在。
 * 所以返回的每条都给 {@code otherPartId}（相对查询起点的另一方）与
 * {@code bidirectional}（来自字典），不让调用方拿两个 id 去猜。
 */
public interface PartAlternateService {

    /** 某物料的替代关系（全局 + 成组，两个方向都给） */
    List<AlternateVO> list(Long partId);

    /** 只返回启用的、可实际用于替代的（"这个件现在能换什么"） */
    List<AlternateVO> candidates(Long partId);

    /** 建立或修改全局替代关系 */
    AlternateVO save(SaveAlternateCmd cmd);

    void delete(Long id);

    /**
     * 启用 / 停用。停用保留关系本身 —— "这批货用完前先别用新料"是常态，
     * 删掉会连当量一起丢，而当量是要核算的。
     */
    AlternateVO setEnabled(Long id, boolean enabled);
}
