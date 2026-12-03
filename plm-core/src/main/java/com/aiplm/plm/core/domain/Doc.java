package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 文档主数据（不随版本变）。对应 {@code doc} 表。图号、名称、类别、所在目录在这里；文件挂在小版本上。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc")
public class Doc extends BaseAuditEntity {

    private String docNumber;

    private String name;

    /** 软类型：工程图纸 2021 / 规格书 2022 */
    private Long typeId;

    private Long containerId;

    private String containerType;

    private Long classificationId;

    private Long folderId;

    private String stageCode;

    /** DRAWING / SPEC / REPORT / MANUAL … */
    private String docCategory;

    /** 密级 → md_dict(SECURITY_LEVEL)。UC-DOC-04 才启用判定，本轮只存 */
    private String securityLevelCode;

    /**
     * 这个密级是<b>谁定的</b>：{@code POLICY} = 新建时按策略自动定级，
     * {@code MANUAL} = 人工设定（含走变更单的降密）。NULL = 更早期的存量数据，按人工算。
     *
     * <p>为什么要单独存一列，而不是把自动定级的结论直接写成"文档级密级"了事：
     * 密级界面上必须回答"这份文档的密级是哪来的"（{@code DocSecurityVO#source}）。
     * 落库之后两者在库里长得一模一样，不记来源就只能统一报"文档主数据"——
     * 于是用户看到"我从没设过，系统却说是文档主数据上写的"，唯一能给的答案是"你记错了"。
     */
    private String securityLevelSource;

    private String description;
}
