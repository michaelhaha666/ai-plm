package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.MdNumberRule;
import com.aiplm.plm.core.domain.MdNumberSegment;
import com.aiplm.plm.core.dto.NumberRuleVO;
import com.aiplm.plm.core.service.MdNumberRuleService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 编码规则配置（P1）。
 *
 * <p>★ <b>这里只管配置，发号不在这个控制器上</b>。
 * 发号要推进流水段游标，必须在事务里加锁（两个请求同时读同一个游标会发出重号，
 * 而编码是物料的身份证）—— 那是 {@code NumberGeneratorService} 的职责。
 * 把两件事放在一个控制器里，会让"改配置"莫名其妙卷进并发竞争。
 *
 * <p>★ {@code GET /{id}} 返回的 {@code preview} 是按当前时间试算的编码样例。
 * 配置页务必把它显示出来：段顺序拼错、分隔符多一个少一个，
 * 光看段列表看不出来，看一眼样例立刻就发现。
 */
@RestController
@RequestMapping("/api/md/number-rules")
public class MdNumberRuleController {

    private final MdNumberRuleService ruleService;

    public MdNumberRuleController(MdNumberRuleService ruleService) {
        this.ruleService = ruleService;
    }

    // ---------- 规则 ----------

    @GetMapping
    public R<List<MdNumberRule>> list() {
        return R.ok(ruleService.list());
    }

    /** 规则详情：含段、编码样例、以及"有谁在用" */
    @GetMapping("/{ruleId}")
    public R<NumberRuleVO> detail(@PathVariable Long ruleId) {
        return R.ok(ruleService.detail(ruleId));
    }

    @PostMapping
    public R<MdNumberRule> create(@RequestBody MdNumberRule rule) {
        return R.ok(ruleService.create(rule));
    }

    @PutMapping("/{ruleId}")
    public R<MdNumberRule> update(@PathVariable Long ruleId, @RequestBody MdNumberRule patch) {
        return R.ok(ruleService.update(ruleId, patch));
    }

    /** 删除规则（连段一起）。被软类型策略引用则拒绝 */
    @DeleteMapping("/{ruleId}")
    public R<Void> delete(@PathVariable Long ruleId) {
        ruleService.delete(ruleId);
        return R.ok();
    }

    // ---------- 段 ----------

    @GetMapping("/{ruleId}/segments")
    public R<List<MdNumberSegment>> segments(@PathVariable Long ruleId) {
        return R.ok(ruleService.segmentsOf(ruleId));
    }

    @PostMapping("/{ruleId}/segments")
    public R<MdNumberSegment> addSegment(@PathVariable Long ruleId,
                                         @RequestBody MdNumberSegment segment) {
        return R.ok(ruleService.addSegment(ruleId, segment));
    }

    /** 改段。注意 currentValue（发号游标）与 ruleId 不可通过本接口修改 */
    @PutMapping("/{ruleId}/segments/{segmentId}")
    public R<MdNumberSegment> updateSegment(@PathVariable Long ruleId,
                                            @PathVariable Long segmentId,
                                            @RequestBody MdNumberSegment patch) {
        return R.ok(ruleService.updateSegment(ruleId, segmentId, patch));
    }

    /** 删段。删掉最后一个流水段会被拒绝（没有流水段的规则每次都生成同一个编码） */
    @DeleteMapping("/{ruleId}/segments/{segmentId}")
    public R<Void> deleteSegment(@PathVariable Long ruleId, @PathVariable Long segmentId) {
        ruleService.deleteSegment(ruleId, segmentId);
        return R.ok();
    }
}
