package com.aiplm.plm.core.dto;

import java.math.BigDecimal;

/**
 * 替代关系（全局 / 成组合并视图）。
 *
 * <p>★ <b>{@code otherPartId} 是"相对于查询起点的另一方"</b>，不是"被替代方"。
 * 全局替代存的是<b>对称有序对</b>（{@code part_alternate} 只有 low/high，没有方向），
 * 所以"谁替谁"在存储层根本不存在。接口必须明确给出"你问的这个物料的另一方是谁"，
 * 否则前端只能拿两个 id 去猜哪个是自己 —— 而两个 id 都是数字，猜错不报错。
 *
 * <p><b>{@code bidirectional}</b> 来自字典 {@code ALTERNATE_TYPE.ext_json}：
 * 单向替代（SUBSTITUTE/UPGRADE）反向使用会把停产旧料领回产线，
 * 所以"能不能反着用"必须由数据说，不能由 UI 默认。
 *
 * <p>{@code scope} 区分 GLOBAL（物料主数据级）与 GROUP（成组替代，只在某父件版本下有效）——
 * 两者的删除入口不同（前者去物料页，后者去 BOM 页），前端靠它决定"能不能在这删"。
 */
public record AlternateVO(
        String id,
        /** 相对于查询起点的另一方物料 */
        String otherPartId,
        String otherPartNumber,
        String otherPartName,
        /** EQUIVALENT / SUBSTITUTE / UPGRADE */
        String alternateType,
        String alternateTypeName,
        /** 替代当量：1 个原物料 = 几个替代料 */
        BigDecimal alternateQuantity,
        Boolean enabled,
        /** 是否可反向使用（来自字典 ext_json.bidirectional） */
        Boolean bidirectional,
        /**
         * 单向替代时的<b>被替代方（旧料）</b>；双向替代为 null。
         *
         * <p>★ 有了它，"这条关系在当下这个方向能不能用"才是可判定的。
         * 否则单向替代只能靠两个 id 的大小猜 —— 而那个猜测是随机的，
         * 猜错的后果是把已停产的旧料领回产线（台账上只显示"用了替代料"）。
         */
        String sourcePartId,
        String remark,
        /** GLOBAL = 物料主数据级；GROUP = 成组替代 */
        String scope,
        /** GROUP 时的组编码与所属父件版本 */
        String groupCode,
        String parentPartRevisionId
) {
}
