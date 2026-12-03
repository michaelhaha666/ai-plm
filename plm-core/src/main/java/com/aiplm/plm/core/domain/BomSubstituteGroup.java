package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 成组替代组头。对应 {@code bom_substitute_group} 表。
 *
 * <p><b>为什么行级替代和全局替代替代不了它</b>：
 * 行级替代说的是「这一行可以换成那个件」，表达不了「必须整组一起换」。
 * 电源模块换型时若只换了其中 3 个件，机器是装不出来的 —— 而系统不会拦，
 * 因为每个件单看都合法。成组替代存在的唯一理由就是挡住这种"半换"。
 *
 * <p>{@code atomicReplace}=1 时不允许拆开换：拆开换的请求要被拒，
 * 而不是"提示一下让用户自己决定"。理由同上 —— 半换的机器在物理上装不出来，
 * 系统如果只是提示，现场一定会有人点"确定"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("bom_substitute_group")
public class BomSubstituteGroup extends BaseAuditEntity {

    /** 对应列 parent_part_revision_id（NOT NULL） */
    private Long parentPartRevisionId;

    /** 对应列 group_code（NOT NULL） */
    private String groupCode;

    /** 对应列 name（NOT NULL） */
    private String name;

    /** 1=必须整组替换，不允许拆开换（NOT NULL） */
    private Boolean atomicReplace;

    /** 仅 RELEASED 参与下游解析（NOT NULL） */
    private String stateCode;
}
