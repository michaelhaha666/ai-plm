package com.aiplm.plm.core.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 主密钥信封：把要落库的密钥用 AES-256-GCM 封装起来。
 *
 * <p><b>模型</b>：主密钥（KEK）来自环境变量 {@code PLM_SECRET_KEY}，
 * 存在数据库里的只是被它加密后的密文（DEK）。因此
 * <b>拿到数据库备份、binlog、或者整台机器的磁盘镜像，都解不开</b> ——
 * 除非同时也拿到了进程环境（那是另一个信任域）。
 *
 * <p><b>为什么用 GCM 而不是 CBC</b>：GCM 自带认证标签。CBC 被改一个字节，
 * 解出来是一段看起来很正常、实际已经错了的明文 —— 用在密钥上，表现是
 * "调用模型返回 401" 而不是"密钥被篡改"，排查要花几个小时。
 *
 * <p><b>IV 必须每次重新生成</b>：GCM 在同一个密钥下重用 IV 会直接泄漏明文异或值
 * （这不是"降低安全性"，是密码学意义上的崩塌）。所以 {@link #seal} 每次都取新的随机 IV，
 * 并且把它和密文一起存。
 *
 * <p><b>主密钥不做自动重加密</b>：换了主密钥，旧密文就解不开了。这里只做到
 * "能明确说出是版本对不上"，剩下的由管理员在页面上重新录入 —— 自动重加密需要
 * 同一时间容忍两把主密钥的过渡窗口，留到接 KMS 时一起做。
 */
@Slf4j
@Component
public class SecretCipher {

    /** 主密钥环境变量名。改了这里等于让所有存量密文失效，别改。 */
    public static final String KEY_ENV = "PLM_SECRET_KEY";

    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int AES_256_BYTES = 32;

    private final SecretKeySpec kek;
    private final String version;
    private final String problem;

    public SecretCipher() {
        String raw = System.getenv(KEY_ENV);
        SecretKeySpec k = null;
        String p = null;
        if (!StringUtils.hasText(raw)) {
            p = "环境变量 " + KEY_ENV + " 未设置（需要一个 32 字节的随机主密钥；"
                    + "生成方式见 docs/33，设置后重启生效）";
        } else {
            byte[] bytes = decode(raw.trim());
            if (bytes == null) {
                p = "环境变量 " + KEY_ENV + " 格式不对：需要 32 字节的 Base64 或 64 位十六进制";
            } else if (bytes.length != AES_256_BYTES) {
                p = "环境变量 " + KEY_ENV + " 长度不对：解码后 " + bytes.length
                        + " 字节，AES-256 需要 32 字节";
            } else {
                k = new SecretKeySpec(bytes, "AES");
            }
        }
        this.kek = k;
        this.problem = p;
        // 版本号取主密钥摘要的前 8 位：换了主密钥，版本自然变，
        // 于是"解不开"能被说成"写它的时候是 v-ab12cd34，现在是 v-99ff00aa"。
        this.version = k == null ? "unset" : "v-" + sha256Prefix(k.getEncoded());
        if (k == null) {
            log.warn("[secret] 密钥落库能力不可用：{}（界面里仍可用环境变量方式配置密钥）", p);
        }
    }

    /** 能不能加解密。false 时 {@link #problem()} 说明原因，且<b>必须拒绝写入</b> */
    public boolean available() {
        return kek != null;
    }

    public String problem() {
        return problem;
    }

    public String keyVersion() {
        return version;
    }

    /** 封装结果：密文、IV、写入时用的主密钥版本 */
    public record Sealed(String cipherText, String iv, String keyVersion) {
    }

    /** Encrypts a secret with AES-GCM and a fresh random IV for each value. */
    public Sealed seal(String plain) {
        if (!available()) {
            throw new IllegalStateException("主密钥不可用，拒绝写入密钥：" + problem);
        }
        if (!StringUtils.hasText(plain)) {
            throw new IllegalArgumentException("密钥不能为空");
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.ENCRYPT_MODE, kek, new GCMParameterSpec(TAG_BITS, iv));
            byte[] out = c.doFinal(plain.trim().getBytes(StandardCharsets.UTF_8));
            return new Sealed(Base64.getEncoder().encodeToString(out),
                    Base64.getEncoder().encodeToString(iv), version);
        } catch (Exception e) {
            throw new IllegalStateException("加密失败：" + e.getMessage(), e);
        }
    }

    /**
     * 解封。失败时抛 {@link UnsealException}，消息是<b>给人看的原因</b>（不含密钥本体）。
     *
     * <p>三种失败要分开说：主密钥不可用 / 版本对不上（换过主密钥）/ 密文损坏。
     * 它们在日志里都长得像"解密失败"，但处置完全不同。
     */
    public String open(String cipherText, String iv, String writtenVersion) {
        if (!available()) {
            throw new UnsealException("主密钥不可用：" + problem);
        }
        if (!StringUtils.hasText(cipherText) || !StringUtils.hasText(iv)) {
            throw new UnsealException("密文或 IV 为空");
        }
        if (StringUtils.hasText(writtenVersion) && !writtenVersion.equals(version)) {
            throw new UnsealException("主密钥已更换（写入时 " + writtenVersion + "，当前 " + version
                    + "）—— 请在这页重新录入密钥");
        }
        try {
            Cipher c = Cipher.getInstance(TRANSFORM);
            c.init(Cipher.DECRYPT_MODE, kek,
                    new GCMParameterSpec(TAG_BITS, Base64.getDecoder().decode(iv)));
            return new String(c.doFinal(Base64.getDecoder().decode(cipherText)), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new UnsealException("密文无法解密（主密钥不匹配或数据被改动）");
        }
    }

    public static class UnsealException extends RuntimeException {
        public UnsealException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------

    /** Base64 优先；不是 Base64 就试十六进制。返回 null = 两种都解不出 */
    private static byte[] decode(String raw) {
        try {
            return Base64.getDecoder().decode(raw);
        } catch (IllegalArgumentException ignored) {
            // 落到 hex
        }
        try {
            return HexFormat.of().parseHex(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String sha256Prefix(byte[] data) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            return HexFormat.of().formatHex(d).substring(0, 8);
        } catch (Exception e) {
            return "unknown";
        }
    }
}
