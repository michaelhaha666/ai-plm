package com.aiplm.plm.core.security;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

/**
 * JWT 签发与校验（HS256 对称签名）。
 *
 * <p>为什么用对称签名而不是 RS256：PLM 是单体的，签发方与校验方是同一个进程，
 * 非对称的"公钥可分发"优势用不上，反而多一套密钥管理。等将来 MCP 端点独立部署、
 * 或第三方要独立校验令牌时，再换 RS256（那时只需换这一个类）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class JwtTokenService {

    private static final String CLAIM_TENANT = "tid";
    private static final String CLAIM_USERNAME = "uname";
    private static final String CLAIM_DISPLAY = "dname";

    /** HS256 要求密钥至少 256 位 = 32 字节 */
    private static final int MIN_SECRET_BYTES = 32;

    private final SecurityProperties props;

    private SecretKey key;

    /** Refuses to start without a sufficiently long secret. */
    @PostConstruct
    void init() {
        String secret = props.getJwtSecret();
        // 失败要"fail fast"：宁可启动不起来，也不要带着弱密钥跑起来。
        // 弱密钥不会报错，只会让 token 可被伪造 —— 这类问题在运行期几乎不可能被发现。
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "plm.security.jwt-secret 未配置。请设置环境变量 PLM_SECURITY_JWT_SECRET（≥32 字节）");
        }
        byte[] raw = secret.getBytes(StandardCharsets.UTF_8);
        if (raw.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(String.format(
                    "plm.security.jwt-secret 太短：%d 字节，HS256 要求至少 %d 字节。"
                            + "当前值看起来像占位符，请换成随机密钥", raw.length, MIN_SECRET_BYTES));
        }
        this.key = Keys.hmacShaKeyFor(raw);
        log.info("JWT 已就绪：issuer={} ttl={}min keyLen={}bit",
                props.getJwtIssuer(), props.getJwtTtlMinutes(), raw.length * 8);
    }

    /** 签发令牌 */
    public String issue(LoginUser user) {
        Instant now = Instant.now();
        Instant exp = now.plus(props.getJwtTtlMinutes(), ChronoUnit.MINUTES);
        return Jwts.builder()
                .subject(String.valueOf(user.userId()))
                .claim(CLAIM_TENANT, user.tenantId())
                .claim(CLAIM_USERNAME, user.username())
                .claim(CLAIM_DISPLAY, user.displayName())
                .issuer(props.getJwtIssuer())
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key)
                .compact();
    }

    /**
     * 校验并解出载荷。
     *
     * <p>过期与非法分成两个错误码：前端对"过期"应该静默跳登录页，
     * 对"非法"应该提示异常 —— 混成一个码会让用户看到莫名其妙的跳转。
     */
    public LoginUser parse(String token) {
        assertCanonical(token);
        try {
            Claims c = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(props.getJwtIssuer())
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return new LoginUser(
                    Long.valueOf(c.getSubject()),
                    c.get(CLAIM_TENANT, Number.class) == null
                            ? null : c.get(CLAIM_TENANT, Number.class).longValue(),
                    c.get(CLAIM_USERNAME, String.class),
                    c.get(CLAIM_DISPLAY, String.class));
        } catch (ExpiredJwtException e) {
            throw BizException.of(ErrorCode.TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            // 不把底层异常信息回给客户端 —— 那会告诉攻击者"签名错了"还是"格式错了"
            throw BizException.of(ErrorCode.TOKEN_INVALID);
        }
    }

    /**
     * 强制令牌处于<b>规范 base64url 形式</b>。
     *
     * <p><b>为什么需要这一步（实测发现，不是理论担忧）：</b>
     * 在令牌末尾追加一个字符（如把 64 字符的签名变成 65 字符）时，底层的
     * base64 解码器会<b>静默丢弃末尾那个不完整的字符</b>，于是解出同样的字节、
     * 签名校验照样通过。实测确认：改签名中间一个字符会被拒、截断会被拒、
     * 改载荷会被拒，<b>唯独末尾追加不被拒</b>。
     *
     * <p>这本身<b>不是签名伪造漏洞</b>（签名仍覆盖 header.payload，改不了内容）。
     * 它是<b>规范化漏洞</b>：同一个逻辑令牌存在无穷多种都能通过校验的写法。
     * 一旦将来有任何组件以"令牌字符串"为键 —— 吊销名单、防重放缓存、限流桶、
     * 审计去重 —— 绕过它们只需要在末尾加个字符。这类漏洞在引入那个组件之前
     * 完全无害，引入之后突然可利用，所以必须在源头堵掉。
     *
     * <p>做法是解码每段再重新编码，要求与原文逐字符相等 ——
     * 这同时挡掉"非零填充位"之类的其他非规范形式。
     */
    private void assertCanonical(String token) {
        if (token == null || token.isEmpty()) {
            throw BizException.of(ErrorCode.TOKEN_INVALID);
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3) {
            throw BizException.of(ErrorCode.TOKEN_INVALID);
        }
        for (String part : parts) {
            if (part.isEmpty()) {
                throw BizException.of(ErrorCode.TOKEN_INVALID);
            }
            byte[] decoded;
            try {
                decoded = java.util.Base64.getUrlDecoder().decode(part);
            } catch (IllegalArgumentException e) {
                throw BizException.of(ErrorCode.TOKEN_INVALID);
            }
            String reEncoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(decoded);
            if (!reEncoded.equals(part)) {
                throw BizException.of(ErrorCode.TOKEN_INVALID);
            }
        }
    }

    public long ttlSeconds() {
        return props.getJwtTtlMinutes() * 60L;
    }
}
