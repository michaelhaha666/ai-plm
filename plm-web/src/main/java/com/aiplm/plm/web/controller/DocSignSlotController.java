package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.DocSignatureService;
import com.aiplm.plm.core.service.DocSignatureService.SlotRuleVO;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 签署位 → 角色 的绑定配置（管理端）。
 *
 * <p>为什么要单独一个管理端点，而不是塞进字典维护：签署位绑的是<b>权限</b>。
 * 字典页是"改个显示名"的地方，让它可以顺带改权限，等于给了一个没有人会去审计的后门。
 * 这里要 SYS 域 MANAGE_PERM（服务层判），改动进审计（DOC_SIGN_SLOT_ROLE）。
 *
 * <p>★ roleIds 按 JSON 数组收，元素可能是字符串（前端雪花 ID 恒为字符串，docs/20 坑 11）：
 * 所以逐元素按文本转 Long，不整体 `asLong()` —— 整体转会把字符串数组变成 0。
 */
@RestController
@RequestMapping("/api/admin/doc-sign")
public class DocSignSlotController {

    private final DocSignatureService signatureService;

    public DocSignSlotController(DocSignatureService signatureService) {
        this.signatureService = signatureService;
    }

    /** 各签署位的角色绑定（含"这个位还要不要必签"的 requiredForRelease，方便一屏看全） */
    @GetMapping("/slot-roles")
    public R<List<SlotRuleVO>> rules() {
        return R.ok(signatureService.slotRules());
    }

    /** body: {"roleIds": ["10011", "10002"]}；传空数组 = 该位暂停签署（谁也签不了） */
    @PutMapping("/slot-roles/{slotCode}")
    public R<SlotRuleVO> save(@PathVariable String slotCode, @RequestBody JsonNode body) {
        List<Long> ids = new ArrayList<>();
        for (JsonNode n : body.path("roleIds")) {
            String txt = n.asText("").trim();
            if (!txt.isEmpty()) {
                ids.add(Long.parseLong(txt));
            }
        }
        return R.ok(signatureService.saveSlotRule(slotCode, ids));
    }
}
