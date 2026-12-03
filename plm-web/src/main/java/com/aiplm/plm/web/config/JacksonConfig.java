package com.aiplm.plm.web.config;

import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * JSON 序列化定制：{@code Long} 一律以<b>字符串</b>形式下发。
 *
 * <h3>为什么必须这么做</h3>
 * 本表所有主键都是雪花 ID（{@code BIGINT UNSIGNED}，量级约 2×10^18），
 * 而 JavaScript 的 {@code Number} 是 IEEE-754 双精度，安全整数上限只有
 * {@code 2^53-1 ≈ 9.007×10^15}。把雪花 ID 当 JSON 数字下发，浏览器端
 * {@code JSON.parse} 会**静默改变它的值**。实测：
 *
 * <pre>
 *   库里真值              2109655894917570562
 *   浏览器拿到的值        2109655894917570560   ← 末三位被舍入掉了
 * </pre>
 *
 * <p>后果不是"报错"，而是更难查的一类故障：点列表里的物料进详情页，
 * 后端回一句"物料不存在"（因为拿到的 id 确实不存在），
 * 而列表本身看起来完全正常。检出、检入、改属性、版本对比、删除
 * —— 所有按 id 的动作全部落空，且都是这个原因。
 *
 * <p>这类缺陷在纯后端测试里<b>测不出来</b>：Python、Java 的整数都是任意精度，
 * 52 条接口断言全绿也不代表浏览器能正常用。只有真开浏览器点一次才会暴露。
 *
 * <h3>为什么只改 Long 包类型，不动 long 基本类型</h3>
 * 两者语义不同：
 * <ul>
 *   <li>{@code Long}（包类型）在本方案里<b>只用于主键与关联键</b>，且允许为 null ——
 *       全部转成字符串既安全又一致。</li>
 *   <li>{@code long}（基本类型）用于<b>计数与位图</b>：{@code PageResult.total/pages/current/size}、
 *       {@code CurrentUserVO.permBits}、{@code LoginResult.expiresIn}。
 *       这些值远小于 2^53，转成字符串反而会破坏前端的分页计算与比较。</li>
 * </ul>
 *
 * <h3>对 IBA 值 JSON 的影响</h3>
 * 无。{@code md_iba_value.value_json} 由 {@code IbaProjection.project} 构造
 * {@code JsonNode} 后写出，走的是 {@code JsonNode} 自己的序列化器，
 * 不经过按声明类型匹配的 {@code Long} 序列化器（且 IBA 数值类型是
 * {@code BigDecimal}/{@code BigInteger}，本就不是 {@code Long}）。
 *
 * <h3>反序列化</h3>
 * 入参不用改：Jackson 默认能把 JSON 字符串 {@code "2011"} 强制转成 {@code Long}。
 * 也就是说前端拿到的 id 是字符串、原样回传也照常工作。
 */
@Configuration
public class JacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer longToStringCustomizer() {
        return builder -> builder.serializerByType(Long.class, ToStringSerializer.instance);
    }
}
