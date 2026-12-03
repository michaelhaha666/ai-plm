package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * BOM 闭包表。对应 {@code bom_closure} 表。
 *
 * <p>把"祖先-后代"关系物化，用一次写入换掉每次递归。它服务两个最痛的查询：
 * <ol>
 *   <li><b>反查</b>「这个零件被哪些父件用到」—— 走 idx_bc_desc_part（V1.9 补的全局索引）</li>
 *   <li><b>展开</b>「某时刻的完整结构」—— 走 idx_bc_anc</li>
 * </ol>
 *
 * <p>本表<b>无审计列</b>（没有 created_by/created_at）—— 它是纯派生数据，
 * 每次重建都是整体重算，逐行留痕没有意义，只会让重建变慢。
 */
@Getter
@Setter
@ToString
@TableName("bom_closure")
public class BomClosure {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    /** 限定在同一棵 BOM 树内，跨树不混 */
    private Long structureId;

    private Long ancestorPartId;

    private Long descendantPartId;

    /** 1 = 直接子件；>1 = 隔代 */
    private Integer depth;

    /** 行号路径 10/20/30，用于定位 */
    private String pathLine;
}
