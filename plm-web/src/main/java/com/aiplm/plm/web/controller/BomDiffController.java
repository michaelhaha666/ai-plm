package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.BomDiffVO;
import com.aiplm.plm.core.dto.ExecuteSubstitutionCmd;
import com.aiplm.plm.core.dto.SaveSubstituteCmd;
import com.aiplm.plm.core.dto.SubstituteExecResultVO;
import com.aiplm.plm.core.dto.SubstituteVO;
import com.aiplm.plm.core.service.BomDiffService;
import com.aiplm.plm.core.service.BomSubstituteService;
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
 * BOM 差异对比（P2 验收 6）与替代料。
 *
 * <p>对比是**读侧能力不落表**（设计决策 10）：bom_diff 只做
 * 两个已发布基线之间的缓存，不缓存就现算。
 */
@RestController
@RequestMapping("/api/bom")
public class BomDiffController {

    private final BomDiffService diffService;
    private final BomSubstituteService substituteService;
    private final AclService aclService;

    public BomDiffController(BomDiffService diffService, BomSubstituteService substituteService,
                             AclService aclService) {
        this.diffService = diffService;
        this.substituteService = substituteService;
        this.aclService = aclService;
    }

    /**
     * Permission gate for this controller. It sits here rather than in the services because jobs and
     * other services reuse the same read methods without a signed-in user.
     */
    private void requireBom(long perm) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, perm);
    }

    /**
     * 两个结构头对比（matchKey 可选 LINE_NO / PART，默认双基准都给）。
     *
     * <p>结果恒为实时计算。这里曾经有一个 {@code refreshCache} 参数、
     * 落到 bom_diff 表的预计算缓存；已移除 —— 理由见 BomDiffServiceImpl 的类注释。
     * 参数没有保留成"传了也无效"的形式：留着一个什么都不做的开关，
     * 迟早有人以为它能加速而去依赖它。
     */
    @GetMapping("/diff")
    public R<BomDiffVO> diffStructures(@RequestParam Long fromStructureId,
                                       @RequestParam Long toStructureId) {
        requireBom(PermBits.READ);
        return R.ok(diffService.diffStructures(fromStructureId, toStructureId));
    }

    /** 同一物料两个大版本对比（B 版 vs A 版） */
    @GetMapping("/parts/{partId}/diff")
    public R<BomDiffVO> diffRevisions(@PathVariable Long partId,
                                      @RequestParam String fromRevision,
                                      @RequestParam String toRevision,
                                      @RequestParam(defaultValue = "DESIGN") String viewCode) {
        requireBom(PermBits.READ);
        return R.ok(diffService.diffRevisions(partId, fromRevision, toRevision, viewCode));
    }

    // ---------------- 替代料（三种合一） ----------------

    @PostMapping("/substitutes")
    public R<SubstituteVO> saveSubstitute(@Valid @RequestBody SaveSubstituteCmd cmd) {
        return R.ok(substituteService.save(cmd));
    }

    /** 某行的候选替代（行级 + 该子件的全局替代 + 所在成组） */
    @GetMapping("/lines/{lineId}/substitute-candidates")
    public R<List<SubstituteVO>> candidates(@PathVariable Long lineId) {
        requireBom(PermBits.READ);
        return R.ok(substituteService.candidatesForLine(lineId));
    }

    @GetMapping("/lines/{lineId}/substitutes")
    public R<List<SubstituteVO>> lineSubstitutes(@PathVariable Long lineId) {
        requireBom(PermBits.READ);
        return R.ok(substituteService.listByLine(lineId));
    }

    @GetMapping("/revisions/{revisionId}/substitute-groups")
    public R<List<SubstituteVO>> groups(@PathVariable Long revisionId) {
        requireBom(PermBits.READ);
        return R.ok(substituteService.listGroups(revisionId));
    }

    @GetMapping("/parts/{partId}/substitutes")
    public R<List<SubstituteVO>> globalSubstitutes(@PathVariable Long partId) {
        requireBom(PermBits.READ);
        return R.ok(substituteService.listGlobal(partId));
    }

    @DeleteMapping("/substitutes/{kind}/{id}")
    public R<Void> deleteSubstitute(@PathVariable String kind, @PathVariable Long id) {
        substituteService.delete(kind, id);
        return R.ok(null);
    }

    /**
     * 执行成组替代（UC-BOM-05 AC-3：要换就整组一起换）。
     *
     * <p>此前成组替代只能登记不能执行 —— {@code assertAtomicComplete} 没有任何调用方，
     * 所以「只换一部分要拒绝」这条 PRD 要求在真实操作路径上从来没有生效的机会。
     *
     * <p>整个执行在一个事务里：任何一行失败（替代件未发布 / 成环 / 当量非法），
     * 前面已改掉的行一并回退 —— 换一半的模块在车间装不出来，而系统里看不出这半次。
     */
    @PostMapping("/substitutes/execute")
    public R<SubstituteExecResultVO> executeGroup(@RequestBody ExecuteSubstitutionCmd cmd) {
        return R.ok(substituteService.execute(cmd));
    }

    /**
     * 启用 / 停用一条替代配置（LINE / GLOBAL）。
     *
     * <p>停用与删除分开：替代关系常是"这批货用完前先别用新料"，过一阵还要再开。
     * 删掉会连当量一起丢，而当量是要核算的，不是随手填的。
     */
    @PostMapping("/substitutes/{kind}/{id}/enabled")
    public R<SubstituteVO> setSubstituteEnabled(@PathVariable String kind,
                                                @PathVariable Long id,
                                                @RequestParam boolean enabled) {
        return R.ok(substituteService.setEnabled(kind, id, enabled));
    }
}
