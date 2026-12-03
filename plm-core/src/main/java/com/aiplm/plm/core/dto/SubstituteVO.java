package com.aiplm.plm.core.dto;

import java.math.BigDecimal;

/**
 * 替代件（三种替代之一）。
 *
 * <p>{@code substituteKind} 区分 P2 交付里的三种替代 —— 它们<b>不是同一件事</b>，
 * 所以放在一个 VO 里但要显式标出来：
 * <ul>
 *   <li>{@code LINE} —— 行级（局部）：只在父件这一行的上下文内有效。同一颗轴承装在
 *       减速箱上可以换，装在主轴箱上不能换时，必须用行级。</li>
 *   <li>{@code GLOBAL} —— 全局：挂在物料主数据上，任何 BOM 遇到这两个件都可以互替。
 *       适合"螺钉 M6×20 与 M6×22 可互代"这种与装配位置无关的。</li>
 *   <li>{@code GROUP} —— 成组：一组件整体替换另一组（电源模块换型，配套 5 个件必须一起换）。
 *       用行级或全局都表达不了"必须整组一起换"这个约束。</li>
 * </ul>
 * 前端要按 kind 显示不同的编辑入口，所以必须有这一列。把三种硬塞进一种模型，
 * 会在客户问"为什么电源模块能只换一半"时回答不了。
 */
public record SubstituteVO(
        Long id,
        String substituteKind,
        /** LINE 时非空 */
        Long bomLineId,
        /** GROUP 时非空：组头 id */
        Long groupId,
        String groupCode,
        String groupName,
        /** GROUP 时：SOURCE=原料侧 / SUBSTITUTE=替代侧 */
        String memberSide,
        Long substitutePartId,
        String substitutePartNumber,
        String substitutePartName,
        String substitutePartUnit,
        /** EQUIVALENT / PARTIAL / COMPLETE / SUBSTITUTE */
        String substituteType,
        BigDecimal quantity,
        String unit,
        Integer priority,
        Boolean enabled,
        String remark,
        /**
         * GLOBAL 且为单向替代时的<b>被替代方（旧料）</b>；其余情况为 null。
         *
         * <p>有了它，"这一条能不能在当下这个方向上使用"才是可判定的 ——
         * 否则单向替代只能靠两个 id 的大小猜，而那个猜测是随机的。
         */
        Long sourcePartId,
        /**
         * 替代件自身的可用性（AVAILABLE / SHORTAGE / BLOCKED）。
         *
         * <p>缺了它，"这一行还能用什么"只能按 priority 排，
         * 而 priority 说的是"工艺上更合适"，不是"现在买得到"。
         * 把一个同样短缺的件排在第一位，等于把缺料问题原样还给了车间。
         */
        String availability,
        /**
         * 为什么推荐它（人读）。只在"主件不可用"的推荐里有值 ——
         * 主件好好的时候推荐替代件是噪声，不该有理由，也不该有推荐。
         */
        String recommendNote
) {
}
