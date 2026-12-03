package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * IBA（可互换属性）定义。对应 {@code md_iba} 表。
 *
 * <p>对应 Windchill 的 IBA / docdoku 的 InstanceAttributeTemplate。
 * <b>这是"客户能自己加字段"的机制</b> —— 加一个属性 = 插一行，不改表结构、不发版。
 *
 * <p>{@code searchable} 不是"能不能查"的开关，而是"值要不要落检索投影"的开关：
 * =1 时值会写入 {@code md_iba_value.value_text}，从而能走 {@code idx_iba_search}。
 * 之所以要这个开关：文本投影占空间（VARCHAR(500)），而绝大多数 IBA 从不被检索。
 * 但注意它的副作用 —— 对不可检索的属性发起检索时必须<b>明确报错</b>而不是返回空，
 * 否则会变成"查询无结果"与"该属性本来就没建索引"分不清，
 * 见 {@code IbaValueServiceImpl#searchPartIds}。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_iba")
public class MdIba extends BaseAuditEntity {

    private String ibaCode;

    private String name;

    /** STRING / INTEGER / DECIMAL / BOOLEAN / DATE / DATETIME / ENUM / URL / REFERENCE */
    private String dataType;

    private String defaultValue;

    /** {"min":0,"max":100,"regex":"...","enum":["A","B"]} —— 约束是数据不是代码 */
    private String constraintsJson;

    /** =1 时值写入 value_text 并参与检索 */
    private Boolean searchable;

    private Boolean required;

    private String description;

    private Integer sortOrder;

    private Boolean enabled;
}
