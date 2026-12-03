package com.aiplm.plm.core.dto;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 导入预览里的一棵树（还没落库）。
 *
 * <p>为什么预览要返回树而不是只返回"错误列表"：
 * 300 行的多级 BOM 里，"树结构对不对"和"字段对不对"是两个独立的问题。
 * 只给错误列表，用户改完字段后仍然不知道层级是不是挂对了 ——
 * 而层级挂错的后果比字段填错严重得多（备料会漏整棵子树）。
 *
 * <p>{@code rowNo} 保留 Excel 原行号，用户能回到源文件那一行去改。
 */
public record ImportTreeNodeVO(
        Integer rowNo,
        Integer depth,
        Long parentPartId,
        String parentPartNumber,
        Long partId,
        String partNumber,
        String partName,
        String clsCode,
        String partCategory,
        BigDecimal quantity,
        String unit,
        String lineNumber,
        /** 该行是否有 ERROR（前端把这一枝标红） */
        Boolean hasError,
        /** 这行是不是"结构上认出来的新父件"——导入里父件可能自己也是新增件 */
        Boolean createdAsParent
) implements Serializable {
}
