package com.aiplm.plm.core.ai.tool;

/**
 * 工具返回值：<b>双通道</b>（UC-AI-01 AC-5）。
 *
 * @param isError    业务层面的失败（查无此物、参数语义不对）。不是异常 —— 是给模型的正常信息
 * @param structured 结构化结果（给程序：幻觉校验、证据列表、前端渲染）
 * @param text       一段人话摘要（给模型：先给总量再给细节，docs/03 §3）
 */
public record ToolResult(boolean isError, Object structured, String text) {

    public static ToolResult ok(Object structured, String text) {
        return new ToolResult(false, structured, text);
    }

    public static ToolResult error(String text) {
        return new ToolResult(true, null, text);
    }
}
