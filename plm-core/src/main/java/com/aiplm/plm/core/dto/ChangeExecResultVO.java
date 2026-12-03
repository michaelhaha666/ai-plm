package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * UC-CHG-04 批量执行的结果。
 *
 * @param revised   被执行升版的对象（含父件反查带出来的）
 * @param obsolete  被判废的对象
 * @param renumbered 变号产生的新编码
 * @param skipped   被跳过的（NO_CHANGE / REDLINE）
 * @param parentRevised 因"子件被改"而被反查出来一并升版的父件 ——
 *                       ★ 单独一列：它是<b>系统算出来的连带影响</b>，
 *                       与用户清单里的项不是一回事。混在 revised 里，
 *                       用户就以为自己评估过这些父件。
 */
public record ChangeExecResultVO(
        Long changeId,
        String changeNo,
        String stateCode,
        List<String> revised,
        List<String> obsolete,
        List<String> renumbered,
        List<String> skipped,
        List<String> parentRevised
) {
}
