package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.SysImportTemplate;

import java.util.List;

/**
 * 导入模板管理（P2）。
 *
 * <p>★★ 这个服务的验收标准和别的配置模块<b>不一样</b>：
 * 别的模块只要"JSON 是合法的"就能入库，而导入模板的判据是
 * "<b>引擎能不能把它解析成一份可用的模板</b>"。
 *
 * <p>原因是它不是一个配置块，而是五块的组合（列映射 / 规则 / 判重键 / 字典绑定 / 落库默认值），
 * 且这五块之间有引用关系：{@code rules_json} 的 {@code when.field} 必须是
 * {@code columns_json} 里出现过的字段，{@code key_fields_json} 里的字段也必须能被映射到列。
 * "每一块单独都是合法 JSON"完全保证不了这些 —— 而一旦保证不了，
 * 故障不是"模板不可用"，是<b>导入静默地少校验了几条规则</b>：
 * 解析不到 R-23，就只是不判 R-23，其余照常，行数看着也合理。
 *
 * <p>所以 {@link #validate} 复用引擎自己的解析器 {@code ImportTemplate.parse}
 * —— 用同一个解析器，才保证"页面上说能用"和"导入时真能用"是一回事。
 * 另写一份校验逻辑必然会和引擎漂移，而漂移的方向总是"页面说能用、导入时爆炸"。
 */
public interface ImportTemplateService {

    List<SysImportTemplate> list();

    SysImportTemplate detail(Long id);

    SysImportTemplate create(SysImportTemplate tpl);

    /** 局部更新。★ 每次改都会验一遍整份模板仍可解析 —— 改一列可能弄坏一条规则 */
    SysImportTemplate update(Long id, SysImportTemplate patch);

    void delete(Long id);

    /**
     * 试解析一份模板（不落库），返回解析摘要。
     *
     * <p>页面在"保存"之前先点"试解析"：五块 JSON 是分着编辑的，
     * 单独看每一块都对、拼起来才错，而这种错只有在解析时才暴露。
     *
     * @return 摘要：列数 / 规则数 / 判重键 / 目标类型，供页面显示"引擎看到了什么"
     */
    TemplateParseSummary validate(SysImportTemplate tpl);

    /** 复制一份模板（换编码），用于"照着已有的改一个新版" */
    SysImportTemplate duplicate(Long id, String newTplCode, String newName);

    /** 解析摘要 */
    record TemplateParseSummary(
            int columnCount,
            int ruleCount,
            List<String> keyFields,
            String typeCode,
            String viewCode,
            List<String> fields
    ) {
    }
}
