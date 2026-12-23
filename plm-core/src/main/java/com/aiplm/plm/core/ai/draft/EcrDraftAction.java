package com.aiplm.plm.core.ai.draft;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.ai.tool.impl.ToolSupport;
import com.aiplm.plm.core.domain.ChangeIssue;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.MdDict;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.dto.AddAffectedCmd;
import com.aiplm.plm.core.dto.ChangeVO;
import com.aiplm.plm.core.dto.CreateEcrCmd;
import com.aiplm.plm.core.mapper.ChangeIssueMapper;
import com.aiplm.plm.core.mapper.ChangeItemMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ChangeService;
import com.aiplm.plm.core.service.MdDictService;
import com.aiplm.plm.core.service.PlmLookupService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * AI 起草变更申请（{@code ECR_DRAFT}，UC-AI-03，docs/21 §3.4「变更」第一行）。
 *
 * <p>参数：
 * <pre>
 * {"name": "...", "description": "...", "category": "DESIGN", "priority": "HIGH",
 *  "issueIds": ["..."],
 *  "affected": [{"partNumber": "...", "impactType": "REVISE", "reason": "..."}]}
 * </pre>
 *
 * <p>边界：
 * <ul>
 *   <li><b>L2，上限 L2</b>：ECR 一建就有编号、进审批链，撤销不了 —— 只能起草、人确认（V1_30）；</li>
 *   <li>类别 / 优先级 / 处置策略的取值来自字典，模型编的值起草即拒（不进草稿）；</li>
 *   <li>影响项里的物料必须真实存在，取其<b>当前版本</b>；物料编码是模型最容易编的东西；</li>
 *   <li>建 ECR 走 {@link ChangeService}（权限、问题关联规则都在那里），不直接写表（AI-D2）；</li>
 *   <li>建成的 ECR 记 {@code ai_draft_id}（AC-3：AI 创建的 ECR 有标记）。</li>
 * </ul>
 * <p>"删除 / 作废已发布对象"不是可起草的操作 —— 根本没有登记对应的 DraftAction（AC-4：写操作白名单）。
 */
@Component
public class EcrDraftAction implements DraftAction {

    public static final String OP_CODE = "ECR_DRAFT";
    private static final int MAX_AFFECTED = 50;

    private final ChangeService changeService;
    private final ChangeItemMapper changeItemMapper;
    private final ChangeIssueMapper issueMapper;
    private final MdDictService dictService;
    private final PlmLookupService lookup;
    private final ToolSupport support;

    public EcrDraftAction(ChangeService changeService, ChangeItemMapper changeItemMapper,
                          ChangeIssueMapper issueMapper, MdDictService dictService, PlmLookupService lookup,
                          ToolSupport support) {
        this.changeService = changeService;
        this.changeItemMapper = changeItemMapper;
        this.issueMapper = issueMapper;
        this.dictService = dictService;
        this.lookup = lookup;
        this.support = support;
    }

    @Override
    public String opCode() {
        return OP_CODE;
    }

    @Override
    public String aclTarget() {
        return AclTargets.CHANGE;
    }

    @Override
    public long requiredPerm() {
        return PermBits.CREATE;
    }

