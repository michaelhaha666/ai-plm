package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.PartUsageStatVO;
import com.aiplm.plm.core.dto.RebuildUsageCmd;
import com.aiplm.plm.core.dto.UsageRebuildResultVO;
import com.aiplm.plm.core.service.PartUsageStatService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 物料使用统计与通用件识别。
 *
 * <p>★ 查询一定要带上 {@code stale} 与 {@code generalReason} ——
 * 统计必然滞后于 BOM 的改动，只报数字不报"还算不算数"，
 * 用户会把过期的统计当成事实去决定"这个件能不能停用"。
 */
@RestController
@RequestMapping("/api/usage-stats")
public class UsageStatController {

    private final PartUsageStatService service;
    private final AclService aclService;

    public UsageStatController(PartUsageStatService service, AclService aclService) {
        this.service = service;
        this.aclService = aclService;
    }

    @GetMapping("/parts/{partId}")
    public R<PartUsageStatVO> stat(@PathVariable Long partId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.READ);
        return R.ok(service.stat(partId));
    }

    /**
     * 排行。{@code onlyGeneral=true} 只给通用件，否则按跨机型数降序 ——
     * 后者才是"推行标准化先动哪些件"的排序依据。
     */
    @GetMapping("/top")
    public R<List<PartUsageStatVO>> top(@RequestParam(defaultValue = "20") int limit,
                                        @RequestParam(defaultValue = "false") boolean onlyGeneral) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.READ);
        return R.ok(service.top(limit, onlyGeneral));
    }

    /** 当前生效的通用件阈值（跨机型数下限） */
    @GetMapping("/threshold")
    public R<Integer> threshold() {
        return R.ok(service.threshold());
    }

    /**
     * 重建统计。整体重建、幂等。
     *
     * <p>不传 {@code generalPartMinModels} 时取能力开关 {@code MD_USAGE_STAT} 的配置；
     * 都没配才用兜底常量 —— 返回体里会说明阈值到底来自哪一层。
     */
    @PostMapping("/rebuild")
    public R<UsageRebuildResultVO> rebuild(@RequestBody(required = false) RebuildUsageCmd cmd) {
        return R.ok(service.rebuild(cmd));
    }
}
