package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.service.MdProdSiteService;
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
 * 站点 / 产线主数据（{@code /api/md/prod-sites}）—— 多站点 MBOM 变体的两个维度。
 *
 * <p><b>为什么挂在 {@code /api/md/} 下而不是 {@code /api/mbom/}</b>：
 * 站点与产线是<b>主数据</b>，不是 MBOM 的一部分。它们同时被 MBOM 变体
 * （{@code bom_structure.site_code/line_code}）与工艺路线
 * （{@code process_route.site_code}）引用，
 * 挂到任一方名下，另一方就变成了"引用别家模块的数据"，耦合方向就错了。
 *
 * <p>★ <b>删除是软删，而且被引用时拒绝</b>：系统不建物理外键（`docs/12`），
 *   一旦真删掉一个正在被引用的站点，引用方不会报错，只会静悄悄地少一截。
 *   所以"能不能删"由服务层回答，且界面要靠 {@code usageCount} <b>提前</b>显示出来。
 */
@RestController
@RequestMapping("/api/md/prod-sites")
public class MdProdSiteController {

    private final MdProdSiteService service;

    public MdProdSiteController(MdProdSiteService service) {
        this.service = service;
    }

    /** 树形清单（站点 → 其下产线），带被引用次数 */
    @GetMapping
    public R<List<MdProdSiteService.SiteNode>> tree(@RequestParam(defaultValue = "false") boolean onlyEnabled) {
        return R.ok(service.tree(onlyEnabled));
    }

    /** 新建 */
    @PostMapping
    public R<Long> create(@RequestBody MdProdSiteService.SiteCmd cmd) {
        return R.ok(service.create(cmd));
    }

    /** 更新（编码不可改） */
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @RequestBody MdProdSiteService.SiteCmd cmd) {
        service.update(id, cmd);
        return R.ok();
    }

    /** 停用 / 启用 */
    @PostMapping("/{id}/toggle")
    public R<Void> toggle(@PathVariable Long id, @RequestParam boolean enabled) {
        service.toggle(id, enabled);
        return R.ok();
    }

    /** 删除（被引用时拒绝） */
    @DeleteMapping("/{id}")
    public R<Void> remove(@PathVariable Long id) {
        service.remove(id);
        return R.ok();
    }
}
