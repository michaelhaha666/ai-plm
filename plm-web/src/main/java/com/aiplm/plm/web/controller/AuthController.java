package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.CurrentUserVO;
import com.aiplm.plm.core.dto.LoginCmd;
import com.aiplm.plm.core.dto.LoginResult;
import com.aiplm.plm.core.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 认证接口。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** 登录。本路径在 {@code JwtAuthFilter} 的公开白名单里，无需令牌 */
    @PostMapping("/login")
    public R<LoginResult> login(@Valid @RequestBody LoginCmd cmd) {
        return R.ok(authService.login(cmd));
    }

    /** 取当前登录用户。前端刷新页面后用它恢复登录态，避免把用户信息缓存到 localStorage */
    @GetMapping("/me")
    public R<CurrentUserVO> me() {
        return R.ok(authService.currentUser());
    }

    /** 修改自己的口令 */
    @PostMapping("/password")
    public R<Void> changePassword(@RequestParam String oldPassword,
                                  @RequestParam String newPassword) {
        authService.changePassword(oldPassword, newPassword);
        return R.ok();
    }
}
