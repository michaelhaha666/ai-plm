package com.aiplm.plm.core.security;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 安全相关配置。对应 {@code application.yml} 的 {@code plm.security.*}。
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "plm.security")
public class SecurityProperties {

    /**
     * HS256 签名密钥。<b>必须 ≥ 32 字节</b>（256 位）—— 这是 HS256 的算法要求，
     * 短于此长度 jjwt 会直接抛 {@code WeakKeyException}。
     *
     * <p>开发环境在 yml 里给了默认值；生产必须由环境变量覆盖，
     * 且**不能与开发环境相同**（否则任何人拿到仓库里的默认值就能伪造 token）。
     */
    private String jwtSecret;

    /** 令牌有效期（分钟）。默认 8 小时 —— 覆盖一个工作日，又不必频繁重登 */
    private int jwtTtlMinutes = 480;

    /** 签发者标识，用于排障时区分是哪个环境签发的令牌 */
    private String jwtIssuer = "ai-plm";

    /**
     * 未配置任何 ACL 时是否放行。
     *
     * <p>默认 {@code true}：P1 阶段权限数据还在逐步建，若默认拒绝，
     * 一旦漏配一条 ACL 整个系统就没人能用 —— 那是运维事故，不是安全收益。
     * <b>客户开始正式配权限后应改为 false</b>（见 docs/13 §9）。
     */
    private boolean aclBootstrapAllow = true;

    /**
     * 开发用身份旁路：允许用 {@code X-User-Id} / {@code X-Tenant-Id} 请求头直接冒充身份，
     * 免去每次调接口都要先登录拿令牌。
     *
     * <p><b>默认 false。</b>打开时若 active profile 不是 {@code dev}，
     * 应用会<b>直接拒绝启动</b>（见 {@code JwtAuthFilter#verifyDevBypassSafety}）——
     * 这不是防御性编程，而是针对一类具体事故：开发期为了省事打开后门，
     * 上线时忘了关，于是任何人都能用一行请求头变成管理员。
     * 靠人记得是靠不住的，让它在启动时就炸掉。
     */
    private boolean devHeaderAuth = false;

    /** 仅独立演示实例设置，限制该实例可登录的账号和 HTTP 接口。 */
    private String publicDemoUsername = "";

    public boolean isPublicDemo() {
        return publicDemoUsername != null && !publicDemoUsername.isBlank();
    }
}
