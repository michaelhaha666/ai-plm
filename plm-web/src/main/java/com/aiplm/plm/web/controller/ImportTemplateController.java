package com.aiplm.plm.web.controller;

import com.aiplm.plm.common.model.R;
import com.aiplm.plm.core.domain.SysImportTemplate;
import com.aiplm.plm.core.service.ImportTemplateService;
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
 * 导入模板管理（P2）。
 *
 * <p>★ 补这套端点之前，"客户改导入规则 = 改一行数据"这句话只在 SQL 层面成立 ——
 * 业务人员改不动，于是规则事实上还是写死的。这套端点把它变成界面上能做的事。
 *
 * <p>★★ 前端必须照做的一件事：<b>保存前先调 {@code POST /validate}</b>，
 * 并把返回的解析摘要（列数 / 规则数 / 判重键 / 目标类型）显示出来。
 *
 * <p>理由：一份模板是<b>五块 JSON 的组合</b>（列映射 / 规则 / 判重键 / 字典绑定 / 落库默认值），
 * 而这五块之间有引用关系 —— 规则里的 {@code when.field} 必须是列映射里出现过的字段。
 * 分着编辑时每一块单看都对、拼起来才错，而这种错<b>只有解析时才暴露</b>。
 * 后端在入库前也会拦（同一个解析器），但那时人已经填完了整张表；
 * 先试解析能让他当场看到"引擎实际认出了 3 条规则，不是 5 条"。
 */
@RestController
@RequestMapping("/api/import-templates")
public class ImportTemplateController {

    private final ImportTemplateService templateService;

    public ImportTemplateController(ImportTemplateService templateService) {
        this.templateService = templateService;
    }

    @GetMapping
    public R<List<SysImportTemplate>> list() {
        return R.ok(templateService.list());
    }

    @GetMapping("/{id}")
    public R<SysImportTemplate> detail(@PathVariable Long id) {
        return R.ok(templateService.detail(id));
    }

    @PostMapping
    public R<SysImportTemplate> create(@RequestBody SysImportTemplate tpl) {
        return R.ok(templateService.create(tpl));
    }

    /** 局部更新。每次改都会整份重新解析一遍，改坏任一块都会被拒 */
    @PutMapping("/{id}")
    public R<SysImportTemplate> update(@PathVariable Long id, @RequestBody SysImportTemplate patch) {
        return R.ok(templateService.update(id, patch));
    }

    /** 软删：历史导入任务还记着模板编码，物理删会让"那批货按哪套规则进来的"永远查不到 */
    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        templateService.delete(id);
        return R.ok();
    }

    /** 试解析（不落库），返回引擎实际看到的样子。保存前先调它 */
    @PostMapping("/validate")
    public R<ImportTemplateService.TemplateParseSummary> validate(@RequestBody SysImportTemplate tpl) {
        return R.ok(templateService.validate(tpl));
    }

    /**
     * 复制一份。副本默认<b>停用</b> —— 还没验过的模板出现在导入下拉里，
     * 被人选中的概率不是零，而选中之后的报错长得很像"系统坏了"。
     */
    @PostMapping("/{id}/duplicate")
    public R<SysImportTemplate> duplicate(@PathVariable Long id,
                                          @RequestParam("tplCode") String tplCode,
                                          @RequestParam(value = "name", required = false) String name) {
        return R.ok(templateService.duplicate(id, tplCode, name));
    }
}
