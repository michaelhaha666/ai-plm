package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 研发阶段。对应 {@code md_stage} 表；物料的 {@code part.stage_code} 取自这里。
 *
 * <p>与 {@code part_revision.state_code}（生命周期状态 INWORK/RELEASED）是
 * <b>两个不同的维度</b>，这是最容易被混淆的地方：
 * <ul>
 *   <li>{@code stage_code} —— 这个件处于产品开发的哪个阶段（概念/设计/样机/小批/量产），
 *       回答的是"业务上进展到哪了"</li>
 *   <li>{@code state_code} —— 这个版本处于什么受控状态（工作中/审批中/已发布），
 *       回答的是"数据能不能改"</li>
 * </ul>
 * 一个"量产阶段"的物料，其新版本照样可以是"工作中"（正在做工程变更）。
 * 把两者合成一个字段，后续要拆开就得迁移全部历史数据。
 *
 * <p>{@code owner_id / owner_type} 支持"按产品线定制阶段集"（NULL = 全局模板）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_stage")
public class MdStage extends BaseEntity {

    private String stageCode;

    private String name;

    /** 归属产品线/型号；NULL = 全局 */
    private Long ownerId;

    /** LINE / MODEL；NULL = 全局 */
    private String ownerType;

    /** 本阶段可管理的对象类型，逗号分隔 */
    private String managedObjectTypes;

    private String icon;

    private String color;

    private Integer sortOrder;

    /** 建阶段时自动创建的文件夹名列表（JSON 数组） */
    private String defaultFolders;
}
