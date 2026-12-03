package com.aiplm.plm.core.spi.impl;

import com.aiplm.plm.core.spi.TimestampSpi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * 可信时间戳（{@code SIGN_TSA}）。
 *
 * <p>协议：{@code POST {tsaUrl} {"digest","hashAlgo":"SHA-256"} → {"token"}}。
 * 国内 TSA 多为 RFC 3161 二进制协议 —— 对接时由网关转成这个 JSON 形状，或换一个实现类，
 * 业务代码不动。令牌原样落库，不解析（解析与验证是 TSA 客户端的事）。
 */
@Component("signatureTsa")
public class TsaTimestampProvider implements TimestampSpi {

    private final ObjectMapper om = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Override
    public String code() {
        return "SIGN_TSA";
    }

    @Override
    public boolean ready(JsonNode config) {
        return config != null && config.hasNonNull("tsaUrl") && !config.get("tsaUrl").asText().isBlank();
    }

    @Override
    public String stamp(String digestHex, JsonNode config) throws Exception {
        String body = om.writeValueAsString(Map.of("digest", digestHex, "hashAlgo", "SHA-256"));
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(config.get("tsaUrl").asText()))
                        .timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() / 100 != 2) {
            throw new IllegalStateException("TSA 返回 HTTP " + resp.statusCode());
        }
        JsonNode r = om.readTree(resp.body());
        if (!r.hasNonNull("token")) {
            throw new IllegalStateException("TSA 未返回 token");
        }
        return r.get("token").asText();
    }
}
