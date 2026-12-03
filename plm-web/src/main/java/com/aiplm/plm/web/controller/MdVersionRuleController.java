package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.MdVersionRule;
import com.aiplm.plm.core.service.MdVersionRuleService;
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
 * 版本规则配置（P1）。
 *
 * <p>★ 前端不要把版本序列画成"下拉选 A/B/C" —— 序列的形态由
 * {@code sequenceJson} 决定（数组、带宽度的数字模式、将来还可能有跳过某些字母的），
 * 下拉框会在客户配了一种新形态的那天就成了错的。
 */
@RestController
@RequestMapping("/api/md/version-rules")
public class MdVersionRuleController {

    private final MdVersionRuleService ruleService;

    public MdVersionRuleController(MdVersionRuleService ruleService) {
        this.ruleService = ruleService;
    }

    @GetMapping
    public R<List<MdVersionRule>> list() {
        return R.ok(ruleService.list());
    }

    @GetMapping("/{ruleId}")
    public R<MdVersionRule> detail(@PathVariable Long ruleId) {
        return R.ok(ruleService.detail(ruleId));
    }

    /** 新建。sequenceJson 必须是合法 JSON（写坏 = 整条规则失效，且升版会静默失败） */
    @PostMapping
    public R<MdVersionRule> create(@RequestBody MdVersionRule rule) {
        return R.ok(ruleService.create(rule));
    }

    /** 局部更新：只覆盖传了的字段 */
    @PutMapping("/{ruleId}")
    public R<MdVersionRule> update(@PathVariable Long ruleId, @RequestBody MdVersionRule patch) {
        return R.ok(ruleService.update(ruleId, patch));
    }

    /** 删除。被软类型策略引用则拒绝 */
    @DeleteMapping("/{ruleId}")
    public R<Void> delete(@PathVariable Long ruleId) {
        ruleService.delete(ruleId);
        return R.ok();
    }
}
