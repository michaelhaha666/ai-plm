package com.aiplm.plm.web.controller;

import jakarta.validation.constraints.NotBlank;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.CurrentUserVO;
import com.aiplm.plm.core.dto.LoginCmd;
import com.aiplm.plm.core.dto.LoginResult;
import com.aiplm.plm.core.service.AuthService;
import com.aiplm.plm.web.security.LoginAttemptGuard;
import jakarta.servlet.http.HttpServletRequest;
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
    private final LoginAttemptGuard loginAttemptGuard;

    public AuthController(AuthService authService, LoginAttemptGuard loginAttemptGuard) {
        this.authService = authService;
        this.loginAttemptGuard = loginAttemptGuard;
    }

    /**
     * 登录。本路径在 {@code JwtAuthFilter} 的公开白名单里，无需令牌。
     *
     * <p>失败限流放在这一层而不是 {@code AuthService}：Service 不知道请求来自哪个 IP，
     * 而按 IP 计数是阻止"换账号名试"的唯一维度（只按账号计数时，攻击者每个账号试 4 次就绕开了）。
     */
    @PostMapping("/login")
    public R<LoginResult> login(@Valid @RequestBody LoginCmd cmd, HttpServletRequest request) {
        String ip = clientIp(request);
        loginAttemptGuard.assertAllowed(ip, cmd.username());
        try {
            LoginResult result = authService.login(cmd);
            loginAttemptGuard.onSuccess(ip, cmd.username());
            return R.ok(result);
        } catch (BizException e) {
            // 只把"账号或口令不正确"计入失败：账号停用/锁定说明身份已确认，
            // 计进去会让攻击者用"已停用账号"把自己的额度用光，反而帮了受害人 — 但也会误伤
            // 运维反复试被停用账号的场景，所以只认 LOGIN_FAILED 这一个码。
            if (e.getCode() == ErrorCode.LOGIN_FAILED.getCode()) {
                loginAttemptGuard.onFailure(ip, cmd.username());
            }
            throw e;
        }
    }

    /** 取当前登录用户。前端刷新页面后用它恢复登录态，避免把用户信息缓存到 localStorage */
    @GetMapping("/me")
    public R<CurrentUserVO> me() {
        return R.ok(authService.currentUser());
    }

    /** Passwords travel in the body only: query strings end up in proxy and access logs. */
    public record ChangePasswordCmd(@NotBlank(message = "原口令不能为空") String oldPassword,
                                    @NotBlank(message = "新口令不能为空") String newPassword) {
    }

    /** 修改自己的口令 */
    @PostMapping("/password")
    public R<Void> changePassword(@Valid @RequestBody ChangePasswordCmd cmd) {
        authService.changePassword(cmd.oldPassword(), cmd.newPassword());
        return R.ok();
    }

    /**
     * 取真实客户端 IP。
     *
     * <p>只信任第一跳代理写的 {@code X-Forwarded-For} 首段：nginx 会覆盖该头（而不是追加），
     * 所以首段是可信的。不能让客户端自带的 XFF 直接决定限流维度 ——
     * 否则攻击者每次换一个伪造 IP 就能重置计数，限流等于没有。
     * <b>前提</b>：应用只在 nginx 后面访问（docs/deployment.md 的硬要求）。
     * 若 8080 直接暴露公网，这个头可被伪造，此时应以 {@code remoteAddr} 为准 ——
     * 这也说明"只暴露 nginx"不只是为了整洁。
     */
    private String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            int comma = xff.indexOf(',');
            String first = (comma > 0 ? xff.substring(0, comma) : xff).trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        return request.getRemoteAddr();
    }
}
