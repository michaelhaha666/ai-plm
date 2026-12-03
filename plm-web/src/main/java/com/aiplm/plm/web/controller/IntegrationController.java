package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.IntegrationService;
import com.aiplm.plm.core.service.IntegrationService.LogQuery;
import com.aiplm.plm.core.service.IntegrationService.LogVO;
import com.aiplm.plm.core.service.IntegrationService.ProjectionVO;
import com.aiplm.plm.core.service.IntegrationService.PullResultVO;
import com.aiplm.plm.core.service.IntegrationService.ScanResultVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * ERP 集成（UC-INT-01 / UC-INT-02）：集成日志、重放、立即派发 / 扫描 / 回读、只读投影。
 *
 * <p>★ 投影只有 GET —— 成本和库存的主人是 ERP，PLM 侧没有修改入口（UC-INT-02 AC-1）。
 */
@RestController
@RequestMapping("/api/integration")
public class IntegrationController {

    private final IntegrationService integrationService;
    private final AclService aclService;

    public IntegrationController(IntegrationService integrationService, AclService aclService) {
        this.integrationService = integrationService;
        this.aclService = aclService;
    }

    @GetMapping("/logs")
    public R<PageResult<LogVO>> page(@RequestParam(defaultValue = "1") long current,
                                     @RequestParam(defaultValue = "20") long size,
                                     @RequestParam(required = false) String sysCode,
                                     @RequestParam(required = false) String direction,
                                     @RequestParam(required = false) String bizType,
                                     @RequestParam(required = false) String result,
                                     @RequestParam(required = false) String keyword) {
        return R.ok(integrationService.page(new LogQuery(current, size, sysCode, direction, bizType, result, keyword)));
    }

    @GetMapping("/logs/{id}")
    public R<LogVO> detail(@PathVariable Long id) {
        return R.ok(integrationService.detail(id));
    }

    /** 人工重放：同一行回到队列，不新增日志 */
    @PostMapping("/logs/{id}/replay")
    public R<LogVO> replay(@PathVariable Long id) {
        return R.ok(integrationService.replay(id));
    }

    /** 立即派发到期的队列项（不等轮询） */
    @PostMapping("/dispatch")
    public R<Map<String, Integer>> dispatch() {
        requireManage();
        return R.ok(Map.of("dispatched", integrationService.dispatchDue(200)));
    }

    /** 立即做一次发布态扫描（定时任务同一逻辑） */
    @PostMapping("/scan")
    public R<ScanResultVO> scan() {
        requireManage();
        return R.ok(integrationService.scanReleased());
    }

    /** 立即回读成本 / 库存 */
    @PostMapping("/pull")
    public R<List<PullResultVO>> pull() {
        requireManage();
        return R.ok(integrationService.pullAll());
    }

    @GetMapping("/projections")
    public R<PageResult<ProjectionVO>> projections(@RequestParam(defaultValue = "1") long current,
                                                   @RequestParam(defaultValue = "20") long size,
                                                   @RequestParam(required = false) String keyword) {
        return R.ok(integrationService.pageProjections(current, size, keyword));
    }

    @GetMapping("/projections/part/{partId}")
    public R<List<ProjectionVO>> projectionsOfPart(@PathVariable Long partId) {
        return R.ok(integrationService.projectionsOfPart(partId));
    }

    private void requireManage() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
    }
}
