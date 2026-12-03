package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.ai.classify.AiClassificationService;
import com.aiplm.plm.core.ai.docsec.AiDocSuggestService;
import com.aiplm.plm.core.ai.importmap.AiImportTemplateService;
import com.aiplm.plm.core.ai.role.AiRoleSuggestService;
import com.aiplm.plm.core.ai.suggest.SuggestionService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * L1 建议与 L2 起草（V1_39）：分类建议 / 分类树起草、密级与发放范围建议、导入模板起草、角色授权建议，
 * 以及 L1 建议的采纳 / 不采纳。
 *
 * <p>★ L1 的采纳是人的写操作（走领域服务、审计记人）；L2 的产物是草稿，确认走 {@code /api/ai/drafts/{id}/confirm}。
 */
@RestController
@RequestMapping("/api/ai")
public class AiSuggestController {

    private final AiClassificationService classificationService;
    private final AiDocSuggestService docSuggestService;
    private final AiImportTemplateService importTemplateService;
    private final AiRoleSuggestService roleSuggestService;
    private final SuggestionService suggestionService;

    public AiSuggestController(AiClassificationService classificationService, AiDocSuggestService docSuggestService,
                               AiImportTemplateService importTemplateService, AiRoleSuggestService roleSuggestService,
                               SuggestionService suggestionService) {
        this.classificationService = classificationService;
        this.docSuggestService = docSuggestService;
        this.importTemplateService = importTemplateService;
        this.roleSuggestService = roleSuggestService;
        this.suggestionService = suggestionService;
    }

    // ---------------- 分类 ----------------

    /** 分类树起草（L2）：结果里的 draft 进审阅队列，确认才建节点、归类物料 */
    @PostMapping("/classifications/tree-draft")
    public R<AiClassificationService.TreeDraftResult> treeDraft() {
        return R.ok(classificationService.draftTree());
    }

    /** 物料分类建议（L1） */
    @PostMapping("/parts/{id}/classify-suggest")
    public R<AiClassificationService.SuggestResult> classifySuggest(@PathVariable Long id) {
        return R.ok(classificationService.suggestForPart(id));
    }

    // ---------------- 文档 ----------------

    @PostMapping("/docs/{id}/security-suggest")
    public R<AiDocSuggestService.Result> securitySuggest(@PathVariable Long id) {
        return R.ok(docSuggestService.suggestLevel(id));
    }

    @PostMapping("/docs/{id}/grantee-suggest")
    public R<AiDocSuggestService.Result> granteeSuggest(@PathVariable Long id) {
        return R.ok(docSuggestService.suggestGrantees(id));
    }

    // ---------------- 导入模板 ----------------

    @PostMapping(value = "/import-templates/draft", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<AiImportTemplateService.Result> importTemplateDraft(
            @RequestParam String baseTplCode,
            @RequestParam(required = false) Integer headerRow,
            @RequestParam(required = false) String name,
            @RequestPart("file") MultipartFile file) throws IOException {
        return R.ok(importTemplateService.draft(baseTplCode, file.getBytes(), file.getOriginalFilename(), headerRow, name));
    }

    // ---------------- 角色 ----------------

    /** body：{@code jobText}（岗位描述） */
    @PostMapping("/users/{id}/role-suggest")
    public R<AiRoleSuggestService.Result> roleSuggest(@PathVariable Long id, @RequestBody JsonNode body) {
        return R.ok(roleSuggestService.suggest(id, body == null ? null : body.path("jobText").asText(null)));
    }

    // ---------------- L1 建议的决定 ----------------

    @GetMapping("/suggestions/{id}")
    public R<SuggestionService.SuggestionVO> suggestion(@PathVariable Long id) {
        return R.ok(suggestionService.get(id));
    }

    /** body：{@code indices}（选中的候选序号，0 起；单选也传数组） */
    @PostMapping("/suggestions/{id}/adopt")
    public R<List<Map<String, Object>>> adopt(@PathVariable Long id, @RequestBody JsonNode body) {
        List<Integer> idx = new ArrayList<>();
        JsonNode arr = body == null ? null : body.get("indices");
        if (arr != null && arr.isArray()) {
            arr.forEach(n -> idx.add(n.asInt()));
        } else if (body != null && body.has("index")) {
            idx.add(body.path("index").asInt());
        }
        return R.ok(suggestionService.adopt(id, idx));
    }

    @PostMapping("/suggestions/{id}/dismiss")
    public R<SuggestionService.SuggestionVO> dismiss(@PathVariable Long id, @RequestBody(required = false) JsonNode body) {
        return R.ok(suggestionService.dismiss(id, body == null ? null : body.path("reason").asText(null)));
    }
}
