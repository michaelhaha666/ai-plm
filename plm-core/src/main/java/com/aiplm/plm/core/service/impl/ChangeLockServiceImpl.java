package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.dto.ChangeLockVO;
import com.aiplm.plm.core.mapper.ChangeAffectedItemMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.aiplm.plm.core.service.ChangeLockGuard;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 变更业务锁（UC-CHG-03）。
 *
 * <p>只读 + 拦截，不提供加锁/解锁（那是 {@code ChangeService} 的事）——
 * 因为这个接口的使用方（检出）绝不能顺手改锁状态。
 */
@Service
public class ChangeLockServiceImpl implements ChangeLockGuard {

    private final ChangeAffectedItemMapper affectedMapper;
    private final ChangeItemMapper itemMapper;
    private final SysUserMapper userMapper;

    public ChangeLockServiceImpl(ChangeAffectedItemMapper affectedMapper,
                                 ChangeItemMapper itemMapper,
                                 SysUserMapper userMapper) {
        this.affectedMapper = affectedMapper;
        this.itemMapper = itemMapper;
        this.userMapper = userMapper;
    }

    @Override
    public void requireNotLocked(String targetType, Long targetId, String action) {
        List<ChangeAffectedItem> hits = lockedRows(targetType, targetId);
        if (hits.isEmpty()) {
            return;
        }
        List<Long> changeIds = hits.stream().map(ChangeAffectedItem::getChangeId).distinct().toList();
        Map<Long, ChangeItem> changes = loadChanges(changeIds);
        String no = hits.stream()
                .map(a -> changes.get(a.getChangeId()))
                .filter(Objects::nonNull)
                .map(ChangeItem::getChangeNo)
                .collect(Collectors.joining("、"));
        // ★ 报错必须带 ECO 编号与负责人：只说"对象被锁定"，用户还得自己去找是谁锁的。
        String who = hits.stream()
                .map(a -> displayName(a.getLockedBy()))
                .distinct()
                .collect(Collectors.joining("、"));
        throw new BizException(ErrorCode.CHANGE_LOCKED,
                "该对象已被变更单 " + no + " 锁定，不能" + action + "（锁定人：" + who + "）。"
                        + "请等该变更单验证通过或被取消后再操作 —— 业务锁对管理员同样生效");
    }

    @Override
    public List<ChangeLockVO> locksOf(String targetType, Long targetId) {
        long tenantId = TenantContext.get();
        List<ChangeAffectedItem> rows = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getTenantId, tenantId)
                .eq(ChangeAffectedItem::getTargetType, targetType)
                .eq(ChangeAffectedItem::getTargetId, targetId));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, ChangeItem> changes = loadChanges(rows.stream()
                .map(ChangeAffectedItem::getChangeId).distinct().toList());
        List<ChangeLockVO> out = new ArrayList<>();
        for (ChangeAffectedItem a : rows) {
            ChangeItem c = changes.get(a.getChangeId());
            // 已关闭 / 已取消 / 已驳回的变更不再构成锁定：
            // "曾经被改过"与"正在被改"是两回事，混起来的结果是
            // 用户改不了一个三个月前就改完的零件。
            if (c == null || isOver(c.getStateCode())) {
                continue;
            }
            out.add(new ChangeLockVO(a.getTargetType(), a.getTargetId(), c.getId(), c.getChangeNo(),
                    c.getChangeType(), c.getStateCode(), a.getLocked(), a.getLockedBy(),
                    a.getLockedBy() == null ? null : displayName(a.getLockedBy()), a.getLockedAt()));
        }
        return out;
    }

    @Override
    public boolean isLocked(String targetType, Long targetId) {
        return !lockedRows(targetType, targetId).isEmpty();
    }

    /**
     * Locks on an object that still belong to an open change. A leftover lock of a finished change
     * is ignored.
     */
    private List<ChangeAffectedItem> lockedRows(String targetType, Long targetId) {
        long tenantId = TenantContext.get();
        List<ChangeAffectedItem> rows = affectedMapper.selectList(Wrappers.<ChangeAffectedItem>lambdaQuery()
                .eq(ChangeAffectedItem::getTenantId, tenantId)
                .eq(ChangeAffectedItem::getTargetType, targetType)
                .eq(ChangeAffectedItem::getTargetId, targetId)
                .eq(ChangeAffectedItem::getLocked, Boolean.TRUE));
        if (rows.isEmpty()) {
            return List.of();
        }
        // locked=1 但变更单已经关了 = 解锁没跑到。以变更单状态为准，
        // 因为"锁跟着变更单走"，变更单都完了锁还留着只能是异常留下的垃圾。
        Map<Long, ChangeItem> changes = loadChanges(rows.stream()
                .map(ChangeAffectedItem::getChangeId).distinct().toList());
        return rows.stream()
                .filter(a -> {
                    ChangeItem c = changes.get(a.getChangeId());
                    return c != null && !isOver(c.getStateCode());
                })
                .toList();
    }

    private Map<Long, ChangeItem> loadChanges(List<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        List<ChangeItem> cs = itemMapper.selectBatchIds(ids);
        return cs.stream().collect(Collectors.toMap(ChangeItem::getId, Function.identity(), (a, b) -> a));
    }

    private static boolean isOver(String stateCode) {
        return "CLOSED".equals(stateCode) || "CANCELLED".equals(stateCode) || "REJECTED".equals(stateCode);
    }

    private String displayName(Long userId) {
        if (userId == null) {
            return "未知";
        }
        SysUser u = userMapper.selectById(userId);
        if (u == null) {
            return "用户#" + userId;
        }
        return u.getDisplayName() != null ? u.getDisplayName() : u.getUsername();
    }
}
