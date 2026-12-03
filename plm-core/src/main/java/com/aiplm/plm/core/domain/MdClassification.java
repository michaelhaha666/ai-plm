package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 产品与物料分类树。
 *
 * <p><b>分类不是"给物料打个标签"，而是把主数据切成可治理的片</b>：
 * 查重口径、编码规则分组、IBA 必填项、通用件认定阈值，客户给的规则几乎都是
 * "按分类分别定"的。所以它必须有树形（大类→中类→小类）而不能是一维字典，
 * 否则"紧固件按国标查重、钣金件按图号查重"这种最常见的诉求无法表达。
 *
 * <p>★ <b>{@code clsPath} 是路径枚举而不是每次递归查询</b>：
 * 形如 {@code /1001/1002/}。"这个分类下（含子孙）有多少物料"是列表页每行都要问的问题，
 * 用递归查询等于把 N+1 焊死在读侧；用 {@code LIKE '/1001/%'} 一次命中。
 *
 * <p>代价是<b>移动节点必须同步重写整棵子树的路径</b>，而且必须<b>实时防环</b> ——
 * 把父节点移到自己的子孙下会造出一条永远走不到根的路径，
 * 此后所有子树查询返回空而<b>不报错</b>（这是最难查的一类故障：
 * 数据还在、界面空白）。防环的落点在 Service 层，见
 * {@code ClassificationServiceImpl#assertNoCycle}。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_classification")
public class MdClassification extends BaseAuditEntity {

    /** 分类编码（租户内唯一，含软删维度） */
    private String clsCode;

    private String name;

    /** 根节点为 null */
    private Long parentId;

    /** 路径枚举 {@code /id/id/}，子树查询靠它 */
    private String clsPath;

    /** API 路由标识：外部系统按它定位分类，比按 id 稳定 */
    private String identifier;

    private Integer sortOrder;
}
