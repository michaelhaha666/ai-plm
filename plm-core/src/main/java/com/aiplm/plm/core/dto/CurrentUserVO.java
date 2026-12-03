package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 当前登录用户视图（登录响应与 {@code /api/auth/me} 共用）。
 *
 * <p>{@code permissions} 给的是**权限名列表**而不是位图数字：前端要按权限控制按钮显隐，
 * 让它自己做位运算意味着把 {@code PermBits} 的位序复制到前端 —— 位序一改就两边不一致。
 * 后端出名字，前端只做"有没有这个字符串"的判断。
 */
public record CurrentUserVO(
        Long id,
        String username,
        String displayName,
        String email,
        String phone,
        Long orgId,
        String orgName,
        /** 人员密级上限 → md_dict(SECURITY_LEVEL) */
        String clearanceLevel,
        /** 角色编码列表 */
        List<String> roles,
        /** 角色中文名列表，与 roles 同序 */
        List<String> roleNames,
        /** 租户级默认权限的权限名列表 */
        List<String> permissions,
        /** 租户级默认权限的原始位图，便于排障时对照 */
        long permBits
) {
}
