package com.aiplm.plm.core.service;

import java.util.List;
import java.util.Map;

/**
 * 对象级权限判定（ACL）。
 *
 * <p><b>本实现的语义（写清楚，避免后来人误解）：</b>
 * <ul>
 *   <li>授权是<b>叠加</b>的：容器级条目给基线，对象级条目在其上按位或。</li>
 *   <li>本模型<b>没有拒绝项</b>（{@code sys_acl_entry} 只存 perm_bits，没有 allow/deny 列），
 *       所以对象级条目<b>无法真正"覆写"</b>容器权限把它收窄。
 *       将来若需要"某对象对某人不可见"，必须给表加 {@code grant_kind(ALLOW/DENY)} 列再改判定顺序 ——
 *       这不是改个 if 能做到的，要动表。</li>
 *   <li>租户内<b>一条 ACL 都没有</b>时按 {@code plm.security.acl-bootstrap-allow} 放行（默认放行）；
 *       一旦有了条目，未匹配到的主体一律拒绝（0 位）。这个分界很重要：
 *       "还没配"和"配了但没轮到你"是两回事，不能都放行。</li>
 * </ul>
 */
public interface AclService {

    /** 租户级默认权限（{@code target_type='CONTAINER', target_id=0}） */
    long containerPermBits(long userId);

    /** 单个对象的有效权限 = 容器级 | 对象级 */
    long resolvePermBits(long userId, String targetType, Long targetId);

    /**
     * 批量解析有效权限，供列表页使用。
     *
     * <p>存在的理由：列表页有 N 个对象，逐个解析会产生 N 次查询（N+1 问题）。
     * 本方法对对象级条目只发一条 {@code target_id IN (...)} 查询。
     */
    Map<Long, Long> resolvePermBitsBatch(long userId, String targetType, List<Long> targetIds);

    /** 判定是否具备<b>全部</b>所需权限 */
    boolean can(long userId, String targetType, Long targetId, long required);

    /** 判定并在不通过时抛 {@code ACL_DENIED} */
    void require(long userId, String targetType, Long targetId, long required);

    /**
     * <b>域级</b>鉴权：判定"这个业务域的默认权限"，不针对具体对象。
     *
     * <p>为什么需要它：绝大多数写操作要判的是"这个人能不能改 BOM"，
     * 而<b>不是</b>"能不能改 3 号结构"。前者只依赖容器基线（角色授权），
     * 后者才需要对象级条目。若强行让前者也传一个具体 id，会带来两个坏处：
     * <ol>
     *   <li>调用方得先查一次实体才能拿到 id —— 白付一次查询，
     *       而且"先查再判"的顺序写反就会变成信息泄漏（拿不到 id 时其实不该告诉他"对象不存在"）；</li>
     *   <li>把域级权限<b>伪装成</b>对象级权限，看代码的人会以为这里支持按对象授权。</li>
     * </ol>
     *
     * <p>实现上等价于 {@code require(userId, targetType, 0L, required)}：
     * {@code target_id=0} 在对象级条目里不会出现（0 是 {@code CONTAINER} 专用），
     * 所以只会命中容器基线。将来若要给某个具体对象单独收紧或放开，
     * 插一条对象级条目即可，<b>本方法的调用点一行都不用改</b>。
     */
    default void requireDomainPerm(long userId, String targetType, long required) {
        require(userId, targetType, 0L, required);
    }

    /**
     * 取"对该主体有显式对象级授权"的对象 id 列表，供列表查询把可见性<b>下推</b>到 SQL。
     *
     * <p><b>为什么必须有这个方法</b>：如果先分页、再在内存里把无权限的行滤掉，
     * 返回的 records 会少于 size，而 total 还是全量 —— 用户会看到"共 42 条"却只列出 39 行，
     * 且翻页时数目对不上。列表权限过滤必须发生在 LIMIT 之前。
     *
     * <p>调用方应当先看 {@link #containerPermBits}：若容器级已有该权限，
     * 则<b>所有</b>对象都可见，不必再过滤（这条快速路径同时保证了常见场景的性能）。
     */
    List<Long> grantedTargetIds(long userId, String targetType, long requiredBit);

    /** 位图 → 权限名列表，供前端做按钮显隐 */
    List<String> permissionNames(long bits);
}
