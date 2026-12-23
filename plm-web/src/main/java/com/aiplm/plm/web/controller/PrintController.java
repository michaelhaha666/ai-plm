package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.PrintFileVO;
import com.aiplm.plm.core.dto.PrintRequestVO;
import com.aiplm.plm.core.dto.SavePrintCmd;
import com.aiplm.plm.core.service.DocPrintService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 打印管控。
 *
 * <p>★ <b>申请打印不需要"改文档"权限</b>：车间打印图纸是他的正常工作，
 * 若把它并进写权限，结果只有两条 —— 要么放开写权限（管控形同虚设），
 * 要么车间打不了图纸（工作做不下去）。
 * 所以这里管的是<b>份数与审批</b>，不是"能不能发起"。
 */
@RestController
@RequestMapping("/api/print-requests")
public class PrintController {

    private final DocPrintService service;
    private final AclService aclService;

    public PrintController(DocPrintService service, AclService aclService) {
        this.service = service;
        this.aclService = aclService;
    }

    /**
     * Permission gate for this controller. It sits here rather than in the services because jobs and
     * other services reuse the same read methods without a signed-in user.
     */
    private void requireDoc(long perm) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, perm);
    }

    @PostMapping
    public R<PrintRequestVO> apply(@Valid @RequestBody SavePrintCmd cmd) {
        return R.ok(service.apply(cmd));
    }

    @PostMapping("/{id}/approve")
    public R<PrintRequestVO> approve(@PathVariable Long id) {
        return R.ok(service.approve(id));
    }

    @PostMapping("/{id}/reject")
    public R<PrintRequestVO> reject(@PathVariable Long id) {
        return R.ok(service.reject(id));
    }

    /** 登记实际打印份数（累加，不是覆盖） */
    @PostMapping("/{id}/register")
    public R<PrintRequestVO> register(@PathVariable Long id, @RequestParam int copies) {
        return R.ok(service.register(id, copies));
    }

    @PostMapping("/{id}/cancel")
    public R<PrintRequestVO> cancel(@PathVariable Long id) {
        return R.ok(service.cancel(id));
    }

    /**
     * 生成打印件（UC-DOC-06 AC-4）：带水印的 PDF，落一份文件，返回 fileId 供下载。
     *
     * <p>此前"打印"只走到登记份数为止 —— {@code watermark_applied} 记的是一个
     * 从来没有发生过的动作。这里把那半步补上：审批过了才产得出件。
     */
    @PostMapping("/{id}/render")
    public R<PrintFileVO> render(@PathVariable Long id) {
        return R.ok(service.render(id));
    }

    /** 已生成过的打印件（不重新渲染）。没生成过返回 null。 */
    @GetMapping("/{id}/file")
    public R<PrintFileVO> file(@PathVariable Long id) {
        requireDoc(PermBits.READ);
        return R.ok(service.fileOf(id));
    }

    @GetMapping("/{id}")
    public R<PrintRequestVO> get(@PathVariable Long id) {
        requireDoc(PermBits.READ);
        return R.ok(service.get(id));
    }

    @GetMapping
    public R<List<PrintRequestVO>> list(@RequestParam(required = false) String state,
                                        @RequestParam(required = false) Long docRevisionId) {
        requireDoc(PermBits.READ);
        return R.ok(service.list(state, docRevisionId));
    }

    @GetMapping("/mine")
    public R<List<PrintRequestVO>> mine() {
        return R.ok(service.mine());
    }
}
