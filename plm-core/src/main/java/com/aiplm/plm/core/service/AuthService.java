package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.CurrentUserVO;
import com.aiplm.plm.core.dto.LoginCmd;
import com.aiplm.plm.core.dto.LoginResult;

/** Login, current user and password change. */
public interface AuthService {

    /** 校验口令并签发令牌 */
    LoginResult login(LoginCmd cmd);

    /**
     * Rejects a valid token whose account has since been disabled, locked or deleted.
     * Tokens live for hours, so without this check an account would stay usable after being shut off.
     */
    void assertActive(Long userId);

    /** 取当前登录用户（身份来自已校验的令牌，不回查口令） */
    CurrentUserVO currentUser();

    /** 修改自己的口令。要求提供原口令 —— 令牌被窃取时不能直接改密 */
    void changePassword(String oldPassword, String newPassword);
}
