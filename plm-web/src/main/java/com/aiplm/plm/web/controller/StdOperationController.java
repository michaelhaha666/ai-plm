package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.core.service.StdOperationService;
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
 * 标准工序库（{@code /api/md/std-operations}）。
 *
 * <p><b>为什么挂在 {@code /api/md/} 下</b>：它是主数据（模板），不是工艺文件的一部分；
 * 挂到 {@code /api/process/} 下会让"主数据"与"受控文件"的边界糊掉 ——
 * 路线要过状态闸门（INWORK 才能改），模板随时可改，两者生命周期不同。
 */
@RestController
@RequestMapping("/api/md/std-operations")
public class StdOperationController {

    private final StdOperationService service;

    public StdOperationController(StdOperationService service) {
        this.service = service;
    }

    /** 分页清单 */
    @GetMapping
    public R<PageResult<StdOperationService.StdOpVO>> page(@RequestParam(defaultValue = "1") long current,
                                                           @RequestParam(defaultValue = "20") long size,
                                                           @RequestParam(required = false) String keyword,
                                                           @RequestParam(required = false) String opType) {
        return R.ok(service.page(current, size, keyword, opType));
    }

    /** 不分页清单（"从标准工序库插入"下拉用） */
    @GetMapping("/all")
    public R<List<StdOperationService.StdOpVO>> all(@RequestParam(required = false) String keyword,
                                                    @RequestParam(required = false) String opType) {
        return R.ok(service.list(keyword, opType));
    }

    /** 新建 */
    @PostMapping
    public R<Long> create(@RequestBody StdOperationService.StdOpCmd cmd) {
        return R.ok(service.create(cmd));
    }

    /** 更新（编码不可改） */
    @PutMapping("/{id}")
    public R<Void> update(@PathVariable Long id, @RequestBody StdOperationService.StdOpCmd cmd) {
        service.update(id, cmd);
        return R.ok();
    }

    /** 删除（拷贝语义 ⇒ 无引用，直接软删） */
    @DeleteMapping("/{id}")
    public R<Void> remove(@PathVariable Long id) {
        service.remove(id);
        return R.ok();
    }
}
