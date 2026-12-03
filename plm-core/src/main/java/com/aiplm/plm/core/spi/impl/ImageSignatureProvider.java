package com.aiplm.plm.core.spi.impl;

import com.aiplm.plm.core.spi.SignatureSpi;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * 图片签章（{@code SIGN_IMAGE}，内置默认提供者）。
 *
 * <p>签名值 = HMAC-SHA256(服务端签章密钥, 摘要|签署位|签署人|时间)。它证明的是
 * "这个人在这个时间对这份内容按了这个位置的章"，且任何一项被改都校验不过。
 * 强度低于 CA 证书签名（服务端持有密钥，不是个人私钥）—— 要个人不可抵赖就启用 {@code SIGN_CA_SM2}。
 *
 * <p>★ 密钥只从配置 / 环境变量 {@code PLM_SIGN_SECRET} 取，<b>不进库</b>（AC-6）；
 * 没配就是"未就绪"，签署时给出可读提示，不签。
 * 证书序列号写成 {@code IMG-<密钥指纹前 8 位>}：换过密钥后，旧签章能看出是哪把钥匙签的。
 */
@Component("signatureImage")
public class ImageSignatureProvider implements SignatureSpi {

    @Value("${plm.sign.image.secret:${PLM_SIGN_SECRET:}}")
    private String secret;

    @Override
    public String code() {
        return "SIGN_IMAGE";
    }

    @Override
    public boolean ready(JsonNode config) {
        return StringUtils.hasText(secret);
    }

    @Override
    public String notReadyReason(JsonNode config) {
        return "图片签章未配置签章密钥（环境变量 PLM_SIGN_SECRET 或 plm.sign.image.secret）";
    }

    @Override
    public SignResult sign(SignRequest req) throws Exception {
        return new SignResult(mac(req.digestHex(), req.slotCode(), req.signerId(), String.valueOf(req.signedAt())),
                certSerial(), "HMAC-SHA256");
    }

    @Override
    public boolean verify(VerifyRequest req) throws Exception {
        if (!certSerial().equals(req.certSerial())) {
            return false;   // 换过签章密钥：旧签章不能用新钥匙"验通过"
        }
        String expect = mac(req.digestHex(), req.slotCode(), req.signerId(), String.valueOf(req.signedAt()));
        return MessageDigest.isEqual(expect.getBytes(StandardCharsets.UTF_8),
                String.valueOf(req.signatureValue()).getBytes(StandardCharsets.UTF_8));
    }

    private String mac(String digest, String slot, Long signer, String at) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(m.doFinal((digest + "|" + slot + "|" + signer + "|" + at)
                .getBytes(StandardCharsets.UTF_8)));
    }

    private String certSerial() throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
        return "IMG-" + HexFormat.of().formatHex(h).substring(0, 8);
    }
}
