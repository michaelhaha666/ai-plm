package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.PageResult;
import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.dto.CreatePartCmd;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.dto.PartVO;
import com.aiplm.plm.core.dto.SaveAttributesCmd;
import com.aiplm.plm.core.dto.VersionCompareVO;
import com.aiplm.plm.core.service.PartService;
import com.aiplm.plm.core.service.PartSimilarityService;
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

/**
 * 物料主数据接口。
 */
@RestController
@RequestMapping("/api/parts")
public class PartController {

    private final PartService partService;
    private final PartSimilarityService similarityService;

    public PartController(PartService partService, PartSimilarityService similarityService) {
        this.partService = partService;
        this.similarityService = similarityService;
    }

    /**
     * 相似件 / 疑似一物多码提示（新建物料对话框边输边查）。只提示、不拦截。
     *
     * @param excludeId 编辑已有物料时排除它自己
     */
    @GetMapping("/similar")
    public R<java.util.List<PartSimilarityService.SimilarPartVO>> similar(@RequestParam String name,
            @RequestParam(required = false) Long typeId,
            @RequestParam(required = false) Long excludeId,
            @RequestParam(defaultValue = "5") int limit) {
        return R.ok(similarityService.similar(name, typeId, excludeId, Math.max(1, Math.min(limit, 20))));
    }

    /**
     * 分页查询。
     *
     * <p>按自定义属性检索时传 {@code ibaCode} + {@code ibaValue}，例如
     * {@code /api/parts?ibaCode=MATERIAL&ibaValue=40Cr}。
     * 与 {@code keyword} / {@code typeId} 是**与**关系，可组合。
     *
     * @param ibaCode  属性编码；必须已定义且 {@code searchable=1}，
     *                 否则明确报错而不是返回空（否则"查不到"与"没建索引"分不清）
     */
    @GetMapping
    public R<PageResult<PartVO>> page(@RequestParam(defaultValue = "1") long current,
                                      @RequestParam(defaultValue = "20") long size,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) Long typeId,
                                      @RequestParam(required = false) String ibaCode,
                                      @RequestParam(required = false) String ibaValue) {
        return R.ok(partService.page(current, size, keyword, typeId, ibaCode, ibaValue));
    }

    /**
     * 物料详情。
     *
     * <p>返回体里除了当前版本，还带 {@code iterations}（全部历史小版本及其属性）与
     * {@code fields}（该类型的字段定义）。前端据此既能画"当前值表单"，
     * 也能画"版本历史"，不需要再发第二次请求。
     */
    @GetMapping("/{id}")
    public R<PartDetailVO> detail(@PathVariable Long id) {
        return R.ok(partService.detail(id));
    }

    /** 新建物料：编码由系统取号，属性按类型字段定义校验后写入 A.1 */
    @PostMapping
    public R<PartDetailVO> create(@Valid @RequestBody CreatePartCmd cmd) {
        return R.ok(partService.create(cmd));
    }

    /**
     * 升版：A → B。当前版本不动，B 版带着 A 版的属性出生（INWORK）。
     * BOM 对比（B vs A）的前置入口。
     */
    @PostMapping("/{id}/revisions")
    public R<PartDetailVO> createNextRevision(@PathVariable Long id,
                                              @RequestParam(required = false) String reason) {
        return R.ok(partService.createNextRevision(id, reason));
    }

    /**
     * 改当前小版本的属性值。
     *
     * <p>要求：该物料已被<b>本人</b>检出，且当前大版本未发布。
     * 返回 200 但 {@code code != 0} 表示业务上被拒（如未检出）——
     * 这是本项目统一的错误约定，见 GlobalExceptionHandler。
     */
    @PutMapping("/{id}/attributes")
    public R<Void> updateAttributes(@PathVariable Long id,
                                    @Valid @RequestBody SaveAttributesCmd cmd) {
        partService.updateAttributes(id, cmd.values());
        return R.ok();
    }

    /**
     * 对比同一物料（同一大版本下）两个小版本的属性差异。
     *
     * <p>例如 {@code GET /api/parts/123/compare?left=A.1&right=A.2}。
     * 版本不存在时，错误信息里会列出该物料**实际有哪些版本** ——
     * 只回一句"版本不存在"会让人去猜是拼错了还是数据没生成。
     */
    @GetMapping("/{id}/compare")
    public R<VersionCompareVO> compare(@PathVariable Long id,
                                       @RequestParam String left,
                                       @RequestParam String right) {
        return R.ok(partService.compareIterations(id, left, right));
    }

    /**
     * 检出。会新建一个"工作副本"作为当前版本（A.1 → A.2，状态：检出中），
     * 之后的编辑只落在工作副本上，A.1 保持被检出前的内容不动。
     *
     * <p>并发下只有一个能成功，其余收到"已被 XXX 检出"。
     */
    @PostMapping("/{id}/checkout")
    public R<Void> checkOut(@PathVariable Long id,
                            @RequestParam(required = false) String comment) {
        partService.checkOut(id, comment);
        return R.ok();
    }

    /**
     * 状态流转（送审 / 发布 / 退回 …，按生命周期模板）。进入发布态时同一事务里把 ERP 下发入队；
     * ERP 不可用不影响发布（UC-INT-01 AC-4）。
     */
    @PostMapping("/{id}/state")
    public R<PartDetailVO> changeState(@PathVariable Long id, @RequestBody java.util.Map<String, String> body) {
        return R.ok(partService.changeState(id, body.get("toState"), body.get("comment")));
    }

    @GetMapping("/{id}/transitions")
    public R<java.util.List<PartService.StateTransitionVO>> transitions(@PathVariable Long id) {
        return R.ok(partService.transitions(id));
    }

    /**
     * 维护可用性（AVAILABLE / SHORTAGE / BLOCKED）—— 替代件推荐的判据（UC-BOM-05 AC-4）。
     *
     * <p><b>不挂在"改属性"接口里</b>：属性是小版本上的 IBA，随检出/检入变化；
     * 而"这批料买不到了"是一个<b>当下的结论</b>，不该等下一次检入才生效。
     * 混在一起的表现是：采购标了短缺，设计那边要等件被检出再检入才看到。
     */
    @PutMapping("/{id}/availability")
    public R<PartDetailVO> setAvailability(@PathVariable Long id,
                                           @RequestParam String value) {
        return R.ok(partService.setAvailability(id, value));
    }

    /** 检入：摘掉工作副本的检出锁，它自己成为新版本。上一版内容不受影响 */
    @PostMapping("/{id}/checkin")
    public R<Void> checkIn(@PathVariable Long id,
                           @RequestParam(required = false) String remark) {
        partService.checkIn(id, remark);
        return R.ok();
    }

    /**
     * 撤销检出：丢弃工作副本，把上一版恢复为当前版本。
     *
     * <p>误点检出后用它收场，而不是"检入一个没改过的版本"——
     * 后者会在版本历史里留下一个语义为空的迭代。
     */
    @PostMapping("/{id}/checkout/cancel")
    public R<Void> cancelCheckOut(@PathVariable Long id) {
        partService.cancelCheckOut(id);
        return R.ok();
    }

    /** 逻辑删除物料。历史版本与属性值保留，可用同一编码重建 */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        partService.softDelete(id);
        return R.ok();
    }
}
