package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.DocSignatureService;
import com.aiplm.plm.core.service.DocSignatureService.SignPanelVO;
import com.aiplm.plm.core.service.DocSignatureService.SignatureVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 电子签章（UC-DOC-07）。签署是签字位：只有人工接口，没有 AI 工具。
 */
@RestController
@RequestMapping("/api/docs")
public class DocSignatureController {

    private final DocSignatureService signatureService;

    public DocSignatureController(DocSignatureService signatureService) {
        this.signatureService = signatureService;
    }

    @GetMapping("/{docId}/signatures")
    public R<SignPanelVO> panel(@PathVariable Long docId) {
        return R.ok(signatureService.panel(docId));
    }

    /** body: {slotCode, positionJson?}（positionJson 形如 {"page":1,"x":320,"y":1180,"w":90,"h":28}） */
    @PostMapping("/{docId}/signatures")
    public R<SignatureVO> sign(@PathVariable Long docId, @RequestBody Map<String, String> body) {
        return R.ok(signatureService.sign(docId, body.get("slotCode"), body.get("positionJson")));
    }

    @PostMapping("/{docId}/signatures/verify")
    public R<List<SignatureVO>> verify(@PathVariable Long docId) {
        return R.ok(signatureService.verify(docId));
    }

    @PostMapping("/signatures/{signatureId}/revoke")
    public R<SignatureVO> revoke(@PathVariable Long signatureId) {
        return R.ok(signatureService.revoke(signatureId));
    }
}
