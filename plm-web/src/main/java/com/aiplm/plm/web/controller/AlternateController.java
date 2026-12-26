package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.AlternateVO;
import com.aiplm.plm.core.dto.SaveAlternateCmd;
import com.aiplm.plm.core.service.PartAlternateService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 替代料管理（管理面）。
 *
 * <p>与 {@code /api/bom/**} 下那组"这一行还能用什么"（使用面）的分工见
 * {@link PartAlternateService} 的类注释 —— 写入口只有一个，这里只是换个组织方式
 * （按物料、带方向与当量）。
 */
@RestController
@RequestMapping("/api/alternates")
public class AlternateController {

    private final PartAlternateService service;
    private final AclService aclService;

    public AlternateController(PartAlternateService service, AclService aclService) {
        this.service = service;
        this.aclService = aclService;
    }

    /**
     * Permission gate for this controller. It sits here rather than in the services because jobs and
     * other services reuse the same read methods without a signed-in user.
     */
    private void requireRead() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.READ);
    }

    /** 某物料的全部替代关系（全局 + 成组，含已停用的） */
    @GetMapping("/parts/{partId}")
    public R<List<AlternateVO>> list(@PathVariable Long partId) {
        requireRead();
        return R.ok(service.list(partId));
    }

    /**
     * 当前可用的替代（已启用 + 方向正确）。
     *
     * <p>与 {@code list} 的差别正是"能不能用"这件事由服务端判定：
     * 单向替代反着用会把已停产的旧料领回产线，这个判断不能交给前端。
     */
    @GetMapping("/parts/{partId}/candidates")
    public R<List<AlternateVO>> candidates(@PathVariable Long partId) {
        requireRead();
        return R.ok(service.candidates(partId));
    }

    @PostMapping
    public R<AlternateVO> save(@Valid @RequestBody SaveAlternateCmd cmd) {
        return R.ok(service.save(cmd));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return R.ok(null);
    }

    /** 启用/停用。停用保留关系与当量 —— "这批货用完前先别用新料"是常态 */
    @PostMapping("/{id}/enabled")
    public R<AlternateVO> setEnabled(@PathVariable Long id, @RequestParam boolean enabled) {
        return R.ok(service.setEnabled(id, enabled));
    }
}
