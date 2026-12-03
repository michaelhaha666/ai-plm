package com.aiplm.plm.core.dto;

import java.util.List;

/**
 * 父件批量升版的提交。
 *
 * <p>★ {@code parentIds} 必须是<b>人勾过的</b>：预览给的是机器算的清单，
 * 提交只接受人确认过的子集。允许"全选提交"就等于把预览这一层白做。
 */
public record ParentReviseCmd(
        List<String> parentIds,
        /** 是否把父件的 BOM 带到新版本（默认 true：不带的话反查会整个断掉） */
        Boolean carryBom,
        String remark
) {
}
