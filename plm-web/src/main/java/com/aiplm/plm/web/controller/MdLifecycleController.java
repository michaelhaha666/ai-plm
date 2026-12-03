package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.MdLifecycleState;
import com.aiplm.plm.core.domain.MdLifecycleTemplate;
import com.aiplm.plm.core.domain.MdLifecycleTransition;
import com.aiplm.plm.core.dto.CreateLifecycleCmd;
import com.aiplm.plm.core.dto.LifecycleStateCmd;
import com.aiplm.plm.core.dto.LifecycleTemplateVO;
import com.aiplm.plm.core.dto.LifecycleTransitionCmd;
import com.aiplm.plm.core.service.MdLifecycleService;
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
 * 生命周期模板配置（P1）。
 *
 * <p>★ 这套端点补上之后，"生命周期可配置"才从一句设计稿上的话变成能用的东西：
 * 各域（物料 / 文档）的状态流转<b>本来就在读</b> {@code md_lifecycle_transition}，
 * 也就是说引擎一直是数据驱动的，缺的只是"谁来维护这份数据"。
 * 现在客户新增一个状态、加一条流转边，改一行数据即可，全程不发版。
 *
 * <p>★ 前端不要自己画状态机图然后写死节点 —— 图要按 {@code GET /{id}} 返回的
 * 状态与流转边渲染。写死的图在配置改了之后会继续显示旧的流转路径，
 * 那比没有图更危险（用户照着错的图去点，然后怪系统不按图走）。
 */
@RestController
@RequestMapping("/api/md/lifecycles")
public class MdLifecycleController {

    private final MdLifecycleService lifecycleService;

    public MdLifecycleController(MdLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    // ---------- 模板 ----------

    @GetMapping
    public R<List<MdLifecycleTemplate>> list() {
        return R.ok(lifecycleService.listTemplates());
    }

    /** 模板详情：含状态、流转边、以及"有谁在用"（决定能不能删） */
    @GetMapping("/{templateId}")
    public R<LifecycleTemplateVO> detail(@PathVariable Long templateId) {
        return R.ok(lifecycleService.detail(templateId));
    }

    /**
     * 新建模板。★ 必须连初始状态一起给 —— {@code initial_state_code} 是 NOT NULL，
     * 且"没有初始状态的模板"会让对象出生在一个走不出去的状态上（见 CreateLifecycleCmd 注释）。
     */
    @PostMapping
    public R<MdLifecycleTemplate> create(@RequestBody CreateLifecycleCmd cmd) {
        return R.ok(lifecycleService.createTemplate(cmd));
    }

    /** 局部更新：只覆盖传了的字段（初始状态变更会校验它属于本模板） */
    @PutMapping("/{templateId}")
    public R<MdLifecycleTemplate> update(@PathVariable Long templateId,
                                         @RequestBody MdLifecycleTemplate patch) {
        return R.ok(lifecycleService.updateTemplate(templateId, patch));
    }

    /** 删除模板。有对象在用则拒绝，并把"有多少个在用"回给用户 */
    @DeleteMapping("/{templateId}")
    public R<Void> delete(@PathVariable Long templateId) {
        lifecycleService.deleteTemplate(templateId);
        return R.ok();
    }

    // ---------- 状态 ----------

    @GetMapping("/{templateId}/states")
    public R<List<MdLifecycleState>> states(@PathVariable Long templateId) {
        return R.ok(lifecycleService.statesOf(templateId));
    }

    @PostMapping("/{templateId}/states")
    public R<MdLifecycleState> addState(@PathVariable Long templateId,
                                        @RequestBody LifecycleStateCmd cmd) {
        return R.ok(lifecycleService.addState(templateId, cmd));
    }

    @PutMapping("/{templateId}/states/{stateId}")
    public R<MdLifecycleState> updateState(@PathVariable Long templateId,
                                           @PathVariable Long stateId,
                                           @RequestBody LifecycleStateCmd cmd) {
        return R.ok(lifecycleService.updateState(templateId, stateId, cmd));
    }

    /** 删除状态。有对象正处于该状态、或它是初始状态，则拒绝 */
    @DeleteMapping("/{templateId}/states/{stateId}")
    public R<Void> deleteState(@PathVariable Long templateId, @PathVariable Long stateId) {
        lifecycleService.deleteState(templateId, stateId);
        return R.ok();
    }

    // ---------- 流转边 ----------

    @GetMapping("/{templateId}/transitions")
    public R<List<MdLifecycleTransition>> transitions(@PathVariable Long templateId) {
        return R.ok(lifecycleService.transitionsOf(templateId));
    }

    @PostMapping("/{templateId}/transitions")
    public R<MdLifecycleTransition> addTransition(@PathVariable Long templateId,
                                                  @RequestBody LifecycleTransitionCmd cmd) {
        return R.ok(lifecycleService.addTransition(templateId, cmd));
    }

    @DeleteMapping("/{templateId}/transitions/{transitionId}")
    public R<Void> deleteTransition(@PathVariable Long templateId, @PathVariable Long transitionId) {
        lifecycleService.deleteTransition(templateId, transitionId);
        return R.ok();
    }
}
