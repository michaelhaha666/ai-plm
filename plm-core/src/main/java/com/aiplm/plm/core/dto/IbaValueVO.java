package com.aiplm.plm.core.dto;

/**
 * 某个实体上的一个属性值（详情页 / 版本对比用）。
 *
 * <p>{@code value} 是 {@code value_json} 解析回来的<b>原值</b>，不是投影值 ——
 * 投影（value_text 的定宽补零）只服务于检索，给人看必须是原值。
 */
public record IbaValueVO(
        String ibaCode,
        String name,
        String dataType,
        Object value,
        /** 展示用文本：数值/日期转成人类可读形式 */
        String display
) {
}
