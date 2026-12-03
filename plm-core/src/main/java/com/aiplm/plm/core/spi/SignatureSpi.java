package com.aiplm.plm.core.spi;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/**
 * 电子签名扩展点（UC-DOC-07）。
 *
 * <p>典型实现：图片签章（{@code SIGN_IMAGE}，内置）、企业 CA 国密 SM2（{@code SIGN_CA_SM2}）、第三方电子签平台。
 * 路由键 {@code sign}；可信时间戳是另一个扩展点 {@link TimestampSpi}（同属 SIGNATURE 类型，路由键 {@code tsa}）。
 *
 * <p>★ <b>签的是文件摘要，不是文件</b>：调用方先算被签文件的 SHA-256，把摘要交给提供者签。
 * 文件一换，摘要就对不上 —— 校验时据此判 INVALID（AC-3），不需要任何提供者参与。
 *
 * <p>★ <b>这个接口可能没有实现</b>："启用签名能力"与"装了签名插件"是两件事。
 * 前者是业务决定，后者是环境条件（证书 / CA 就绪了没有）。调用方必须优雅地回答
 * "没有签名提供者"，而不是抛 NullPointer（AC-1）。
 *
 * <p>★ <b>私钥 / 口令永远不进库</b>（AC-6）：提供者从环境变量或 CA 服务取凭证，
 * {@code doc_signature} 只存签名值与证书序列号。
 */
public interface SignatureSpi extends PlmSpi {

    /** 是否就绪（证书 / 密钥 / CA 地址可用）。没就绪时调用方停下并给出 {@link #notReadyReason} */
    boolean ready(JsonNode config);

    /** 人话：为什么没就绪（给运维看，例如"未配置 PLM_SIGN_SECRET"） */
    String notReadyReason(JsonNode config);

    SignResult sign(SignRequest req) throws Exception;

    /** 校验签名值本身（摘要是否被篡改由调用方另判） */
    boolean verify(VerifyRequest req) throws Exception;

    /**
     * @param digestHex 被签文件 SHA-256（小写十六进制）
     * @param config    该插件登记行的 {@code config_json}
     */
    record SignRequest(String digestHex, String slotCode, Long signerId, String signerName,
                       LocalDateTime signedAt, JsonNode config) {
    }

    record SignResult(String signatureValue, String certSerial, String algoCode) {
    }

    record VerifyRequest(String digestHex, String slotCode, Long signerId, LocalDateTime signedAt,
                         String signatureValue, String certSerial, JsonNode config) {
    }
}
