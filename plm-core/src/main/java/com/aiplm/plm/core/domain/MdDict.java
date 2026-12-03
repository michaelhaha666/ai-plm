package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 通用字典。对应 {@code md_dict} 表。
 *
 * <p><b>命名坑</b>：{@code dict_type = 'SOURCE_TYPE'} 是<b>变更来源</b>，
 * 与 {@code part.source_type}（制造来源 MAKE/BUY/PHANTOM）同名不同义。
 * 新增代码一律用 {@code PART_SOURCE_TYPE} 区分，不要重命名历史值。
 *
 * <p>★ 继承 {@link BaseAuditEntity} 而不是 {@code BaseEntity}：
 * V1_10 已经给 {@code md_dict} 补上了 created_by / created_at / updated_by / updated_at，
 * 但实体一直挂在 {@code BaseEntity} 上 —— 于是这四个列在库里存在、应用却不写也不读，
 * 等于"谁改了字典"这条审计链是断的。字典是流程的载体（{@code CHANGE_TRANSITION}），
 * 改了它却查不到是谁改的，比改了别的表更危险。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_dict")
public class MdDict extends BaseAuditEntity {

    /** 字典类型，如 MATERIAL / HEAT_TREATMENT / PART_SOURCE_TYPE */
    private String dictType;

    private String dictCode;

    private String dictLabel;

    /** 扩展属性 JSON：标准号 / 屈服强度 / 镀层厚度 / 盐雾小时数等，供 AI 数值推理用 */
    private String extJson;

    private Integer sortOrder;

    private Boolean enabled;

    /**
     * 系统内置（V1_25）。1 = 流程或引擎直接依赖这一行，不可删除、不可停用。
     *
     * <p>典型是 {@code CHANGE_TRANSITION}（审批链）与 {@code CHANGE_IMPACT_STRATEGY}
     * （处置策略分派）—— 它们不是"给用户选的数据"，是流程的载体：
     * 删掉一条 = 审批链断一节，而故障现象会伪装成"这个动作不支持"，
     * 指向不到"是谁把字典项删了"。
     *
     * <p>★ 这个标记必须是<b>数据</b>而不是代码里的一个 {@code Set}：
     * 后者意味着"客户想保护自己的字典项"只能改代码。
     */
    private Boolean isSystem;
}
