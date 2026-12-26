package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.FolderAdminService;
import com.aiplm.plm.core.service.FolderAdminService.AclRow;
import com.aiplm.plm.core.service.FolderAdminService.BinItem;
import com.aiplm.plm.core.service.FolderAdminService.GrantCmd;
import com.aiplm.plm.core.service.FolderAdminService.Grantee;
import com.aiplm.plm.web.support.Body;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Recycle bin of documents and folders, moving documents, and folder permissions. */
@RestController
@RequestMapping("/api/docs")
@RequiredArgsConstructor
public class DocFolderController {

    private final FolderAdminService service;

    @GetMapping("/recycle")
    public R<List<BinItem>> bin(@RequestParam(required = false) String keyword) {
        return R.ok(service.bin(keyword));
    }

    @PostMapping("/recycle/docs/{id}/restore")
    public R<Void> restoreDoc(@PathVariable Long id) {
        service.restoreDoc(id);
        return R.ok();
    }

    @PostMapping("/recycle/folders/{id}/restore")
    public R<Void> restoreFolder(@PathVariable Long id) {
        service.restoreFolder(id);
        return R.ok();
    }

    /** Body: {@code folderId}; null takes the document out of its folder. */
    @PutMapping("/{id}/folder")
    public R<Void> move(@PathVariable Long id, @RequestBody JsonNode b) {
        service.moveDoc(id, Body.id(b, "folderId"));
        return R.ok();
    }

    @GetMapping("/folders/{id}/acl")
    public R<List<AclRow>> acl(@PathVariable Long id) {
        return R.ok(service.acl(id));
    }

    /** Body: {@code grants: [{granteeType, granteeId, permBits}]}; replaces the entries of this folder. */
    @PutMapping("/folders/{id}/acl")
    public R<List<AclRow>> saveAcl(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.saveAcl(id, Body.list(b, "grants").stream().map(g ->
                new GrantCmd(Body.text(g, "granteeType"), Body.id(g, "granteeId"), Body.id(g, "permBits"))).toList()));
    }

    @GetMapping("/folders/{id}/grantees")
    public R<List<Grantee>> grantees(@PathVariable Long id, @RequestParam(required = false) String keyword) {
        return R.ok(service.grantees(id, keyword));
    }
}
