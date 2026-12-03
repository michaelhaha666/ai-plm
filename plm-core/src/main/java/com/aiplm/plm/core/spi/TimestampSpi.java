package com.aiplm.plm.core.spi;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 可信时间戳扩展点（UC-DOC-07 AC-7）。登记在 {@code sys_plugin(plugin_type=SIGNATURE)}，路由键 {@code tsa}。
 *
 * <p>启用了时间戳插件 ⇒ 每次签署都必须拿到时间戳；拿不到就拒签（而不是悄悄签一个没有时间戳的）——
 * "启用了却时有时无"比"没启用"更难审计。
 */
public interface TimestampSpi extends PlmSpi {

    boolean ready(JsonNode config);

    /** 对摘要申请时间戳，返回 TSA 令牌（原样存进 {@code doc_signature.timestamp_token}） */
    String stamp(String digestHex, JsonNode config) throws Exception;
}
