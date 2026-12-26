package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.ExtStateVO;
import com.aiplm.plm.core.dto.ObjectRefVO;
import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.PolicyVO;
import com.aiplm.plm.core.dto.RefDomainVO;
import com.aiplm.plm.core.dto.SaveExtStateCmd;
import com.aiplm.plm.core.dto.SaveObjectRefCmd;
import com.aiplm.plm.core.dto.SavePolicyCmd;
import com.aiplm.plm.core.dto.SaveRefDomainCmd;
import com.aiplm.plm.core.service.AccessPolicyService;
import com.aiplm.plm.core.service.ExtStateService;
import com.aiplm.plm.core.service.ObjectRefService;
import jakarta.validation.Valid;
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
 * 引用位 / 外部状态投影 / 受控策略（P1.5 验收 1、2、4、5 的管理面）。
 *
 * <p>"给某 BOM 行挂工艺路线引用、重复挂被拒"（验收 4）走
 * {@code POST /api/refs/objects}；"设计中(PLM) 与采购停用(ERP) 并存"（验收 5）走
 * {@code PUT /api/refs/ext-states}。
 */
@RestController
@RequestMapping("/api/refs")
public class RefController {

    private final ObjectRefService objectRefService;
    private final ExtStateService extStateService;
    private final AccessPolicyService policyService;

    public RefController(ObjectRefService objectRefService,
                         ExtStateService extStateService,
                         AccessPolicyService policyService) {
        this.objectRefService = objectRefService;
        this.extStateService = extStateService;
        this.policyService = policyService;
    }

    @org.springframework.beans.factory.annotation.Autowired
    private com.aiplm.plm.core.service.RefInspectionService inspectionService;

    @org.springframework.beans.factory.annotation.Autowired
    private com.aiplm.plm.core.service.AclService aclService;

    // ---------------- 引用巡检（UC-EXT-03 AC-8） ----------------

    /** 立即巡检（定时任务同一逻辑）：源系统已删的引用置 STALE，恢复的改回 SYNCED */
    @PostMapping("/inspect")
    public R<List<com.aiplm.plm.core.service.RefInspectionService.DomainResultVO>> inspect() {
        aclService.requireDomainPerm(com.aiplm.plm.common.constant.UserContext.get(),
                com.aiplm.plm.core.security.AclTargets.MD, com.aiplm.plm.common.constant.PermBits.UPDATE);
        return R.ok(inspectionService.inspectAll());
    }

    @GetMapping("/objects/stale")
    public R<List<com.aiplm.plm.core.service.RefInspectionService.StaleRefVO>> stale() {
        return R.ok(inspectionService.stale());
    }

    // ---------------- 引用域与引用位 ----------------

    @GetMapping("/domains")
    public R<List<RefDomainVO>> domains(@RequestParam(defaultValue = "false") boolean onlyAvailable) {
        return R.ok(objectRefService.listDomains(onlyAvailable));
    }

    /**
     * 登记外部域 —— "接一个新系统不用改代码"这句话的落点。
     *
     * <p>The write permission (MD / UPDATE) is enforced in {@link ObjectRefService#saveDomain}:
     * a domain decides what every object may link to, so it is master-data configuration.
     */
    @PostMapping("/domains")
    public R<RefDomainVO> saveDomain(@Valid @RequestBody SaveRefDomainCmd cmd) {
        return R.ok(objectRefService.saveDomain(cmd));
    }

    @PostMapping("/domains/{id}/enabled")
    public R<RefDomainVO> setDomainEnabled(@PathVariable Long id,
                                           @RequestParam boolean enabled) {
        return R.ok(objectRefService.setDomainEnabled(id, enabled));
    }

    @DeleteMapping("/domains/{id}")
    public R<Void> deleteDomain(@PathVariable Long id) {
        objectRefService.deleteDomain(id);
        return R.ok();
    }

    /** 某对象挂着的全部外部引用（如 BOM 行挂的工艺路线） */
    @GetMapping("/objects")
    public R<List<ObjectRefVO>> listByOwner(@RequestParam String ownerType,
                                            @RequestParam Long ownerId) {
        return R.ok(objectRefService.listByOwner(ownerType, ownerId));
    }

    /** 反向：这条外部编码被我们哪些对象引用了 */
    @GetMapping("/objects/where-used")
    public R<List<ObjectRefVO>> whereUsed(@RequestParam String domainCode,
                                          @RequestParam String refCode) {
        return R.ok(objectRefService.whereUsed(domainCode, refCode));
    }

    @PostMapping("/objects")
    public R<ObjectRefVO> save(@Valid @RequestBody SaveObjectRefCmd cmd) {
        return R.ok(objectRefService.save(cmd));
    }

    @PutMapping("/objects/{id}")
    public R<ObjectRefVO> update(@PathVariable Long id, @Valid @RequestBody SaveObjectRefCmd cmd) {
        return R.ok(objectRefService.update(id, cmd));
    }

    @DeleteMapping("/objects/{id}")
    public R<Void> delete(@PathVariable Long id) {
        objectRefService.delete(id);
        return R.ok(null);
    }

    // ---------------- 外部状态投影 ----------------

    /** upsert 语义：同一 (owner, domain) 只有一行，重复投影是覆盖不是新增 */
    @PostMapping("/ext-states")
    public R<ExtStateVO> upsert(@Valid @RequestBody SaveExtStateCmd cmd) {
        return R.ok(extStateService.upsert(cmd));
    }

    @GetMapping("/ext-states")
    public R<List<ExtStateVO>> extStates(@RequestParam String ownerType,
                                         @RequestParam Long ownerId) {
        return R.ok(extStateService.listByOwner(ownerType, ownerId));
    }

    @DeleteMapping("/ext-states/{id}")
    public R<Void> deleteExtState(@PathVariable Long id) {
        extStateService.deleteById(id);
        return R.ok(null);
    }

    // ---------------- 受控策略 ----------------

    @GetMapping("/policies")
    public R<List<PolicyVO>> policies(@RequestParam(required = false) String policyType) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.SYS, PermBits.READ);
        return R.ok(policyService.list(policyType));
    }

    @PostMapping("/policies")
    public R<PolicyVO> savePolicy(@Valid @RequestBody SavePolicyCmd cmd) {
        return R.ok(policyService.save(cmd));
    }

    @PutMapping("/policies/{id}")
    public R<PolicyVO> updatePolicy(@PathVariable Long id, @Valid @RequestBody SavePolicyCmd cmd) {
        return R.ok(policyService.update(id, cmd));
    }

    @PostMapping("/policies/{id}/enabled")
    public R<PolicyVO> setPolicyEnabled(@PathVariable Long id, @RequestParam boolean enabled) {
        return R.ok(policyService.setEnabled(id, enabled));
    }

    @DeleteMapping("/policies/{id}")
    public R<Void> deletePolicy(@PathVariable Long id) {
        policyService.delete(id);
        return R.ok(null);
    }

    /**
     * 策略求值（验收 1/2 的实际考题）：
     * 关掉能力后这里返回"命中 0 条 + 能力未启用"而不是异常
     */
    @PostMapping("/policies/evaluate")
    public R<PolicyDecisionVO> evaluate(@Valid @RequestBody PolicyEvalCmd cmd) {
        return R.ok(policyService.evaluate(cmd));
    }
}
