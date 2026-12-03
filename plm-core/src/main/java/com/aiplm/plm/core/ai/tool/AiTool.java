package com.aiplm.plm.core.ai.tool;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 一个 AI 工具 = 一项领域能力（docs/21 §3.2 工具层，AI-D2）。
 *
 * <p>AI 只能通过工具碰数据，工具只能通过<b>领域服务</b>碰数据 —— 所以页面上的
 * ACL、"已发布不可变"、主数据归属这些规则只写一次，AI 绕不过去。
 * 工具实现里禁止直接拼 SQL 查业务表（只读的"按编码定位"例外，它不返回任何不经服务的数据）。
 *
 * <p>站内 AI 与将来的 PLM-MCP 对外端点<b>共用</b>这一套工具（不维护两套）。
 *
 * <p>写 {@link #description()} 的规矩（docs/03 §2.1 ④、docs/21 §6 第 9 条）：
 * 写给模型看，说清"<b>什么时候该用我</b>"和"什么时候别用我、该用谁"，不是写给人看的功能介绍。
 */
public interface AiTool {

    /** 稳定的工具名（snake_case）。改名 = 破坏所有已有提示词与评测集，不要改 */
    String name();

    String description();

    /** 入参 JSON Schema（type=object）。{@code required} 由注册表统一校验 */
    Map<String, Object> inputSchema();

    /** 鉴权落点：{@link com.aiplm.plm.core.security.AclTargets} 之一 */
    String aclTarget();

    /** 需要的权限位。只读工具都是 READ */
    default long requiredPerm() {
        return PermBits.READ;
    }

    /**
     * 审计里的 ai_mode：只读工具 READ；起草类工具 DRAFT（它本身不落业务表，只产出待人确认的草稿）。
     * 没有 EXECUTE 类工具：L3 直接执行尚未交付（docs/21 §8）。
     */
    default String aiMode() {
        return com.aiplm.plm.core.service.AuditService.AI_MODE_READ;
    }

    /** 工具返回数据的最高密级，决定结果能发往哪些模型（docs/21 §6 第 7 条） */
    default String dataLevel() {
        return LlmGateway.LEVEL_INTERNAL;
    }

    /**
     * 执行。参数已经过 {@code required} 校验与 ACL 二次校验。
     *
     * <p>业务上的"查无此物"不要抛异常，返回 {@link ToolResult#error}：
     * 那是给模型的正常信息（让它换个问法），不是服务器错误（UC-AI-01 AC-4）。
     */
    ToolResult execute(JsonNode args);

    /** 需要调用上下文（会话号、模型、原文）的工具覆写这个；默认忽略上下文 */
    default ToolResult execute(JsonNode args, AiToolRegistry.CallContext ctx) {
        return execute(args);
    }
}
