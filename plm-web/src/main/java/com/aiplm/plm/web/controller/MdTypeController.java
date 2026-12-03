package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.dto.BindIbaCmd;
import com.aiplm.plm.core.dto.CreateTypeCmd;
import com.aiplm.plm.core.dto.TypeFieldVO;
import com.aiplm.plm.core.service.MdTypeService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 软类型配置接口。
 *
 * <p>这里只有 5 个端点，却撑起了"客户能自己改表单"的全部能力：
 * 新建类型（{@code POST}）→ 挂属性（{@code POST /{id}/ibas}）→
 * 前端拉字段（{@code GET /{id}/fields}）渲染。**全程没有一行前端硬编码**，
 * 也没有一次发版。
 */
@RestController
@RequestMapping("/api/md/types")
public class MdTypeController {

    private final MdTypeService typeService;

    public MdTypeController(MdTypeService typeService) {
        this.typeService = typeService;
    }

    /** 可用软类型列表（新建物料页的类型下拉、类型配置页的左侧树） */
    @GetMapping
    public R<List<MdTypeDefinition>> list() {
        return R.ok(typeService.listTypes());
    }

    /**
     * 新建软类型。
     *
     * <p>注意 {@code numberRuleId} / {@code lifecycleTemplateId} 允许为空，
     * 但为空时该类型下<b>建不出物料</b>（create 会明确拒绝）。
     * 这是有意的：不在这里偷偷兜一个默认策略，否则客户会以为配好了。
     */
    @PostMapping
    public R<MdTypeDefinition> create(@Valid @RequestBody CreateTypeCmd cmd) {
        return R.ok(typeService.createType(cmd));
    }

    /**
     * 该类型应显示的全部字段，按 sort_order 排序。
     *
     * <p><b>这就是验收标准第 1 条里"3 个字段自动出现"的实现</b>：
     * 前端拿到这个数组后逐个渲染控件，每个字段带
     * {@code dataType / required / searchable / defaultValue / constraintsJson}，
     * 足够决定该画输入框、下拉框还是日期选择器，以及是否加"必填"红点。
     */
    @GetMapping("/{typeId}/fields")
    public R<List<TypeFieldVO>> fields(@PathVariable Long typeId) {
        return R.ok(typeService.fieldsOf(typeId));
    }

    /**
     * 把属性挂到类型上（重复挂钩 = 更新覆写值）。
     *
     * <p>{@code required / searchable / defaultValue} 传 null 表示<b>不覆写、继承</b>
     * {@code md_iba} 的定义；传具体值则表示覆写。
     * 两者在库里分别是 NULL 与 0/1，见 V1_6 迁移脚本。
     */
    @PostMapping("/{typeId}/ibas")
    public R<TypeFieldVO> bindIba(@PathVariable Long typeId,
                                  @Valid @RequestBody BindIbaCmd cmd) {
        return R.ok(typeService.bindIba(typeId, cmd));
    }

    /** 解绑。已填的属性值不受影响（历史版本要保留），只是表单不再显示该字段 */
    @DeleteMapping("/{typeId}/ibas/{ibaId}")
    public R<Void> unbindIba(@PathVariable Long typeId, @PathVariable Long ibaId) {
        typeService.unbindIba(typeId, ibaId);
        return R.ok();
    }
}
