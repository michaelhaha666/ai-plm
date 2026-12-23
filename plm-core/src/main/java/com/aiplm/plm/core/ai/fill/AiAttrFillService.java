package com.aiplm.plm.core.ai.fill;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.AiConversationRunner;
import com.aiplm.plm.core.ai.AiConversationRunner.ToolStep;
import com.aiplm.plm.core.ai.autonomy.AutonomyService;
import com.aiplm.plm.core.ai.draft.DraftService;
import com.aiplm.plm.core.ai.draft.DraftService.DraftVO;
import com.aiplm.plm.core.ai.draft.PartAttrFillAction;
import com.aiplm.plm.core.ai.llm.LlmGateway;
import com.aiplm.plm.core.ai.tool.AiTool;
import com.aiplm.plm.core.ai.tool.AiToolRegistry;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.AuditService;
import com.aiplm.plm.core.service.FileTextService;
import com.aiplm.plm.core.service.AuditService.AuditEntry;
import com.aiplm.plm.core.service.CapabilityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * PA 样板：<b>AI 属性填充</b>（docs/21 §3.4 物料主数据"拖入规格书，AI 抽取属性并预填"）。
 *
 * <p>人给一段原文（规格书摘录、图纸标题栏文字、邮件），AI 读物料当前属性、从原文抽取、
 * 调用 {@code draft_part_attributes} <b>起草</b> —— 结果是待确认的草稿，业务数据零变化（L2）。
 * 人在确认卡片上看"旧值 → 新值 + 是否在原文里找得到"，确认后才落库。
 *
 * <p>只给三个工具：get_part（看字段与当前值）、list_dict（查取值）、draft_part_attributes（起草）。
 */
@Service
public class AiAttrFillService {

    public static final String CAPABILITY = "AI_ATTR_FILL";
    public static final String PROMPT_VERSION = "ai-attr-fill@1";
    private static final Set<String> TOOLS = Set.of("get_part", "list_dict", "draft_part_attributes");
    private static final int MAX_TEXT_CHARS = 4000;
    private static final int MAX_STEPS = 6;
    private static final int MAX_TOKENS = 2048;

    static final String SYSTEM_PROMPT = """
            你是 AI_PLM 里的物料建档助手。用户会给出一个物料编码和一段原文（规格书、图纸标题栏、邮件等），
            你的任务是从原文中抽取该物料的属性值，并调用 draft_part_attributes 起草一份待用户确认的属性填充草稿。
            步骤与规则：
            1. 先用 get_part 查看该物料当前的属性编码、名称与现值。
            2. 只填原文里有明确依据的属性；原文没提到的、你只能靠常识猜的，一律不填。
            3. values 的键必须是 get_part 返回的属性编码；值尽量照抄原文写法。
            4. 与现值相同的属性不要放进 values。
            5. 一次只起草一份草稿；起草后用一两句话告诉用户填了哪些、哪些原文里没找到依据，并明确说明"已起草，等待你确认"——不能说已经修改。
            6. 物料未检出或没有可填的属性时，直接说明原因，不要反复重试。
            """;

    private final CapabilityService capabilityService;
    private final AutonomyService autonomyService;
    private final AclService aclService;
    private final AiToolRegistry toolRegistry;
    private final AiConversationRunner runner;
    private final DraftService draftService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final FileTextService fileTextService;

