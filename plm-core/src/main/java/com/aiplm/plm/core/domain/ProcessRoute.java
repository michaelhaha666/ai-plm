package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 工艺路线。对应 {@code process_route} 表。
 *
 * <p><b>为什么挂 {@code part_revision_id} 而不是 {@code part_id}</b>：
 * A 版还在产线上跑，B 版改了个孔。如果路线挂物料，B 版一出生就会把 A 版的工艺
 * 一起"继承"过去，车间按改后的工艺加工 A 版的在制品 —— 这是最典型的批量报废场景。
 * 挂大版本之后，B 版需要工艺主管**显式**确认要不要跟随（docs/31 UC-PR-06 AC-5），
 * 而 A 版路线原封不动。
 *
 * <p><b>为什么 {@code route_type} 和 {@code site_code} 现在就在</b>：
 * 一个 EBOM 对应多套 MBOM 是离散制造的常态（不同厂设备不同、外协范围不同）。
 * 等第二个厂真的出现再回来加，改的就不是一列而是一整套数据模型。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_route")
public class ProcessRoute extends BaseAuditEntity {

    private Long partId;

    /** 挂大版本：A 版工艺不受 B 版影响 */
    private Long partRevisionId;

    private String routeCode;

    private String routeName;

    /** MAIN / REWORK / PROTO / ALT */
    private String routeType;

    /** 站点/产线；{@code *} = 未分站点（NOT NULL + 默认值才能让唯一约束真的生效） */
    private String siteCode;

    /** 与物料同构：INWORK / UNDER_REVIEW / RELEASED / OBSOLETE / ARCHIVED */
    private String stateCode;

    private Long lifecycleTemplateId;

    /** 路线自身版本 R1/R2…，与物料大版本 A/B 是两件事 */
    private String versionLabel;

    /** 下发幂等指纹 */
    private String contentHash;

    private java.time.LocalDateTime publishedAt;

    /** 生成它的 EBOM 结构，持续同步的锚点（口径 6） */
    private Long sourceEbomStructureId;

    private String remark;
}
