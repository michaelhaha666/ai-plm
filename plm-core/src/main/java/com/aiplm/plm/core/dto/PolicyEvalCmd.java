package com.aiplm.plm.core.dto;

import java.util.Map;

/**
 * 策略求值请求。
 *
 * <p>{@code context} 是"事实"字典，例如
 * {@code {"docCategory":"DRAWING","securityLevel":"SECRET","state":"RELEASED"}}。
 * 用 Map 而不是强类型：策略条件里的键是<b>数据</b>（写在 condition_json 里），
 * 定义成接口字段等于把可配置的条件集合焊死。
 *
 * <p>求值只回"命中哪些策略、合成出的动作是什么"，<b>不产生副作用</b>。
 * 让求值接口和"执行动作"分开，是因为预览（"如果我发布这个文档，会加水印吗"）
 * 是刚需 —— 而每次预览都执行一遍动作是不可接受的。
 */
public record PolicyEvalCmd(
        String policyType,
        String targetScope,
        Map<String, Object> context
) {
}
