package com.aiplm.plm.core.security;

/**
 * 令牌载荷（避免在业务代码里到处传 {@code Claims}）。
 *
 * <p>{@code userId} 与 {@code tenantId} <b>都</b>在令牌里。只放 userId 然后回查数据库
 * 拿 tenantId 也可行，但那样每个请求都要多一次查询；而 tenantId 是权限判定的第一道过滤，
 * 放在令牌里可以只信任签名。代价是切换租户要重新签发令牌 —— 这在 PLM 里不是高频操作。
 */
public record LoginUser(Long userId, Long tenantId, String username, String displayName) {
}
