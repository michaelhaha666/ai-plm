package com.aiplm.plm.core.ai.classify;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.ai.suggest.SuggestionHandler;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.ClassificationService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** 物料分类建议被采纳：走分类服务把这一件归进选中的分类（覆盖语义，审计记人） */
@Component
public class PartClassifySuggestHandler implements SuggestionHandler {

    private final ClassificationService classificationService;

    public PartClassifySuggestHandler(ClassificationService classificationService) {
        this.classificationService = classificationService;
    }

    @Override
    public String opCode() {
        return AiClassificationService.OP_SUGGEST;
    }

    @Override
    public String aclTarget() {
        return AclTargets.MD;
    }

    @Override
    public long requiredPerm() {
        return PermBits.UPDATE;
    }

    @Override
    public Map<String, Object> adopt(Long targetId, JsonNode candidate) {
        Long clsId = Long.valueOf(candidate.path("classificationId").asText());
        classificationService.assign(clsId, List.of(targetId));
        return Map.of("classificationId", String.valueOf(clsId), "path", candidate.path("path").asText(""));
    }
}
