package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.DocSecurityVO;
import com.aiplm.plm.core.dto.SecurityLevelVO;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.DocSecurityService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 文档密级（P1.5）。
 *
 * <p>★ 读写鉴权**不对称**，这是刻意的：
 * <ul>
 *   <li>{@code GET /levels}（密级清单）<b>不鉴权</b> —— 它是下拉框的数据源，
 *       给它加 ACL 等于每个能新建文档的人都得先被授权"读密级"，
 *       而这件事本来就没有信息价值（密级的存在不是秘密，文档的内容才是）。</li>
 *   <li>{@code GET /docs/{id}}（某个文档的密级）<b>要 DOC/READ</b> ——
 *       泄露的不是内容而是"这家公司有份叫 XX 的机密文档"，仍然属于敏感信息。</li>
 *   <li>{@code PUT}（改密级）<b>要 DOC/UPDATE</b>，且**降密必须填理由**（服务层拦）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/security")
@RequiredArgsConstructor
public class DocSecurityController {

    private final DocSecurityService securityService;
    private final AclService aclService;

    /** 密级字典。按 rank 升序返回，便于前端直接当有序选项用。 */
    @GetMapping("/levels")
    public R<List<SecurityLevelVO>> levels() {
        return R.ok(securityService.levels());
    }

    /** 我的密级上限。界面上用它解释"为什么这份文档打不开"。 */
    @GetMapping("/me")
    public R<SecurityLevelVO> me() {
        return R.ok(securityService.myClearance());
    }

    /** 某文档的密级判定结果（含来源 —— 让人看见这个密级是哪来的）。 */
    @GetMapping("/docs/{docId}")
    public R<DocSecurityVO> get(@PathVariable Long docId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.READ);
        return R.ok(securityService.get(docId));
    }

    /**
     * 设置文档密级。
     *
     * @param reason 降密必填 —— 服务层会拦，这里只是把参数传过去。
     *               不在这里做校验，是为了让"改密级"这条规则只有一个地方说了算。
     */
    @PutMapping("/docs/{docId}")
    public R<DocSecurityVO> setLevel(@PathVariable Long docId,
                                     @RequestParam String level,
                                     @RequestParam(required = false) String reason) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        return R.ok(securityService.setLevel(docId, level, reason));
    }

    /**
     * 在一次变更里降低文档密级。
     *
     * <p>单独的入口而不是给 {@code setLevel} 加一个可选参数，是刻意的：
     * 一条"看起来都能改密级"的接口里，降密要求额外条件，
     * 条件就容易被当成可选的（传了就严一点、不传就松一点）。
     * 分成两个入口，"什么情况下该调哪个"在签名上就看得出来。
     */
    @PostMapping("/docs/{docId}/downgrade")
    public R<DocSecurityVO> downgrade(@PathVariable Long docId,
                                      @RequestParam String level,
                                      @RequestParam String changeNo) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.DOC, PermBits.UPDATE);
        return R.ok(securityService.downgrade(docId, level, changeNo));
    }
}
