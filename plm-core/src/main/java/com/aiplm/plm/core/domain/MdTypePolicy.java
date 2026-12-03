package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 类型策略绑定。对应 {@code md_type_policy} 表。
 *
 * <p>一个类型一套（生命周期模板 + 版本规则 + 编码规则 + 分类）。
 * <b>新增一种物料类型 = 插一行 type_definition + 一行 type_policy，不改一行代码。</b>
 *
 * <p>本表没有 {@code deleted_at} / {@code created_by}，所以不继承 BaseAuditEntity ——
 * 继承它会让 MyBatis-Plus 映射出不存在的列。
 */
@Getter
@Setter
@ToString
@TableName("md_type_policy")
public class MdTypePolicy {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long typeId;

    private Long lifecycleTemplateId;

    private Long versionRuleId;

    private Long numberRuleId;

    private Long classificationId;
}
