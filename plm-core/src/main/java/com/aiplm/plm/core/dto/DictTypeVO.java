package com.aiplm.plm.core.dto;

/**
 * 字典类型清单的一项（配置页左边栏）。
 *
 * <p>★ 字典类型<b>没有登记表</b> —— 它是 {@code md_dict.dict_type} 上自然长出来的。
 * 这个 VO 把"现在有哪些类、每类多少项、其中多少是系统内置的"一次给全，
 * 配置页才不用先猜类名再去查。
 *
 * @param dictType    类型编码
 * @param itemCount   该类下未删除的项数
 * @param systemCount 其中系统内置（不可删/不可停用）的项数
 * @param disabledCount 已停用的项数（配置页要能把它启用回来，所以必须看得见）
 */
public record DictTypeVO(
        String dictType,
        long itemCount,
        long systemCount,
        long disabledCount
) {
}
