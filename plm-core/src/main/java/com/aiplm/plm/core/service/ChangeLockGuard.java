package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ChangeLockVO;

import java.util.List;

/**
 * 变更业务锁的<b>只读查询与拦截口</b>（UC-CHG-03）。
 *
 * <p>★ 为什么要有这个独立的小接口，而不是让 {@code PartServiceImpl} 直接注入
 * {@code ChangeAffectedItemMapper}：
 *
 * <ol>
 *   <li><b>依赖方向</b>：检出（业务操作）要读锁，而变更执行（{@code ChangeService}）
 *       要调 {@code PartService} 升版。若 Part 直接依赖 Change 的实现类就成环了 ——
 *       Spring 会启动失败，而报错信息（"BeanCurrentlyInCreationException"）看上去
 *       像个配置问题，实际是设计问题。这个接口只依赖 Mapper，不依赖任何业务服务。</li>
 *   <li><b>锁是业务状态不是权限</b>：AC-1 要求"锁定后任何人（含 ADMIN）都无法检出"。
 *       权限拦不住管理员（管理员本来就该能改权限），所以这个口子必须独立于 ACL 存在。</li>
 * </ol>
 */
public interface ChangeLockGuard {

    /**
     * 若该对象正被未关闭的变更单锁住，抛 {@code CHANGE_LOCKED}。
     *
     * @param action 正在做的动作名（"检出"），用于拼人能看懂的报错
     */
    void requireNotLocked(String targetType, Long targetId, String action);

    /** 该对象当前的所有锁 / 影响关系（CLOSED / CANCELLED / REJECTED 之后不再算） */
    List<ChangeLockVO> locksOf(String targetType, Long targetId);

    /** 是否被上锁（只数 locked=1 的行） */
    boolean isLocked(String targetType, Long targetId);
}