    @Override
    public Prepared prepare(JsonNode payload, String sourceText) {
        String name = ToolSupport.str(payload, "name");
        if (!StringUtils.hasText(name)) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "name（变更申请名称）必填：一句话说清要改什么");
        }
        String category = upper(ToolSupport.str(payload, "category"));
        String priority = upper(ToolSupport.str(payload, "priority"));
        requireDict("CHANGE_CATEGORY", "category", category, false);
        requireDict("CHANGE_PRIORITY", "priority", priority, false);

        // 关联问题：必须存在、未关闭
        Map<String, String> before = new TreeMap<>();
        List<Map<String, Object>> issues = new ArrayList<>();
        for (Long id : ids(payload.path("issueIds"))) {
            ChangeIssue i = issueMapper.selectOne(Wrappers.<ChangeIssue>lambdaQuery()
                    .eq(ChangeIssue::getId, id).eq(ChangeIssue::getTenantId, TenantContext.get())
                    .eq(ChangeIssue::getDeletedAt, 0L));
            if (i == null) {
                throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "问题单不存在：" + id);
            }
            // 起草时问题的状态进快照：等待确认期间问题被关掉了，这份草稿的依据就不成立了（STALE）
            before.put("issue:" + id, nvl(i.getStateCode()));
            issues.add(Map.of("issueNo", nvl(i.getIssueNo()), "title", nvl(i.getTitle()), "state", nvl(i.getStateCode())));
        }

        Set<String> strategies = dictService.listByType("CHANGE_IMPACT_STRATEGY").stream()
                .map(MdDict::getDictCode).collect(Collectors.toSet());
        List<Map<String, Object>> affected = new ArrayList<>();
        List<String> unknownParts = new ArrayList<>();
        JsonNode arr = payload.path("affected");
        if (arr.isArray() && arr.size() > MAX_AFFECTED) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "影响项一次最多 " + MAX_AFFECTED + " 个；更多的请在 ECR 里用反查候选补");
        }
        for (JsonNode n : arr) {
            String pn = ToolSupport.str(n, "partNumber");
            Part p = StringUtils.hasText(pn) ? support.findPart(pn) : null;
            if (p == null) {
                unknownParts.add(pn);
                continue;
            }
            String impact = upper(ToolSupport.str(n, "impactType"));
            if (impact == null) {
                impact = "REVISE";
            }
            if (!strategies.contains(impact)) {
                throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "处置策略只能是 " + strategies + "，收到 " + impact);
            }
            Long revId = lookup.resolveLatestRevisionId(p.getId());
            before.put("part:" + p.getPartNumber(), String.valueOf(revId));
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("partNumber", p.getPartNumber());
            a.put("partName", p.getName());
            a.put("revisionId", String.valueOf(revId));
            a.put("impactType", impact);
            a.put("reason", ToolSupport.str(n, "reason"));
            a.put("inSource", sourceText == null ? null : PartAttrFillAction.appearsIn(p.getPartNumber(), sourceText));
            affected.add(a);
        }
        if (!unknownParts.isEmpty()) {
            // 物料编码是模型最容易编的：一个不存在的编码进了 ECR，评审的人会以为"有这么个件要改"
            throw BizException.of(ErrorCode.PART_NOT_FOUND, "这些物料编码在系统里不存在：" + unknownParts
                    + "（用 search_parts 查到真实编码再起草；原文没写编码就不要列影响项）");
        }

        // 字段完整率（P3 AI 验收 ①）：给确认卡片和评测脚本看"AI 填了几项"
        List<String> missing = new ArrayList<>();
        if (!StringUtils.hasText(ToolSupport.str(payload, "description"))) {
            missing.add("description");
        }
        if (category == null) {
            missing.add("category");
        }
        if (priority == null) {
            missing.add("priority");
        }
        if (affected.isEmpty()) {
            missing.add("affected");
        }
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("name", name.trim());
        preview.put("description", ToolSupport.str(payload, "description"));
        preview.put("category", category);
        preview.put("priority", priority);
        preview.put("issues", issues);
        preview.put("affected", affected);
        preview.put("missingFields", missing);
        preview.put("completeness", (4 - missing.size()) + "/4");
        return new Prepared(null, name.trim(),
                "起草变更申请「" + name.trim() + "」：关联问题 " + issues.size() + " 个、影响项 " + affected.size() + " 个"
                        + (missing.isEmpty() ? "" : "（未填：" + String.join("、", missing) + "）"),
                before, preview);
    }

    @Override
    public Map<String, Object> apply(JsonNode payload) {
        String name = ToolSupport.str(payload, "name").trim();
        ChangeVO ecr = changeService.createEcr(new CreateEcrCmd(name, ToolSupport.str(payload, "description"),
                upper(ToolSupport.str(payload, "category")), upper(ToolSupport.str(payload, "priority")),
                ids(payload.path("issueIds")), null, null, List.of()));
        List<AddAffectedCmd> items = new ArrayList<>();
        for (JsonNode n : payload.path("affected")) {
            Part p = support.findPart(ToolSupport.str(n, "partNumber"));
            if (p == null) {
                throw BizException.of(ErrorCode.PART_NOT_FOUND, "物料已不存在：" + ToolSupport.str(n, "partNumber"));
            }
            String impact = upper(ToolSupport.str(n, "impactType"));
            items.add(new AddAffectedCmd("PART_REVISION", lookup.resolveLatestRevisionId(p.getId()),
                    impact == null ? "REVISE" : impact, ToolSupport.str(n, "reason"), "AUTO"));
        }
        if (!items.isEmpty()) {
            changeService.addAffected(ecr.id(), items);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("changeId", String.valueOf(ecr.id()));
        out.put("changeNo", ecr.changeNo());
        out.put("affected", items.size());
        return out;
    }

    @Override
    public void afterApplied(Long draftId, Map<String, Object> result) {
        if (result == null || result.get("changeId") == null) {
            return;
        }
        ChangeItem patch = new ChangeItem();
        patch.setId(Long.valueOf(String.valueOf(result.get("changeId"))));
        patch.setAiDraftId(draftId);
        changeItemMapper.updateById(patch);
    }

    // ------------------------------------------------------------------

    private void requireDict(String type, String field, String code, boolean required) {
        if (code == null) {
            if (required) {
                throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, field + " 必填");
            }
            return;
        }
        Set<String> codes = dictService.listByType(type).stream().map(MdDict::getDictCode).collect(Collectors.toSet());
        if (!codes.contains(code)) {
            throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, field + " 只能是 " + codes + "，收到 " + code);
        }
    }

    /**
     * Parses issue ids from the draft payload and rejects malformed ones, since the payload was
     * produced by a model.
     */
    private static List<Long> ids(JsonNode arr) {
        List<Long> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                String s = n.asText();
                if (StringUtils.hasText(s)) {
                    try {
                        out.add(Long.valueOf(s.trim()));
                    } catch (NumberFormatException e) {
                        throw BizException.of(ErrorCode.AI_TOOL_ARGS_INVALID, "issueIds 里有非法 id：" + s);
                    }
                }
            }
        }
        return out;
    }

    private static String upper(String s) {
        return StringUtils.hasText(s) ? s.trim().toUpperCase() : null;
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}
