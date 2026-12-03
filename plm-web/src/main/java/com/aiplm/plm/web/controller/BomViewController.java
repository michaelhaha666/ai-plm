package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.TransformResultVO;
import com.aiplm.plm.core.dto.TransformViewCmd;
import com.aiplm.plm.core.dto.ViewTransitionVO;
import com.aiplm.plm.core.dto.ViewVO;
import com.aiplm.plm.core.service.BomViewService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * BOM 视图与视图转换（P2 验收 2）。
 *
 * <p>视图集合是**数据**（md_view），不是代码里的枚举 ——
 * 插一行"备件视图"立即出现在这里，正是 P1.5 验收 3 的考题。
 */
@RestController
@RequestMapping("/api/bom/views")
public class BomViewController {

    private final BomViewService viewService;

    public BomViewController(BomViewService viewService) {
        this.viewService = viewService;
    }

    /** 全部视图（含停用的，管理视角） */
    @GetMapping
    public R<List<ViewVO>> list() {
        return R.ok(viewService.listViews());
    }

    /** 当前用户可用视图（能力开关生效后的裁剪结果，给 BOM 编辑器的视图下拉） */
    @GetMapping("/available")
    public R<List<ViewVO>> available() {
        return R.ok(viewService.listAvailableViews());
    }

    @PostMapping("/{viewId}/enabled")
    public R<ViewVO> setEnabled(@PathVariable Long viewId, @RequestParam boolean enabled) {
        return R.ok(viewService.setViewEnabled(viewId, enabled));
    }

    /** 从某视图出发的转换规则（DESIGN→MANUFACTURE 的 copy_rules_json 就在这里） */
    @GetMapping("/transitions")
    public R<List<ViewTransitionVO>> transitions(@RequestParam(required = false) String fromViewCode) {
        return R.ok(viewService.listTransitions(fromViewCode));
    }

    /**
     * 视图转换。{@code dryRun=true} 只预览将被复制/排除的行数，不落库 ——
     * 500 行的 BOM 转坏了重建是小时级成本，预览是必须品不是装饰
     */
    @PostMapping("/transform")
    public R<TransformResultVO> transform(@Valid @RequestBody TransformViewCmd cmd) {
        return R.ok(viewService.transform(cmd));
    }
}
