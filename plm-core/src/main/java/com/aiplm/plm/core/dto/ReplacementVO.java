package com.aiplm.plm.core.dto;

/**
 * 变号的替代指向（UC-CHG-07 AC-4）。
 *
 * <p>★ 为什么这个信息由<b>变更域</b>提供，而不是在 part 表上加一个
 * {@code replaced_by_part_id} 列：
 * "被替代"是<b>变更的结论</b>，不是物料的固有属性。
 * 在 part 上落列就等于把变更的历史焊进主数据 —— 同一个件被变号两次时，
 * 那一列只留得下最后一次，前面那次从此不可考。
 */
public record ReplacementVO(
        Long oldTargetId,
        String oldNumber,
        Long newTargetId,
        String newNumber,
        Long changeId,
        String changeNo
) {
}
