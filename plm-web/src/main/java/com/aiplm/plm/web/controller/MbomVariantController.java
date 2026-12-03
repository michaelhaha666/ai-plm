package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.MbomVariantCmd;
import com.aiplm.plm.core.service.MbomVariantService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 多站点 / 多产线 MBOM 变体（{@code /api/mbom/variants}）。
 *
 * <p><b>变体不是一张新表，而是 bom_structure 上的两个新维度</b>：
 * {@code (父件版本, 视图, 站点, 产线)} 唯一。这样 BOM 编辑器、生效性、
 * 快照发布、闭包反查、差异对比、ERP 下发全部直接复用，不用复制一套 BOM 域。
 *
 * <p>★ <b>resolve 是这一组接口的核心</b>：调用方只说"我是 A 厂 2 线"，
 *   系统按「产线级 &gt; 站点级 &gt; 通用」回退，给出该用哪一棵，并说明<b>为什么</b>。
 *   没有它，每个取 MBOM 的地方都要各写一份回退规则，而三份规则迟早不一致。
 */
@RestController
@RequestMapping("/api/mbom/variants")
public class MbomVariantController {

    private final MbomVariantService service;

    public MbomVariantController(MbomVariantService service) {
        this.service = service;
    }

    /** 变体清单。partRevisionId 为空 = 跨版本看全厂 MBOM */
    @GetMapping
    public R<List<MbomVariantService.VariantVO>> list(@RequestParam(required = false) Long partRevisionId,
                                                      @RequestParam(required = false) String viewCode) {
        return R.ok(service.list(partRevisionId, viewCode));
    }

    /** 站点 / 产线主数据（新建变体的下拉源） */
    @GetMapping("/sites")
    public R<List<MbomVariantService.SiteVO>> sites(@RequestParam(defaultValue = "true") boolean onlyEnabled) {
        return R.ok(service.sites(onlyEnabled));
    }

    /**
     * 解析：这个上下文该用哪一棵 MBOM。
     *
     * <p>与 {@code /api/bom/structures/{id}} 的区别：那边是"给我这一棵"，
     * 这里是"我不知道有几棵，你按站点替我挑"。
     */
    @GetMapping("/resolve")
    public R<MbomVariantService.ResolveVO> resolve(@RequestParam Long partRevisionId,
                                                  @RequestParam(required = false) String viewCode,
                                                  @RequestParam(required = false) String siteCode,
                                                  @RequestParam(required = false) String lineCode) {
        return R.ok(service.resolve(partRevisionId, viewCode, siteCode, lineCode));
    }

    /** 派生一个新变体（从源结构复制行） */
    @PostMapping
    public R<Long> derive(@RequestBody MbomVariantCmd.Derive cmd) {
        return R.ok(service.derive(cmd));
    }

    /** 两个变体的差异（按物料聚合） */
    @GetMapping("/compare")
    public R<MbomVariantService.VariantDiffVO> compare(@RequestParam Long fromStructureId,
                                                       @RequestParam Long toStructureId) {
        return R.ok(service.compare(fromStructureId, toStructureId));
    }
}
