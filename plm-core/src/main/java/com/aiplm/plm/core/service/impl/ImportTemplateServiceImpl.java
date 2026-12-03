package com.aiplm.plm.core.service.impl;

import com.aiplm.plm.common.constant.PermBits;
import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.SysImportTemplate;
import com.aiplm.plm.core.imports.ImportTemplate;
import com.aiplm.plm.core.mapper.SysImportTemplateMapper;
import com.aiplm.plm.core.security.AclTargets;
import com.aiplm.plm.core.service.AclService;
import com.aiplm.plm.core.service.ImportTemplateService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 导入模板管理（P2）。
 *
 * <p>★ 这个模块补上之后，"规则数据化"才算真的闭环：
 * Excel 的列映射与校验规则以模板配置存放为
 * {@code rules_json} 里的几行数据 —— 但在此之前，**改它们只能写 SQL**，
 * 也就是说"客户改规则 = 改数据"这句话只在 SQL 层面成立，业务人员根本用不到。
 *
 * <p>★ 三条必须挡住的事：
 *
 * <p><b>① 写进去的模板必须能被引擎解析。</b>
 * 判据不是"JSON 合法"而是"引擎能把它变成一份可用模板"（见接口注释）。
 * 所以每次写都用 {@code ImportTemplate.parse} 试一遍 ——
 * 用引擎自己的解析器，才保证"页面说能用"和"导入时真能用"是同一件事。
 *
 * <p><b>② 编码不可改、删除是软删。</b>
 * 编码会被导入任务（{@code sys_import_job}）记下来；改名等于让历史任务指向一个
 * 不存在的模板，而"那次导入到底用的哪套规则"就成了查不到的东西 ——
 * 偏偏这正是出事时最需要回答的问题。
 *
 * <p><b>③ 每次改动递增 version_no。</b>
 * 模板会变，而"这批物料是按哪一版模板导进来的"必须能回答。
 * 只靠 updated_at 反推版本是不可靠的：两次改动可能在同一毫秒内完成。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ImportTemplateServiceImpl implements ImportTemplateService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SysImportTemplateMapper templateMapper;
    private final AclService aclService;

    @Override
    public List<SysImportTemplate> list() {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return templateMapper.selectList(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, TenantContext.get())
                .eq(SysImportTemplate::getDeletedAt, 0L)
                .orderByAsc(SysImportTemplate::getBizType)
                .orderByAsc(SysImportTemplate::getId));
    }

    @Override
    public SysImportTemplate detail(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        return requireTemplate(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysImportTemplate create(SysImportTemplate tpl) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        long tenantId = TenantContext.get();
        long userId = UserContext.get();

        if (tpl == null || !StringUtils.hasText(tpl.getTplCode())) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "模板编码不能为空");
        }
        if (!StringUtils.hasText(tpl.getBizType())) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "业务类型不能为空（DESIGN_BOM / PROCESS_BOM / PART_MASTER / DOC_LIST）");
        }
        Long dup = templateMapper.selectCount(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, tenantId)
                .eq(SysImportTemplate::getTplCode, tpl.getTplCode().trim())
                .eq(SysImportTemplate::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_DUPLICATED,
                    "模板编码已存在：" + tpl.getTplCode());
        }

        tpl.setId(null);
        tpl.setTenantId(tenantId);
        tpl.setTplCode(tpl.getTplCode().trim());
        if (!StringUtils.hasText(tpl.getName())) {
            tpl.setName(tpl.getTplCode());
        }
        if (!StringUtils.hasText(tpl.getFileKind())) {
            tpl.setFileKind("EXCEL");
        }
        fillPositionDefaults(tpl);
        if (tpl.getEnabled() == null) {
            tpl.setEnabled(Boolean.TRUE);
        }
        tpl.setVersionNo(1);
        tpl.setCreatedBy(userId);
        tpl.setUpdatedBy(userId);
        tpl.setDeletedAt(0L);

        // ★ 先解析再落库：坏模板一条都不许进
        requireParsable(tpl);
        templateMapper.insert(tpl);
        return tpl;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysImportTemplate update(Long id, SysImportTemplate patch) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.UPDATE);
        SysImportTemplate t = requireTemplate(id);

        if (StringUtils.hasText(patch.getName())) {
            t.setName(patch.getName());
        }
        if (StringUtils.hasText(patch.getBizType())) {
            t.setBizType(patch.getBizType());
        }
        if (patch.getDescription() != null) {
            t.setDescription(patch.getDescription());
        }
        if (patch.getHeaderRow() != null) {
            t.setHeaderRow(patch.getHeaderRow());
        }
        if (patch.getDataStartRow() != null) {
            t.setDataStartRow(patch.getDataStartRow());
        }
        if (patch.getSheetIndex() != null) {
            t.setSheetIndex(patch.getSheetIndex());
        }
        if (patch.getEnabled() != null) {
            t.setEnabled(patch.getEnabled());
        }
        // 五块 JSON 里传了哪块就换哪块
        if (patch.getColumnsJson() != null) {
            t.setColumnsJson(patch.getColumnsJson());
        }
        if (patch.getRulesJson() != null) {
            t.setRulesJson(patch.getRulesJson());
        }
        if (patch.getKeyFieldsJson() != null) {
            t.setKeyFieldsJson(patch.getKeyFieldsJson());
        }
        if (patch.getDictBindJson() != null) {
            t.setDictBindJson(patch.getDictBindJson());
        }
        if (patch.getDefaultsJson() != null) {
            t.setDefaultsJson(patch.getDefaultsJson());
        }
        // ★ tpl_code 刻意不接受修改：导入任务记着它，改了历史任务就指向不存在的模板

        // ★★ 改任何一块都可能弄坏另一块的引用（规则里的 when.field 必须能在列映射里找到），
        //    所以每次改都整份重新解析一遍，而不是"改哪块验哪块"
        requireParsable(t);

        t.setVersionNo((t.getVersionNo() == null ? 1 : t.getVersionNo()) + 1);
        t.setUpdatedBy(UserContext.get());
        templateMapper.updateById(t);
        return t;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.DELETE);
        SysImportTemplate t = requireTemplate(id);
        // 软删而不是物理删：历史导入任务记着 tpl_code，
        // 物理删掉之后"那批物料是按哪套规则进来的"就永远查不到了
        t.setDeletedAt(System.currentTimeMillis());
        templateMapper.updateById(t);
    }

    @Override
    public TemplateParseSummary validate(SysImportTemplate tpl) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.READ);
        // ★ 试解析必须能接受"只填了五块 JSON、还没填位置参数"的草稿。
        //   引擎解析的是 int 基本类型，位置参数为 null 会直接 NPE，
        //   而 NPE 报出来是 "Cannot invoke intValue() because getHeaderRow() is null"
        //   —— 一句跟"你的模板哪里不对"毫无关系的话。先补默认值再解析。
        fillPositionDefaults(tpl);
        ImportTemplate parsed = requireParsable(tpl);
        List<String> fields = new ArrayList<>();
        parsed.columns.forEach(c -> fields.add(c.col() + ":" + c.field()));
        return new TemplateParseSummary(
                parsed.columns.size(),
                parsed.rules.size(),
                parsed.keyFields,
                parsed.typeCode,
                parsed.viewCode,
                fields);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SysImportTemplate duplicate(Long id, String newTplCode, String newName) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.MD, PermBits.CREATE);
        SysImportTemplate src = requireTemplate(id);
        if (!StringUtils.hasText(newTplCode)) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "新模板编码不能为空");
        }
        Long dup = templateMapper.selectCount(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, TenantContext.get())
                .eq(SysImportTemplate::getTplCode, newTplCode.trim())
                .eq(SysImportTemplate::getDeletedAt, 0L));
        if (dup != null && dup > 0) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_DUPLICATED, "模板编码已存在：" + newTplCode);
        }
        SysImportTemplate copy = new SysImportTemplate();
        copy.setTenantId(src.getTenantId());
        copy.setTplCode(newTplCode.trim());
        copy.setName(StringUtils.hasText(newName) ? newName : src.getName() + "（副本）");
        copy.setBizType(src.getBizType());
        copy.setFileKind(src.getFileKind());
        copy.setHeaderRow(src.getHeaderRow());
        copy.setDataStartRow(src.getDataStartRow());
        copy.setSheetIndex(src.getSheetIndex());
        copy.setColumnsJson(src.getColumnsJson());
        copy.setRulesJson(src.getRulesJson());
        copy.setKeyFieldsJson(src.getKeyFieldsJson());
        copy.setDictBindJson(src.getDictBindJson());
        copy.setDefaultsJson(src.getDefaultsJson());
        copy.setEnabled(Boolean.FALSE);   // ★ 副本默认停用：没验过的模板不该出现在导入下拉里
        copy.setVersionNo(1);
        copy.setDescription(src.getDescription());
        copy.setCreatedBy(UserContext.get());
        copy.setUpdatedBy(UserContext.get());
        copy.setDeletedAt(0L);
        requireParsable(copy);
        templateMapper.insert(copy);
        return copy;
    }

    // ==================== 内部 ====================

    /** 位置参数的默认值。建与试解析都要走它，否则两条路径的默认值会漂移 */
    private void fillPositionDefaults(SysImportTemplate t) {
        if (t.getHeaderRow() == null) {
            t.setHeaderRow(1);
        }
        if (t.getDataStartRow() == null) {
            t.setDataStartRow(2);
        }
        if (t.getSheetIndex() == null) {
            t.setSheetIndex(0);
        }
    }

    private SysImportTemplate requireTemplate(Long id) {
        SysImportTemplate t = templateMapper.selectOne(Wrappers.<SysImportTemplate>lambdaQuery()
                .eq(SysImportTemplate::getTenantId, TenantContext.get())
                .eq(SysImportTemplate::getId, id)
                .eq(SysImportTemplate::getDeletedAt, 0L));
        if (t == null) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_NOT_FOUND, "导入模板不存在：" + id);
        }
        return t;
    }

    /**
     * ★ 用引擎自己的解析器验一遍。
     *
     * <p>为什么不只做 {@code readTree} 的合法性检查：那样只能保证"是 JSON"，
     * 保证不了"引擎能把它变成一份模板"。而后者坏掉的表现不是报错，
     * 是<b>导入静默地少校验了几条规则</b> —— 解析不到 R-23 就只是不判 R-23，
     * 其余照常，报错条数看着还挺合理。
     */
    private ImportTemplate requireParsable(SysImportTemplate t) {
        ImportTemplate parsed;
        try {
            parsed = ImportTemplate.parse(t, MAPPER);
        } catch (Exception e) {
            throw BizException.of(ErrorCode.IMPORT_TEMPLATE_INVALID,
                    "模板无法被引擎解析，拒绝保存：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
        requireConsistentReferences(parsed);
        return parsed;
    }

    /**
     * ★★ 跨块引用的一致性 —— 这一层 {@code ImportTemplate.parse} **不校验**，必须在这里补。
     *
     * <p>引擎按"字段名"找列：规则的 {@code when.field} 若不在列映射里，
     * 引擎取不到值 ⇒ 条件永远不成立 ⇒ <b>这条规则静默地不生效</b>。
     * 不是报错，是"少校验了几条"，而报错条数看着还挺合理 ——
     * 这种故障要等人发现"某批物料的单位怎么没被校验"才暴露。
     *
     * <p>判重键同理：{@code key_fields_json} 里的字段若映射不到列，
     * 判重键退化成空 ⇒ 每行都当新行 ⇒ 同一份表导两遍就造出两套重复件，
     * 而唯一索引报出来的错是"编码已存在"，指向不到"你的判重键配错了"。
     *
     * <p>为什么放在配置服务里而不改引擎：
     * 引擎的职责是"按模板执行"，让它在每次导入时重复做一遍配置期就该做完的检查，
     * 既拖慢导入，又把配置错误的报时延到了真正导入的那一刻 ——
     * 那时人面对的是几百行数据，而不是一个表单。
     */
    private void requireConsistentReferences(ImportTemplate parsed) {
        Set<String> fields = parsed.columns.stream()
                .map(ImportTemplate.Column::field)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        for (ImportTemplate.Rule rule : parsed.rules) {
            String wf = rule.whenField();
            if (StringUtils.hasText(wf) && !fields.contains(wf)) {
                throw BizException.of(ErrorCode.IMPORT_TEMPLATE_INVALID,
                        "规则 " + rule.code() + " 的条件字段 when.field=" + wf + " 在列映射里不存在。"
                                + "这条规则永远不会命中（引擎按字段找列，找不到就没有值、条件不成立），"
                                + "结果是它静默地不生效。列映射里有的字段：" + String.join("/", fields));
            }
        }
        for (String k : parsed.keyFields) {
            if (!fields.contains(k)) {
                throw BizException.of(ErrorCode.IMPORT_TEMPLATE_INVALID,
                        "判重键 " + k + " 在列映射里不存在。判重键退化成空 ⇒ 每行都当新行 ⇒ "
                                + "同一份表导两遍就会造出两套重复件。列映射里有的字段：" + String.join("/", fields));
            }
        }
    }
}
