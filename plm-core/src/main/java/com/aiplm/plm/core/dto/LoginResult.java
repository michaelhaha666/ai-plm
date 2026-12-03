package com.aiplm.plm.core.dto;

/**
 * 登录响应。
 *
 * <p>{@code tokenType} 固定 {@code "Bearer"}，让前端拼 {@code Authorization} 头时不必写死字符串 ——
 * 将来若要加刷新令牌机制，改的是这里。
 */
public record LoginResult(
        String token,
        String tokenType,
        /** 有效期（秒）。前端可据此在到期前提示续期，而不是等 401 再跳转 */
        long expiresIn,
        CurrentUserVO user
) {
    public static LoginResult of(String token, long expiresIn, CurrentUserVO user) {
        return new LoginResult(token, "Bearer", expiresIn, user);
    }
}
