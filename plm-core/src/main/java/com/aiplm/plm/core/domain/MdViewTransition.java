package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 视图转换规则。对应 {@code md_view_transition} 表。
 *
 * <p><b>"设计BOM → 制造BOM 要剔除虚拟件"是一条数据，不是转换服务里的一行 if。</b>
 * 这条规则活在 {@code copyRulesJson} 里（V1_2 起细化为
 * transform_policy / auto_create / copy_rules_json 三列）。
 * 客户改主意说"虚拟件也要带过去"= 改 JSON，不发版。
 */
@Getter
@Setter
@ToString
@TableName("md_view_transition")
public class MdViewTransition {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String fromViewCode;

    private String toViewCode;

    /** 要求源视图处于该生命周期状态才允许转换 */
    private String conditionStatus;

    /** 仅允许对最新版本做转换 */
    private Boolean conditionViewLatest;

    /** COPY_BOM 原样复制 / DERIVE_BOM 按规则派生 / MANUAL 人工搭建 */
    private String transformPolicy;

    /** 转换时是否自动创建目标视图的结构 */
    private Boolean autoCreate;

    /** 派生规则 JSON {"mapFields":[...],"excludeSourceType":["PHANTOM"],...} */
    private String copyRulesJson;

    private Integer sortOrder;

    private Boolean enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
