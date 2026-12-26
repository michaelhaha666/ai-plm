package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.PolicyVO;
import com.aiplm.plm.core.dto.SavePolicyCmd;
import com.aiplm.plm.core.service.AccessPolicyService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import java.util.List;

/**
 * 访问策略（P1.5）：密级 / 发放 / 打印 / 水印 / 下载，五类共用一张表。
 *
 * <p>★ 补这套端点之前，{@code AccessPolicyService} 一直是"逻辑在、入口没有"的状态：
 * 引擎、求值、能力联动全写好了，但没有任何 HTTP 入口 ——
 * 也就是"策略是数据"这句话只在代码里成立，运维改不动。
 *
 * <p>★★ {@code POST /evaluate} 是这套接口里<b>最重要的一个</b>，前端务必把它做成
 * "命中测试"按钮而不是只在内部偷偷调用。
 *
 * <p>理由：策略一旦配了多条，"哪条生效"就成了猜谜 —— 优先级小的先、命中即停，
 * 运维改了一条却看不到生效，因为被另一条更高优先级的盖住了。
 * 而这种故障的表现是"我明明配了水印，怎么没打"，
 * 排查路径会一路指向水印插件，而不是指向"另一条策略把它盖了"。
 * 能当场求值一次，就把这个猜谜变成"看得见的答案"。
 *
 * <p>★ 求值<b>不产生副作用</b>（不打水印、不改状态）。
 * 求值接口与执行动作分开，是因为"如果我发布这个文档会加水印吗"这种预览是刚需，
 * 而每次预览都真的执行一遍动作是不能接受的。
 */
@RestController
@RequestMapping("/api/policies")
public class AccessPolicyController {

    private final AccessPolicyService policyService;
    private final AclService aclService;

    public AccessPolicyController(AccessPolicyService policyService, AclService aclService) {
        this.policyService = policyService;
        this.aclService = aclService;
    }

    /** 全部策略。{@code type} 为空返回全部（SECURITY / DISTRIBUTION / PRINT / WATERMARK / DOWNLOAD） */
    @GetMapping
    public R<List<PolicyVO>> list(@RequestParam(value = "type", required = false) String type) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        return R.ok(policyService.list(type));
    }

    @GetMapping("/{id}")
    public R<PolicyVO> detail(@PathVariable Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        return R.ok(policyService.get(id));
    }

    /**
     * ★ {@code @Valid} 不能省：{@code SavePolicyCmd} 上的 {@code @Pattern}
     * 限制了 policyType 的取值域。没有它，写错的类型会<b>静默入库</b> ——
     * 而一条类型拼错的策略在任何按类型过滤的查询里都查不到，
     * 表现是"我配了策略，但求值从来不命中它"，排查方向一路指向条件写错。
     */
    @PostMapping
    public R<PolicyVO> create(@Valid @RequestBody SavePolicyCmd cmd) {
        return R.ok(policyService.save(cmd));
    }

    @PutMapping("/{id}")
    public R<PolicyVO> update(@PathVariable Long id, @Valid @RequestBody SavePolicyCmd cmd) {
        return R.ok(policyService.update(id, cmd));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        policyService.delete(id);
        return R.ok();
    }

    /** 启停。★ 停用不等于删除 —— 配置要留着，开关只是让它这会儿不生效 */
    @PostMapping("/{id}/enabled")
    public R<PolicyVO> setEnabled(@PathVariable Long id, @RequestParam("value") boolean value) {
        return R.ok(policyService.setEnabled(id, value));
    }

    /**
     * 命中测试：给一个上下文，回"命中了哪些策略、合成出的动作是什么、能力是否开着"。
     *
     * <p>★ 返回值里 {@code enabledPolicyCount} 与 {@code hits} 是<b>两个数</b>：
     * 前者是"配置还在（有几条）"，后者是"这次真的用上了（哪几条）"。
     * 只回一个空列表，用户会以为策略被删了 —— 而实际上只是能力开关关着。
     */
    @PostMapping("/evaluate")
    public R<PolicyDecisionVO> evaluate(@RequestBody PolicyEvalCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        return R.ok(policyService.evaluate(cmd));
    }
}
