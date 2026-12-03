package com.aiplm.plm.core.dto;

import java.time.LocalDateTime;

/**
 * 生效性解析上下文（按什么口径看这棵 BOM）。
 *
 * <p>★ 一个查询上下文有<b>四个维度</b>，对应生效性的四种粒度：
 * 日期（DATE）、序列号（SERIAL）、批次（LOT）、配置项（UNIT）。
 * 用户问"2026-06-01 之后造的这批机器用哪些件"，就是给 asOf；
 * 问"SN-120 这台用什么"，就是给 serial。
 *
 * <p><b>未提供的维度视为"无法判定"，一律不隐藏</b>。
 * 这个选择不是随手定的：如果未给 asOf 就把带 DATE 生效性的行藏起来，
 * 那么默认打开 BOM 会缺行 —— 而用户"少看到几行"通常不会察觉，
 * 直到备料漏件才暴露。宁可多显示（并在界面上标出该行有生效性约束），
 * 也不要在信息不足时做减法。
 */
public record EffectivityQuery(
        LocalDateTime asOf,
        String serial,
        String lot,
        Long configItemId
) {

    public static EffectivityQuery none() {
        return new EffectivityQuery(null, null, null, null);
    }

    public static EffectivityQuery at(LocalDateTime asOf) {
        return new EffectivityQuery(asOf, null, null, null);
    }

    /** 是否给了任何维度。全空时调用方可以跳过整轮生效性过滤（省一次查询） */
    public boolean isEmpty() {
        return asOf == null
                && (serial == null || serial.isBlank())
                && (lot == null || lot.isBlank())
                && configItemId == null;
    }
}
