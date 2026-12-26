package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.EffectivityQuery;
import com.aiplm.plm.core.dto.EffectivityVO;
import com.aiplm.plm.core.dto.SaveEffectivityCmd;
import com.aiplm.plm.core.service.EffectivityService;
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
 * 生效性（P2 验收 4）：四粒度 DATE / SERIAL / LOT / UNIT。
 *
 * <p>挂载目标是宽泛的 targetType+targetId（当前主要是 BOM 行），
 * 不单独做 /lines/{id}/effectivity 路由 —— 生效性迟早要挂到
 * 替代料、文档发放上，路由宽一点免得半年后加一堆转发端点。
 */
@RestController
@RequestMapping("/api/bom/effectivity")
public class BomEffectivityController {

    private final EffectivityService effectivityService;
    private final AclService aclService;

    public BomEffectivityController(EffectivityService effectivityService, AclService aclService) {
        this.effectivityService = effectivityService;
        this.aclService = aclService;
    }

    @PostMapping
    public R<EffectivityVO> save(@Valid @RequestBody SaveEffectivityCmd cmd) {
        return R.ok(effectivityService.save(cmd));
    }

    @PutMapping("/{effectivityId}")
    public R<EffectivityVO> update(@PathVariable Long effectivityId,
                                   @Valid @RequestBody SaveEffectivityCmd cmd) {
        return R.ok(effectivityService.update(effectivityId, cmd));
    }

    @GetMapping
    public R<List<EffectivityVO>> listByTarget(@RequestParam String targetType,
                                               @RequestParam Long targetId) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        return R.ok(effectivityService.listByTarget(targetType, targetId));
    }

    /** 解绑（保留生效性定义，供别处复用） */
    @DeleteMapping("/{effectivityId}/targets/{targetType}/{targetId}")
    public R<Void> unbind(@PathVariable Long effectivityId,
                          @PathVariable String targetType,
                          @PathVariable Long targetId) {
        effectivityService.unbind(targetType, targetId, effectivityId);
        return R.ok(null);
    }

    /**
     * 存量体检：UNIT 型缺配置项的有几条（**只读，不改任何数据**）。
     *
     * <p>写侧强制一开，这批历史行就成了"按今天的规则不合法"。它们该怎么处置
     * 只有客户说得清，所以这里只给清单与条数。
     */
    @GetMapping("/unit-audit")
    public R<EffectivityService.EffectivityAuditVO> unitAudit(
            @RequestParam(required = false, defaultValue = "20") int limit) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.BOM, PermBits.READ);
        return R.ok(effectivityService.unitAudit(limit));
    }

    /** 删除（真删，软删） */
    @DeleteMapping("/{effectivityId}")
    public R<Void> delete(@PathVariable Long effectivityId) {
        effectivityService.delete(effectivityId);
        return R.ok(null);
    }
}
