package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 两个小版本的属性对比结果。对应验收标准第 3 条里的"可对比"。
 *
 * <p>为什么做成独立的对比接口而不是让前端拉两次详情自己 diff：
 * "哪些算变化"需要知道属性的类型语义（数值 1 与 1.0 应视为相同、
 * 空串与 null 应视为相同）。把这些判断放前端，会随每个页面各写一份而漂移。
 */
public record VersionCompareVO(
        /** 左（旧）版本，如 A.1 */
        String leftVersion,
        /** 右（新）版本，如 A.2 */
        String rightVersion,
        List<AttributeDiffVO> diffs,
        /** 有变化的属性条数，便于前端直接展示"3 项变化" */
        int changedCount
) {
    /**
     * 单个属性的对比结果。
     *
     * @param left  左版本的值（展示用文本）
     * @param right 右版本的值（展示用文本）
     */
    public record AttributeDiffVO(
            String ibaCode,
            String name,
            String dataType,
            String left,
            String right,
            /** 仅一侧有值也算变化；两侧都空不算 */
            boolean changed,
            /** LEFT_ONLY / RIGHT_ONLY / BOTH / NONE */
            String presence
    ) {
    }
}
