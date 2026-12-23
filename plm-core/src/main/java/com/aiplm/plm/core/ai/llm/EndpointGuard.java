package com.aiplm.plm.core.ai.llm;

import com.aiplm.plm.core.ai.llm.LlmProviderSpi.LlmCallException;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

/**
 * 模型端点地址校验：拦住"把云主机元数据服务当模型地址"这一类 SSRF。
 *
 * <p><b>为什么需要</b>：{@code config_json.baseUrl} 是管理员在页面上填的，
 * 服务端会拿它去发 {@code POST}。若有人把它填成 {@code http://169.254.169.254/latest/meta-data/...}
 * 或阿里云的 {@code http://100.100.100.200/latest/meta-data/}，
 * 请求会带着实例的 RAM 临时凭据回到能读响应的人手里。这不是理论风险，
 * 是云上被扫得最多的一类入口。
 *
 * <p><b>刻意不拦私有网段</b>（{@code 10/8}、{@code 172.16/12}、{@code 192.168/16}、{@code 127/8}）：
 * 私有化部署最常见的形态就是内网 Ollama / vLLM，地址必然是 {@code 192.168.x.x} 或 {@code 127.0.0.1}。
 * 拦掉它们等于让"内网模型"这个核心用例不可用，而攻击者要读到响应仍然需要模型配置权限。
 * 这里只拦<b>云元数据服务</b>这一小类地址 —— 精准打击，不误伤内网部署。
 *
 * <p><b>残余风险要说清</b>：本校验在发请求前做一次 DNS 解析并检查结果，
 * 能挡住"域名直接指向元数据地址"，但挡不住 TTL=0 的 DNS 重绑定（解析两次拿到不同答案）。
 * 彻底的做法是在连接层固定已校验的 IP，{@code java.net.http.HttpClient} 不提供这个钩子，
 * 需要换成带 {@code DnsResolver} 的客户端。当前形态下，配置权限已经等于系统管理权限，
 * 本校验的目标是"别让一次误填/一次社工换掉整台机器"，不是防御已拿到管理员的人。
 */
final class EndpointGuard {

    /** 各云厂商的元数据服务地址（这些地址不在 link-local 段里的要单独列） */
    private static final Set<String> METADATA_HOSTS = Set.of(
            "100.100.100.200",       // 阿里云 ECS
            "169.254.169.254",       // AWS / Azure / GCP / OpenStack 通用
            "169.254.0.23",          // 腾讯云
            "192.0.0.192",           // Oracle Cloud
            "metadata.google.internal",
            "metadata.tencentyun.com",
            "instance-data"
    );

    /** 以这些前缀开头的主机名一律视为元数据服务（各家还会派生 xxx.metadata.xxx） */
    private static final String[] METADATA_PREFIXES = {"metadata.", "instance-data."};

    private EndpointGuard() {
    }

    /**
     * Rejects model endpoints that point to a cloud metadata service, by name or by resolved
     * address. Private addresses stay allowed because on-premise models live there.
     */
    static void assertAllowed(URI uri) throws LlmCallException {
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new LlmCallException("模型 baseUrl 不合法（取不到主机名）：" + uri);
        }
        String h = stripBrackets(host).toLowerCase(Locale.ROOT);

        if (METADATA_HOSTS.contains(h)) {
            throw new LlmCallException("模型 baseUrl 指向云元数据服务（" + h + "），已拒绝。"
                    + "这里应填模型服务的地址，如 https://api.deepseek.com 或内网 vLLM 地址");
        }
        for (String prefix : METADATA_PREFIXES) {
            if (h.startsWith(prefix)) {
                throw new LlmCallException("模型 baseUrl 指向元数据服务主机名（" + h + "），已拒绝");
            }
        }

        // 解析后检查：挡住"域名 A 记录指向元数据 IP"这种绕过写法。
        // 解析失败不在这里拦 —— 交给后续 HTTP 调用报"连不上"，错误信息对用户更有用。
        try {
            for (InetAddress addr : InetAddress.getAllByName(h)) {
                if (addr.isLinkLocalAddress()) {
                    throw new LlmCallException("模型 baseUrl 解析到链路本地地址（" + addr.getHostAddress()
                            + "），这是云元数据服务的典型地址，已拒绝");
                }
                if (addr.isAnyLocalAddress()) {
                    throw new LlmCallException("模型 baseUrl 解析到 0.0.0.0，已拒绝");
                }
                if (METADATA_HOSTS.contains(addr.getHostAddress())) {
                    throw new LlmCallException("模型 baseUrl 解析到云元数据地址（" + addr.getHostAddress()
                            + "），已拒绝");
                }
            }
        } catch (UnknownHostException e) {
            // 域名解析不了：交给实际请求去失败，这里不吞掉也不改写错误
        }
    }

    private static String stripBrackets(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }
}
