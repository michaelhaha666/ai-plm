package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.DistributionVO;
import com.aiplm.plm.core.dto.DistTargetVO;
import com.aiplm.plm.core.dto.SaveDistributionCmd;
import com.aiplm.plm.core.service.DocDistributionService;
import jakarta.validation.Valid;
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
 * 受控发放。
 *
 * <p>签收是<b>本人</b>的动作，不走 DOC/UPDATE ——
 * 一个车间工人拿到图纸要能签收，但他不该有"改文档"的权限。
 * 是不是他的副本由服务端判定（见 {@code DocDistributionServiceImpl#isMyTarget}），
 * 不是靠前端不显示那个按钮。
 */
@RestController
@RequestMapping("/api/distributions")
public class DistributionController {

    private final DocDistributionService service;
    private final AclService aclService;

    public DistributionController(DocDistributionService service, AclService aclService) {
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
    public R<DistributionVO> create(@Valid @RequestBody SaveDistributionCmd cmd) {
        return R.ok(service.create(cmd));
    }

    /** 发放：DRAFT → ISSUED，副本 PENDING → DELIVERED */
    @PostMapping("/{id}/issue")
    public R<DistributionVO> issue(@PathVariable Long id) {
        return R.ok(service.issue(id));
    }

    @PostMapping("/{id}/close")
    public R<DistributionVO> close(@PathVariable Long id) {
        return R.ok(service.close(id));
    }

    @PostMapping("/{id}/cancel")
    public R<DistributionVO> cancel(@PathVariable Long id) {
        return R.ok(service.cancel(id));
    }

    /** 签收一份副本 */
    @PostMapping("/targets/{targetId}/ack")
    public R<DistTargetVO> ack(@PathVariable Long targetId) {
        return R.ok(service.ack(targetId));
    }

    /** 回收一份副本。reason 必填 —— 没理由的回收在台账上无法解释 */
    @PostMapping("/targets/{targetId}/recall")
    // reason 故意设为**非必填**：让它落到服务层的领域校验（40016）而不是 Spring 的参数校验。
    // 后者给的是 10001「参数不合法」，用户看不出"到底缺什么、为什么重要"。
    public R<DistTargetVO> recall(@PathVariable Long targetId,
                                  @RequestParam(required = false) String reason) {
        return R.ok(service.recall(targetId, reason));
    }

    @GetMapping("/{id}")
    public R<DistributionVO> get(@PathVariable Long id) {
        requireDoc(PermBits.READ);
        return R.ok(service.get(id));
    }

    @GetMapping
    public R<List<DistributionVO>> list(@RequestParam(required = false) String state,
                                        @RequestParam(required = false) Long docRevisionId,
                                        @RequestParam(required = false) Long changeId) {
        requireDoc(PermBits.READ);
        return R.ok(service.list(state, docRevisionId, changeId));
    }

    /** 当前用户待签收的副本 */
    @GetMapping("/my-pending")
    public R<List<DistTargetVO>> myPending() {
        return R.ok(service.myPending());
    }

    /**
     * 未签收清单（UC-DOC-05 AC-5 的后半句："可导出未签收清单"）。
     *
     * <p>给的是结构化数据而不是 CSV：催签这件事一半在系统里（点一下就签收），
     * 一半在系统外（发邮件、打印出来贴在车间）。把导出格式定死在 CSV，
     * 那些"贴出去"的用法就都得靠人再抄一遍。
     */
    @GetMapping("/{id}/unacked")
    public R<List<DistTargetVO>> unacked(@PathVariable Long id) {
        requireDoc(PermBits.READ);
        return R.ok(service.unacked(id));
    }

    /**
     * 策略驱动的自动发放（发布触发 / 变更关闭触发）。
     *
     * <p>没命中策略时返回 {@code data=null} —— "没配策略"与"配了但一个对象都没发出去"
     * 是两件事，不能都用空列表表示。
     */
    @PostMapping("/auto")
    public R<DistributionVO> auto(@RequestParam Long docRevisionId,
                                  @RequestParam(required = false) Long changeId) {
        requireDoc(PermBits.UPDATE);
        return R.ok(service.autoDistribute(docRevisionId, changeId));
    }
}
