package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 物料主数据（对应 Windchill WTPartMaster / docdoku PartMaster）。对应 {@code part} 表。
 *
 * <p>三层版本模型的顶层：{@code part}（物料主数据）→ {@code part_revision}（大版本 A/B/C）
 * → {@code part_iteration}（小版本 A.1/A.2）。属性（材质/重量等）挂在大版本上，不挂这里。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part")
public class Part extends BaseAuditEntity {

    /** 物料编码，由编码规则生成，租户内唯一 */
    private String partNumber;

    private String name;

    /** 软类型，指向 md_type_definition —— 决定表单出现哪些 IBA 字段 */
    private Long typeId;

    /** 归属产品线/型号 */
    private Long containerId;

    /** PRODUCT_LINE / PRODUCT_MODEL / LIBRARY */
    private String containerType;

    private Long classificationId;

    /**
     * 现状系统分类码（自由格式）。供导入、筛选与外部分类映射使用。
     *
     * <p>判据见 docs/12 §7 的"列 vs IBA"规则：它参与**结构校验的递归判断**
     * （BOM 规则 R-31：父件是零件时子件不能再是零件，判定依据就是分类码前缀），
     * 所以要被索引、要被 SQL 引用 → 必须是列。
     */
    private String clsCode;

    /**
     * 种类：PRODUCT / ASSEMBLY / COMPONENT / PART / RAW_MATERIAL。
     *
     * <p>同样是列：BOM 层级校验要沿祖先链递归判断种类组合，
     * 走 IBA 的话每次校验都要 JOIN {@code md_iba_value} 再解析 JSON。
     */
    private String partCategory;

    /**
     * 图号（CAD 标题栏里的图号，ERP 按它检索）。
     *
     * <p>与被外部系统按索引检索的场景绑定 → 列。走 IBA 就要求 ERP 先读 IBA 再过滤，
     * 而 IBA 的检索投影是 {@code value_text}，跨系统对接方不会愿意理解这套约定。
     */
    private String drawingNo;

    /** 生产图号（APS 排产检索键）。理由同 {@link #drawingNo} */
    private String prodDrawingNo;

    // ------------------------------------------------------------------
    // 材质 / 表面处理 / 热处理的「文本 + 字典 id」双列
    //
    // 为什么同一件事存两份：文本列给人看也用于模糊搜索（用户会输入"45"、
    // "45#钢"、"45钢"），字典 id 列给统计与约束用（"按材质分组"必须能聚合，
    // 靠文本聚不出来）。这是 V1.1 定下的形状。
    //
    // ⚠️ 已知待办（docs/13 §11 E1 / docs/12 §6.3 T1）：这两列目前只有列，
    //    写入通道还没打通 —— 材质值的权威来源是 IBA（md_iba_value），
    //    这三组列需要与之一同写入，否则"按材质分组"拿到的是空。
    //    方案已定（写入时同步，走 IbaValueService 单一通道），实施排在 P2 之后。
    //    在此之前**不要**在业务代码里单独写这几列，会造出第二个真相来源。
    // ------------------------------------------------------------------

    private String materialText;

    private Long materialId;

    private String surfaceText;

    private Long surfaceId;

    private String heatTreatmentText;

    private Long heatTreatmentId;

    private Long folderId;

    /** 研发阶段：概念/设计/样机/小批/量产（与生命周期状态是两个维度） */
    private String stageCode;

    /** 基本计量单位，取自 md_unit */
    private String unit;

    /** MAKE=自制 / BUY=外购 / PHANTOM=虚拟件。注意与 md_dict 的 SOURCE_TYPE（变更来源）区别 */
    private String sourceType;

    /**
     * 被哪个物料替代（变号产生的新物料 id）；NULL = 未被替代。
     *
     * <p>★ 变号（RENUMBER）之后旧号是要被判废的。没有这列，
     * 拿着旧图纸来问"这个号现在还用吗"只能回答"不知道" ——
     * 而这恰恰是现场最常问的问题。
     */
    private Long supersededBy;

    /**
     * 可用性：AVAILABLE 可用 / SHORTAGE 短缺 / BLOCKED 停用待替。
     *
     * <p>★ <b>它是"采购的结论"，不是"库存的数量"</b>：库存归 ERP（S3 签字），
     * PLM 拿不到实时数，也不该去拿 —— 一旦 PLM 显示"还有 20 个"而 ERP 说已经发完了，
     * 两边的信任就都没了。这里记的是"这批料买不到了"这类<b>需要影响设计决策</b>的结论，
     * 由采购手工维护，替代件推荐按它排序（UC-BOM-05 AC-4）。
     */
    private String availability;

    private Boolean isStd;

    private String thumbnail;

    private String description;
}
