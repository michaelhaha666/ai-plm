package com.aiplm.plm.core.spi.impl;

import com.aiplm.plm.core.spi.SignatureSpi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 企业 CA 国密 SM2 签名（{@code SIGN_CA_SM2}）。
 *
 * <p>私钥在 CA（或签名服务器 / UKey 网关）里，PLM 只把<b>摘要</b>送过去，拿回签名值与证书序列号 ——
 * PLM 进程里从头到尾没有私钥（AC-6）。协议（与 CA 厂商对接时按此适配，或换一个实现类）：
 * <pre>
 *   POST {caUrl}/sign    {"appId","digest","algo":"SM3withSM2","signer","slot"} → {"signature","certSerial"}
 *   POST {caUrl}/verify  {"appId","digest","signature","certSerial"}             → {"valid":true|false}
 * </pre>
 * 配置在 {@code sys_plugin.config_json}（caUrl / caAppId）；启用这个插件即切换提供者，业务代码不动（AC-5）。
 */
@Component("signatureCaSm2")
public class CaSm2SignatureProvider implements SignatureSpi {

    private final ObjectMapper om = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Override
    public String code() {
        return "SIGN_CA_SM2";
    }

    @Override
    public boolean ready(JsonNode config) {
        return config != null && config.hasNonNull("caUrl") && !config.get("caUrl").asText().isBlank();
    }

    @Override
    public String notReadyReason(JsonNode config) {
        return "国密 CA 签名未配置 CA 服务地址（sys_plugin.config_json.caUrl）";
    }

    @Override
    public SignResult sign(SignRequest req) throws Exception {
        ObjectNode body = om.createObjectNode();
        body.put("appId", text(req.config(), "caAppId"));
        body.put("digest", req.digestHex());
        body.put("algo", "SM3withSM2");
        body.put("signer", String.valueOf(req.signerId()));
        body.put("slot", req.slotCode());
        JsonNode r = post(req.config(), "/sign", body);
        if (!r.hasNonNull("signature") || !r.hasNonNull("certSerial")) {
            throw new IllegalStateException("CA 未返回签名值或证书序列号：" + r);
        }
        return new SignResult(r.get("signature").asText(), r.get("certSerial").asText(), "SM2");
    }

    @Override
    public boolean verify(VerifyRequest req) throws Exception {
        ObjectNode body = om.createObjectNode();
        body.put("appId", text(req.config(), "caAppId"));
        body.put("digest", req.digestHex());
        body.put("signature", req.signatureValue());
        body.put("certSerial", req.certSerial());
        return post(req.config(), "/verify", body).path("valid").asBoolean(false);
    }

    private JsonNode post(JsonNode config, String path, ObjectNode body) throws Exception {
        String url = text(config, "caUrl").replaceAll("/+$", "") + path;
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofString(om.writeValueAsString(body), StandardCharsets.UTF_8))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() / 100 != 2) {
            throw new IllegalStateException("CA 返回 HTTP " + resp.statusCode());
        }
        return om.readTree(resp.body());
    }

    private static String text(JsonNode n, String f) {
        return n == null || !n.hasNonNull(f) ? "" : n.get(f).asText();
    }
}
