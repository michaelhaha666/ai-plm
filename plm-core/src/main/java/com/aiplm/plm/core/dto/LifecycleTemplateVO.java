package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 一个生命周期模板的完整形态（模板 + 状态 + 转换），配置页一次取全。
 *
 * <p>★ {@code usageCount} 是删不掉的<b>原因</b>，不是装饰。
 * 生命周期模板被删掉之后，引用了它的对象会变成"状态机没了、状态还在"的孤儿 ——
 * 这种数据既查不出错在哪、也修不回来。所以删除前必须先把"有谁在用"摆出来，
 * 让用户先去改对象，而不是给他一个"删除失败"然后就完了。
 *
 * @param states     该模板的状态，按 sort_order
 * @param transitions 该模板允许的流转边
 * @param usageCount 正引用该模板的对象数（来自 part_revision / doc_revision 各域）
 */
public record LifecycleTemplateVO(
        Long id,
        String templateCode,
        String name,
        String templateRev,
        String initialStateCode,
        String description,
        Boolean isActive,
        List<Object> states,
        List<Object> transitions,
        long usageCount
) {
}
