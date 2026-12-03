package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.DocPreviewVO;
import com.aiplm.plm.core.service.DocPreviewService;
import com.aiplm.plm.core.service.DocService;
import com.aiplm.plm.core.service.DocService.CreateDocCmd;
import com.aiplm.plm.core.service.DocService.DocDetailVO;
import com.aiplm.plm.core.service.DocService.DocQuery;
import com.aiplm.plm.core.service.DocService.DocVO;
import com.aiplm.plm.core.service.DocService.FolderVO;
import com.aiplm.plm.core.service.DocService.LinkVO;
import com.aiplm.plm.core.service.DocService.AddRefCmd;
import com.aiplm.plm.core.service.DocService.BatchLinkResult;
import com.aiplm.plm.core.service.DocService.DocRefsVO;
import com.aiplm.plm.core.service.DocService.RecognizeVO;
import com.aiplm.plm.core.service.DocService.RefLinkVO;
import com.aiplm.plm.core.service.DocService.RevisionBriefVO;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 图文档库（UC-DOC-01/02/03）。文件先走 {@code POST /api/files/upload} 拿 fileId，再在这里建文档 / 检入。
 *
 * <p>★ body 里的 id 一律按文本解析（前端雪花 ID 恒为字符串，docs/20 坑 11）。
 */
@RestController
@RequestMapping("/api/docs")
public class DocController {

    private final DocService service;
    private final DocPreviewService previewService;

    public DocController(DocService service, DocPreviewService previewService) {
        this.service = service;
        this.previewService = previewService;
    }

    @GetMapping
    public R<PageResult<DocVO>> page(@RequestParam(defaultValue = "1") long current,
                                     @RequestParam(defaultValue = "20") long size,
                                     @RequestParam(required = false) String keyword,
                                     @RequestParam(required = false) Long folderId,
                                     @RequestParam(required = false) Long typeId,
                                     @RequestParam(required = false) String stateCode) {
        return R.ok(service.page(new DocQuery(current, size, keyword, folderId, typeId, stateCode)));
    }

    @GetMapping("/{id}")
    public R<DocDetailVO> detail(@PathVariable Long id) {
        return R.ok(service.detail(id));
    }

    /** 版本清单：受控发放 / 打印管控都要选"发（打）哪一版"，两者都锁在版本上 */
    @GetMapping("/{id}/revisions")
    public R<List<RevisionBriefVO>> revisions(@PathVariable Long id) {
        return R.ok(service.revisions(id));
    }

    @PostMapping
    public R<DocDetailVO> create(@RequestBody JsonNode b) {
        return R.ok(service.create(new CreateDocCmd(id(b, "typeId"), text(b, "name"), id(b, "folderId"),
                id(b, "fileId"), text(b, "description"), id(b, "partId"), text(b, "linkType"),
                text(b, "securityLevelCode"))));
    }

