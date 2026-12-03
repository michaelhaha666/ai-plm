package com.aiplm.plm.core.service;

import com.aiplm.plm.core.domain.MdTypeDefinition;
import com.aiplm.plm.core.dto.BindIbaCmd;
import com.aiplm.plm.core.dto.CreateTypeCmd;
import com.aiplm.plm.core.dto.TypeFieldVO;

import java.util.List;
import java.util.Map;

/**
 * 软类型配置：类型本身 + 类型挂了哪些 IBA 属性。
 *
 * <p>这一层就是"客户自己加字段"的入口。加一个字段 = 插一行 md_iba + 一行 md_type_iba，
 * 前端表单靠 {@link #fieldsOf} 的返回自动长出新控件。
 */
public interface MdTypeService {

    /** 列出可用软类型（供类型选择器） */
    List<MdTypeDefinition> listTypes();

    /** 新建软类型，并（可选）绑定策略 */
    MdTypeDefinition createType(CreateTypeCmd cmd);

    /** 某类型应显示的全部字段，按 sort_order 排序 */
    List<TypeFieldVO> fieldsOf(Long typeId);

    /** 按 iba_code 索引的字段表，供属性保存时校验 */
    Map<String, TypeFieldVO> fieldMapOf(Long typeId);

    /** 把一个 IBA 挂到类型上（重复挂钩 = 更新覆写值） */
    TypeFieldVO bindIba(Long typeId, BindIbaCmd cmd);

    /** 解绑 */
    void unbindIba(Long typeId, Long ibaId);
}
