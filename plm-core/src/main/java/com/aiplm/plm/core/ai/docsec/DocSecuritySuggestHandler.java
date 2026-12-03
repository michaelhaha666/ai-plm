package com.aiplm.plm.core.ai.docsec;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.ai.suggest.SuggestionHandler;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.DocSecurityService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 密级 / 发放对象建议被采纳。
 * <ul>
 *   <li>密级候选：走密级服务设置（降密要理由 —— 理由写明"采纳 AI 建议"及其依据，审计记人）；</li>
 *   <li>发放对象候选：<b>不写库</b>，只把对象回给前端填进发放单 —— 发不发、什么时候发仍由人在发放单上点。</li>
 * </ul>
 */
@Component
public class DocSecuritySuggestHandler implements SuggestionHandler {

    private final DocSecurityService securityService;

    public DocSecuritySuggestHandler(DocSecurityService securityService) {
        this.securityService = securityService;
    }

    @Override
    public String opCode() {
        return AiDocSuggestService.OP;
    }

    @Override
    public String aclTarget() {
        return AclTargets.DOC;
    }

    @Override
    public long requiredPerm() {
        return PermBits.UPDATE;
    }

    @Override
    public Map<String, Object> adopt(Long targetId, JsonNode c) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (AiDocSuggestService.KIND_LEVEL.equals(c.path("kind").asText())) {
            String reason = "采纳 AI 密级建议：" + c.path("reason").asText("");
            securityService.setLevel(targetId, c.path("levelCode").asText(), reason.length() > 450 ? reason.substring(0, 450) : reason);
            r.put("levelCode", c.path("levelCode").asText());
        } else {
            r.put("granteeType", c.path("granteeType").asText());
            r.put("granteeId", c.path("granteeId").asText(null));
            r.put("granteeName", c.path("granteeName").asText());
        }
        return r;
    }
}