    @PutMapping("/{id}")
    public R<DocDetailVO> update(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.updateInfo(id, text(b, "name"), text(b, "description")));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.softDelete(id);
        return R.ok();
    }

    @PostMapping("/{id}/checkout")
    public R<DocDetailVO> checkOut(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        service.checkOut(id, text(b, "comment"));
        return R.ok(service.detail(id));
    }

    @PostMapping("/{id}/checkin")
    public R<DocDetailVO> checkIn(@PathVariable Long id, @RequestBody(required = false) JsonNode b) {
        service.checkIn(id, id(b, "fileId"), text(b, "remark"));
        return R.ok(service.detail(id));
    }

    @PostMapping("/{id}/undo-checkout")
    public R<DocDetailVO> undoCheckOut(@PathVariable Long id) {
        service.cancelCheckOut(id);
        return R.ok(service.detail(id));
    }

    @PostMapping("/{id}/state")
    public R<DocDetailVO> changeState(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.changeState(id, text(b, "toState"), text(b, "comment")));
    }

    @PostMapping("/{id}/links")
    public R<LinkVO> link(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.linkPart(id, id(b, "partId"), text(b, "linkType")));
    }

    @DeleteMapping("/links/{linkId}")
    public R<Void> unlink(@PathVariable Long linkId) {
        service.unlink(linkId);
        return R.ok();
    }

    @GetMapping("/by-part/{partId}")
    public R<List<LinkVO>> byPart(@PathVariable Long partId) {
        return R.ok(service.linksOfPart(partId));
    }

    /**
     * 一份文档批量关联多个物料。
     *
     * <p>★ 结果里的 {@code skipped} 必须显示给用户：一次勾 40 个、其中 3 个已经关联过，
     * 只回一句"已保存"会让人以为 40 条都生效了。
     */
    @PostMapping("/{id}/links/batch")
    public R<BatchLinkResult> linkBatch(@PathVariable Long id, @RequestBody JsonNode b) {
        List<Long> partIds = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get("partIds");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                partIds.add(n.asLong());
            }
        }
        return R.ok(service.linkParts(id, partIds, text(b, "linkType")));
    }

    /** 批量解除。单条失败（已被别人解除）不回滚整批，返回实际解除条数 */
    @PostMapping("/links/unlink-batch")
    public R<Integer> unlinkBatch(@RequestBody JsonNode b) {
        List<Long> ids = new ArrayList<>();
        JsonNode arr = b == null ? null : b.get("linkIds");
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                ids.add(n.asLong());
            }
        }
        return R.ok(service.unlinkMany(ids));
    }

    /** 文档间的引用关系（双向）：本图引用了谁 / 谁引用了本图 */
    @GetMapping("/{id}/refs")
    public R<DocRefsVO> refs(@PathVariable Long id) {
        return R.ok(service.refsOfDoc(id));
    }

    @PostMapping("/{id}/refs")
    public R<RefLinkVO> addRef(@PathVariable Long id, @RequestBody JsonNode b) {
        return R.ok(service.addRef(id, new AddRefCmd(id(b, "referencesDocId"), id(b, "referencesRevisionId"),
                text(b, "referenceType"), text(b, "asStoredName"))));
    }

    @DeleteMapping("/refs/{refId}")
    public R<Void> removeRef(@PathVariable Long refId) {
        service.removeRef(refId);
        return R.ok();
    }

    @GetMapping("/folders")
    public R<List<FolderVO>> folders() {
        return R.ok(service.folders());
    }

    @PostMapping("/folders")
    public R<FolderVO> createFolder(@RequestBody JsonNode b) {
        return R.ok(service.createFolder(text(b, "name"), id(b, "parentId")));
    }

    /**
     * 目录改名。★ 系统目录（folderType=SYSTEM）会被拒 —— 它是规则识别的落点。
     */
    @PutMapping("/folders/{folderId}")
    public R<FolderVO> renameFolder(@PathVariable Long folderId, @RequestBody JsonNode b) {
        return R.ok(service.renameFolder(folderId, text(b, "name")));
    }

    /**
     * 移动目录（整棵子树跟着走）。
     *
     * <p>★ <b>前端不要自己实现"不能移到自己子孙下"的判断</b>就以为万事大吉：
     * 后端这里是<b>实时沿 parent 链防环</b>，因为读侧（目录树递归展开）一旦遇到环
     * 就是无限递归到栈溢出 —— 那种故障表现出来只是一个 500，看不出是目录移成了圈。
     * 前端的判断是体验，后端的判断是安全，两者都要有。
     */
    @PostMapping("/folders/{folderId}/move")
    public R<FolderVO> moveFolder(@PathVariable Long folderId, @RequestBody JsonNode b) {
        return R.ok(service.moveFolder(folderId, id(b, "parentId")));
    }

    /** 删除目录。有文档或有子目录时拒绝 —— 不做级联删文档 */
    @DeleteMapping("/folders/{folderId}")
    public R<Void> deleteFolder(@PathVariable Long folderId) {
        service.deleteFolder(folderId);
        return R.ok();
    }

    @PostMapping("/recognize")
    public R<RecognizeVO> recognize(@RequestBody JsonNode b) {
        return R.ok(service.recognize(id(b, "fileId")));
    }

    // ------------------------------------------------------------------
    // 在线预览（P1.5）
    // ------------------------------------------------------------------

    /**
     * 预览前置判断。**先问再做**：能不能预览、要不要转格式、要加什么水印。
     *
     * <p>★ 与 {@code GET /{docId}/preview} 分成两个请求，是因为浏览器那些
     * 预览容器（iframe / object / pdf.js）拿不到响应体的业务信息 ——
     * 它们要么渲染成功、要么显示一块空白。没有这个 info 接口，
     * "在转码中""没有转换器""密级不够"这三种情况在界面上长得一模一样。
     */
    @GetMapping("/{docId}/preview-info")
    public R<DocPreviewVO> previewInfo(@PathVariable Long docId) {
        return R.ok(previewService.info(docId));
    }

    /**
     * 预览内容。**PDF 且需要水印时返回的是叠加后的新字节**，库里的原件不动 ——
     * 见 {@link DocPreviewServiceImpl} 关于"同一份文档不能有两种内容"的说明。
     *
     * <p>返回 {@code byte[]} 而不是流式：预览对象是预览产物（受控分发的文件通常几 MB 量级），
     * 且水印渲染必须拿到完整字节才能做。真正的大文件下载仍走 /api/files/{id} 的流式通道。
     */
    @GetMapping("/{docId}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable Long docId) {
        byte[] body = previewService.content(docId);
        DocPreviewVO vo = previewService.info(docId);
        MediaType mediaType = "PDF".equalsIgnoreCase(vo.format())
                ? MediaType.APPLICATION_PDF
                : switch (vo.format() == null ? "" : vo.format().toLowerCase()) {
                    case "png" -> MediaType.IMAGE_PNG;
                    case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
                    case "gif" -> MediaType.IMAGE_GIF;
                    case "svg" -> MediaType.valueOf("image/svg+xml");
                    case "webp" -> MediaType.valueOf("image/webp");
                    // 三维：给明确的 MIME，前端按 format 选 loader，不靠这个头；
                    // 但走代理/网关时，octet-stream 会被当成下载而不是渲染
                    case "glb" -> MediaType.valueOf("model/gltf-binary");
                    case "gltf" -> MediaType.valueOf("model/gltf+json");
                    case "stl" -> MediaType.valueOf("model/stl");
                    case "obj" -> MediaType.valueOf("model/obj");
                    default -> MediaType.APPLICATION_OCTET_STREAM;
                };
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"preview\"")
                .contentType(mediaType)
                .body(body);
    }

    private static String text(JsonNode b, String f) {
        JsonNode v = b == null ? null : b.get(f);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static Long id(JsonNode b, String f) {
        String s = text(b, f);
        return s == null || s.isBlank() ? null : Long.valueOf(s.trim());
    }
}
