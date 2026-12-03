package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登录请求。
 *
 * <p>{@code username} 上加了 {@code @Size(max = 50)} —— 对应 {@code sys_user.username}
 * 的列宽。不加的话，超长用户名会带着超长字符串去查库（虽然查不到），
 * 这种"让 DB 去挡"的习惯在写接口时很常见，但它是无谓的往返。
 */
public record LoginCmd(
        @NotBlank(message = "用户名不能为空")
        @Size(max = 50, message = "用户名长度不能超过 50")
        String username,

        @NotBlank(message = "密码不能为空")
        @Size(max = 100, message = "密码长度非法")
        String password
) {
}