    public AiAttrFillService(CapabilityService capabilityService, AutonomyService autonomyService,
                             AclService aclService, AiToolRegistry toolRegistry, AiConversationRunner runner,
                             DraftService draftService, AuditService auditService, ObjectMapper objectMapper,
                             FileTextService fileTextService) {
        this.fileTextService = fileTextService;
        this.capabilityService = capabilityService;
        this.autonomyService = autonomyService;
        this.aclService = aclService;
        this.toolRegistry = toolRegistry;
        this.runner = runner;
        this.draftService = draftService;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public record FillResult(String sessionId, boolean degraded, String degradeReason, String answer,
                             List<DraftVO> drafts, List<ToolStep> steps, String modelRef, String promptVersion,
                             long durationMs) {
    }

    /**
     * 从文件（图纸 PDF 的文字层 / 规格书文本）抽属性：取文字 → 收窄到标题栏附近 → 走 {@link #fill}。
     *
     * <p>取不到文字（扫描件、不支持的格式）<b>直接拒绝并说明原因</b>，不去调模型 —— 没有原文就没有出处，
     * 让模型"看文件名猜"等于鼓励编造。原文收窄只删行、不改字，出处核对照常成立。
     */
    public FillResult fillFromFile(String partNumber, Long fileId) {
        if (fileId == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "文件不能为空");
        }
        FileTextService.Extracted e = fileTextService.extract(fileId);
        if (!e.hasText()) {
            throw BizException.of(ErrorCode.OPERATION_REJECTED, "无法从「" + e.fileName() + "」读到文字：" + e.note());
        }
        return fill(partNumber, FileTextService.focus(e.text(), MAX_TEXT_CHARS));
    }

    /**
     * Extracts attribute values from free text and stores them as a draft. The user needs UPDATE
     * permission on parts before the model is called; the part itself is not changed here.
     */
    public FillResult fill(String partNumber, String text) {
        if (!StringUtils.hasText(partNumber) || !StringUtils.hasText(text)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "物料编码与原文都不能为空");
        }
        if (text.length() > MAX_TEXT_CHARS) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "原文过长（上限 " + MAX_TEXT_CHARS + " 字），请截取与该物料相关的段落");
        }
        capabilityService.requireEffective(CAPABILITY);
        // 起草写操作：发起人自己必须有改物料的权限（AI 不拥有人没有的权限）。在调模型之前就拦，免得白花额度
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.UPDATE);
        int level = autonomyService.levelOf(PartAttrFillAction.OP_CODE);
        if (level < AutonomyService.L2_DRAFT_CONFIRM) {
            throw BizException.of(ErrorCode.AI_AUTONOMY_VIOLATION,
                    PartAttrFillAction.OP_CODE + " 当前为 L" + level + "，AI 不得起草属性填充");
        }

        long t0 = System.nanoTime();
        String sessionId = UUID.randomUUID().toString();
        List<AiTool> tools = toolRegistry.list(UserContext.get()).stream()
                .filter(t -> TOOLS.contains(t.name())).toList();
        String pn = partNumber.trim();
        String user = "物料编码：" + pn + "\n原文：\n<<<\n" + text.trim() + "\n>>>";

        AiConversationRunner.Outcome o = runner.run(new AiConversationRunner.Spec(
                SYSTEM_PROMPT, user, tools, sessionId, PROMPT_VERSION, text,
                LlmGateway.LEVEL_INTERNAL, MAX_STEPS, MAX_TOKENS));

        // 草稿以服务端记录为准，不以模型的话为准：模型说"已起草"但没真调工具，这里就是空列表
        List<DraftVO> drafts = new ArrayList<>();
        for (AiToolRegistry.CallOutcome c : o.outcomes()) {
            if ("draft_part_attributes".equals(c.tool()) && !c.result().isError()
                    && c.result().structured() instanceof java.util.Map<?, ?> m && m.get("draftId") != null) {
                drafts.add(draftService.get(Long.valueOf(String.valueOf(m.get("draftId")))));
            }
        }
        boolean degraded = o.degradeReason() != null;
        long ms = (System.nanoTime() - t0) / 1_000_000;

        ObjectNode after = objectMapper.createObjectNode();
        after.put("partNumber", pn);
        after.put("textChars", text.length());
        after.set("draftIds", objectMapper.valueToTree(drafts.stream().map(d -> String.valueOf(d.id())).toList()));
        auditService.record(new AuditEntry(AuditService.ACTOR_AI, AuditService.AI_MODE_DRAFT, "AI_FILL_ATTR",
                AclTargets.PART, null, pn, null, after.toString(), !degraded, o.degradeReason(), (int) ms,
                null, null, o.modelRef(), PROMPT_VERSION, level, sessionId));

        return new FillResult(sessionId, degraded,
                degraded ? o.degradeReason() + "。可在物料详情页手工编辑属性。" : null,
                degraded ? null : o.answer(), drafts, o.steps(), o.modelRef(), PROMPT_VERSION, ms);
    }
}
