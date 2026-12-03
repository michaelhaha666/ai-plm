package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 类型 ←→ 属性 分配。对应 {@code md_type_iba} 表。
 *
 * <p>这张表是"软类型决定表单长什么样"的答案：新建物料时按 {@code type_id} 查出
 * 它挂了哪些 IBA，前端就渲染出哪些字段。
 *
 * <p>{@code required} / {@code searchable} / {@code default_value} <b>在这里可以覆写</b>
 * {@code md_iba} 上的同名定义 —— 同一个"材质"属性，挂在机械件上可能必填、
 * 挂在标准件上可以选填。取值优先级：md_type_iba 非空 → md_iba → 空。
 */
@Getter
@Setter
@ToString
@TableName("md_type_iba")
public class MdTypeIba {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long typeId;

    private Long ibaId;

    private Boolean required;

    private Boolean searchable;

    private String defaultValue;

    private Integer sortOrder;

    private LocalDateTime createdAt;
}
