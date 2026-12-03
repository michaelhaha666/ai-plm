package com.aiplm.plm.core.security;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.core.domain.SysSecret;
import com.aiplm.plm.core.mapper.SysSecretMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 密钥的读写门面（加密存放，主密钥在环境变量里）。
 *
 * <p>调用方只有两处：模型配置页（写）和 {@link SecretRefResolver}（读）。
 * 其它地方一律走 {@code secret_ref} 引用，<b>不要直接拿这个类去取密钥</b> ——
 * 那会让"这个密钥被谁用过"变成一件查不出来的事。
 *
 * <p>★ 明文只在方法入参与返回值里存活，不落日志、不回前端。
 * 页面上要显示"是哪一枚"时用 {@link #hint}（末四位）。
 */
@Service
@RequiredArgsConstructor
public class SecretStoreService {

    private final SysSecretMapper mapper;
    private final SecretCipher cipher;

    /** 写入或覆盖。主密钥不可用时<b>直接抛</b>，绝不退化成明文存库。 */
    public void put(String name, String plain, String note) {
        if (!cipher.available()) {
            throw new SecretCipher.UnsealException("无法保存密钥：" + cipher.problem());
        }
        if (!StringUtils.hasText(name)) {
            throw new IllegalArgumentException("密钥名不能为空");
        }
        SecretCipher.Sealed sealed = cipher.seal(plain);
        SysSecret exist = find(name);
        if (exist == null) {
            SysSecret row = new SysSecret();
            row.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            row.setTenantId(TenantContext.get());
            row.setSecretKey(name.trim());
            row.setCipherText(sealed.cipherText());
            row.setIv(sealed.iv());
            row.setKeyVersion(sealed.keyVersion());
            row.setNote(note);
            row.setDeletedAt(0L);
            row.setCreatedBy(UserContext.get());
            row.setUpdatedBy(UserContext.get());
            mapper.insert(row);
        } else {
            mapper.update(null, Wrappers.<SysSecret>lambdaUpdate()
                    .eq(SysSecret::getId, exist.getId())
                    .set(SysSecret::getCipherText, sealed.cipherText())
                    .set(SysSecret::getIv, sealed.iv())
                    .set(SysSecret::getKeyVersion, sealed.keyVersion())
                    .set(SysSecret::getNote, note)
                    .set(SysSecret::getUpdatedBy, UserContext.get()));
        }
    }

    /** 软删除（保留历史，审计能查到"曾经配过"） */
    public void remove(String name) {
        SysSecret row = find(name);
        if (row == null) {
            return;
        }
        mapper.update(null, Wrappers.<SysSecret>lambdaUpdate()
                .eq(SysSecret::getId, row.getId())
                .set(SysSecret::getDeletedAt, System.currentTimeMillis())
                .set(SysSecret::getUpdatedBy, UserContext.get()));
    }

    /** 取出明文；不存在或解不开时抛 {@link SecretCipher.UnsealException}（消息可读、不含密钥） */
    public String plain(String name) {
        SysSecret row = find(name);
        if (row == null) {
            throw new SecretCipher.UnsealException("数据库里没有名为 " + name + " 的密钥");
        }
        return cipher.open(row.getCipherText(), row.getIv(), row.getKeyVersion());
    }

    public boolean exists(String name) {
        return find(name) != null;
    }

    /**
     * 末四位提示（给人确认"填的是不是这一枚"）。
     *
     * <p>解不开时返回 null —— 页面显示"已设置（主密钥不可用，无法显示）"即可，
     * <b>不要</b>为了显示末四位去存一份明文片段：那等于把密钥的一部分永久写进备份。
     */
    public String hint(String name) {
        try {
            String v = plain(name);
            return v.length() <= 4 ? "****" : "****" + v.substring(v.length() - 4);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public SysSecret find(String name) {
        if (!StringUtils.hasText(name)) {
            return null;
        }
        return mapper.selectOne(Wrappers.<SysSecret>lambdaQuery()
                .eq(SysSecret::getTenantId, TenantContext.get())
                .eq(SysSecret::getSecretKey, name.trim())
                .eq(SysSecret::getDeletedAt, 0L)
                .last("LIMIT 1"));
    }
}
