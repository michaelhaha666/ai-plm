package com.aiplm.plm.core.security;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 把 {@code secret_ref}（"去哪取"）解析成密钥本体。
 *
 * <p><b>库里只存引用、不存密钥本体</b>（{@code sys_plugin.secret_ref} 列注释：禁止明文）。
 * 支持两种形式，前缀决定走哪条路：
 * <pre>
 *   env:VAR_NAME    从进程环境变量 VAR_NAME 取 —— 密钥完全不落库
 *   db:SECRET_NAME  从 sys_secret 取密文，用主密钥（环境变量 PLM_SECRET_KEY）解开
 * </pre>
 *
 * <p><b>为什么后来加了 db:</b> 只有 env: 时，"改一个模型 key"意味着进机房改文件 + 重启，
 * 客户现场做不到 —— 系统装好之后，那把 key 到期或被轮换是必然会发生的事。
 * db: 存的是 **AES-256-GCM 密文**，主密钥不跟数据库放在一起，
 * 因此备份 / binlog 泄漏不等于密钥泄漏。合规要求"密钥绝不落库"的客户继续用 env:，
 * 两条路并存，模型配置页可切。
 *
 * <p>★ <b>仍然不支持"没有前缀就当明文"</b>。那等于给"把密钥写进库"
 * 留了一条合法的路，而它一旦被用一次，密钥就永久留在备份与 binlog 里 ——
 * 而且从此没人分得清库里那些值哪些是明文。
 */
@Component
public class SecretRefResolver {

    public static final String ENV_PREFIX = "env:";
    public static final String DB_PREFIX = "db:";

    private final SecretStoreService secretStore;

    public SecretRefResolver(SecretStoreService secretStore) {
        this.secretStore = secretStore;
    }

    /** 解析结果：成功时 {@code value} 非空；失败时 {@code problem} 是给人看的原因（不含密钥） */
    public record Resolved(String value, String problem) {
        public boolean ok() {
            return value != null;
        }
    }

    /** 密钥来源（页面展示用）：ENV / DB / NONE / INVALID */
    public static String sourceOf(String secretRef) {
        if (!StringUtils.hasText(secretRef)) {
            return "NONE";
        }
        String ref = secretRef.trim();
        if (ref.startsWith(DB_PREFIX)) {
            return "DB";
        }
        if (ref.startsWith(ENV_PREFIX)) {
            return "ENV";
        }
        return "INVALID";
    }

    /**
     * Resolves a secret reference (environment variable or stored secret). On failure it returns the
     * reason and never the secret.
     */
    public Resolved resolve(String secretRef) {
        if (!StringUtils.hasText(secretRef)) {
            return new Resolved(null, "未登记 secret_ref");
        }
        String ref = secretRef.trim();
        if (ref.startsWith(ENV_PREFIX)) {
            String var = ref.substring(ENV_PREFIX.length()).trim();
            String v = System.getenv(var);
            if (!StringUtils.hasText(v)) {
                return new Resolved(null, "环境变量 " + var + " 未设置（设置后重启后端生效）");
            }
            return new Resolved(v.trim(), null);
        }
        if (ref.startsWith(DB_PREFIX)) {
            String name = ref.substring(DB_PREFIX.length()).trim();
            if (!StringUtils.hasText(name)) {
                return new Resolved(null, "secret_ref 写成 db: 但没给密钥名");
            }
            try {
                return new Resolved(secretStore.plain(name), null);
            } catch (SecretCipher.UnsealException e) {
                return new Resolved(null, e.getMessage());
            }
        }
        return new Resolved(null, "不支持的 secret_ref 形式（只支持 env:变量名 / db:密钥名）");
    }
}
