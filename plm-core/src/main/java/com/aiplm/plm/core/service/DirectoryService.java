package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysUser;
import com.aiplm.plm.core.mapper.SysUserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Looks up people: their display names, and whether they can be given work. */
@Service
@RequiredArgsConstructor
public class DirectoryService {

    private final SysUserMapper userMapper;

    /** Display names by user id. Null ids are ignored; unknown ids are missing from the result. */
    public Map<Long, String> names(Collection<Long> userIds) {
        List<Long> ids = userIds.stream().filter(Objects::nonNull).distinct().toList();
        Map<Long, String> out = new HashMap<>();
        if (!ids.isEmpty()) {
            userMapper.selectBatchIds(ids).forEach(u -> out.put(u.getId(), nameOf(u)));
        }
        return out;
    }

    public String name(Long userId) {
        return userId == null ? null : names(List.of(userId)).get(userId);
    }

    /** Fails unless the user belongs to the tenant and can sign in. */
    public SysUser requireActive(Long userId) {
        if (userId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "请选择人员");
        }
        SysUser u = userMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getId, userId).eq(SysUser::getTenantId, TenantContext.get())
                .eq(SysUser::getDeletedAt, 0L).eq(SysUser::getEnabled, true));
        if (u == null) {
            throw BizException.of(ErrorCode.USER_NOT_FOUND, "用户不存在或已停用：" + userId);
        }
        return u;
    }

    private static String nameOf(SysUser u) {
        return StringUtils.hasText(u.getDisplayName()) ? u.getDisplayName() : u.getUsername();
    }
}
