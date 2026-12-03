package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.CreateIbaCmd;
import com.aiplm.plm.core.dto.IbaDefVO;
import com.aiplm.plm.core.service.MdIbaService;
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
import java.util.Map;

/**
 * IBA 属性定义管理 —— 「客户自己加字段」的后台接口。
 *
 * <p>界面上的位置是"系统配置 → 属性定义"。加完属性还要
 * {@code POST /api/md/types/{typeId}/ibas} 挂到具体类型上，字段才会在表单里出现。
 */
@RestController
@RequestMapping("/api/md/ibas")
public class MdIbaController {

    private final MdIbaService ibaService;

    public MdIbaController(MdIbaService ibaService) {
        this.ibaService = ibaService;
    }

    /**
     * 属性列表。
     *
     * <p>{@code /api/md/ibas?searchableOnly=true} 是前端"按属性检索"下拉的数据源 ——
     * 只列能检索的属性，避免用户选到一个查不出结果的字段后以为是系统坏了。
     */
    @GetMapping
    public R<List<IbaDefVO>> list(@RequestParam(required = false) String keyword,
                                  @RequestParam(required = false) Boolean searchableOnly) {
        return R.ok(ibaService.list(keyword, searchableOnly));
    }

    @GetMapping("/{id}")
    public R<IbaDefVO> get(@PathVariable Long id) {
        return R.ok(ibaService.get(id));
    }

    @PostMapping
    public R<IbaDefVO> create(@Valid @RequestBody CreateIbaCmd cmd) {
        return R.ok(ibaService.create(cmd));
    }

    @PutMapping("/{id}")
    public R<IbaDefVO> update(@PathVariable Long id, @RequestBody CreateIbaCmd cmd) {
        return R.ok(ibaService.update(id, cmd));
    }

    /** 启停。停用后类型表单不再出现该字段，历史值仍可查可对比 */
    @PostMapping("/{id}/enabled")
    public R<Void> setEnabled(@PathVariable Long id, @RequestParam boolean value) {
        ibaService.setEnabled(id, value);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        ibaService.softDelete(id);
        return R.ok();
    }

    /**
     * 重算该属性全体已有值的检索投影。
     *
     * <p>把 {@code searchable} 由 0 改 1 时服务端会自动调用；
     * 这个端点留给"手工统一重算"的场景（调整过约束、或怀疑投影漂移时）。
     */
    @PostMapping("/{ibaCode}/reindex")
    public R<Map<String, Object>> reindex(@PathVariable String ibaCode) {
        int n = ibaService.reindex(ibaCode);
        return R.ok(Map.of("ibaCode", ibaCode, "reindexed", n));
    }
}
