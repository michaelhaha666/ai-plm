package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.StageVO;
import com.aiplm.plm.core.dto.UnitVO;
import com.aiplm.plm.core.service.MdRefService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 基础引用数据接口：单位 / 研发阶段。
 *
 * <p>为什么单开一个 {@code /api/md/refs} 而不是塞进 {@code /api/md/dicts}：
 * 字典是"一对多的码值"（一个 dict_type 下若干 code/label），
 * 而单位和阶段是<b>各自有独立属性</b>的实体（单位有 factor、阶段有 icon/color）。
 * 塞进字典表意味着 factor 要进 {@code ext_json}，那之后按 factor 排序或换算
 * 就只能全表取出来在内存里算了。
 */
@RestController
@RequestMapping("/api/md/refs")
public class MdRefController {

    private final MdRefService refService;

    public MdRefController(MdRefService refService) {
        this.refService = refService;
    }

    /** 新建物料页的"单位"下拉 */
    @GetMapping("/units")
    public R<List<UnitVO>> units() {
        return R.ok(refService.listUnits());
    }

    /** 新建物料页的"研发阶段"下拉 */
    @GetMapping("/stages")
    public R<List<StageVO>> stages() {
        return R.ok(refService.listStages());
    }
}
