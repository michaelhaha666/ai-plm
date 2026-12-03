package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * 建立/修改全局替代关系。
 *
 * <p>★ <b>两个物料的先后顺序没有语义</b>：{@code part_alternate} 存的是
 * {@code (min(a,b), max(a,b))} 的<b>有序对</b>，只是为了让
 * "A 可替 B" 与 "B 可替 A" 在库里只有一行。所以传 (a,b) 与 (b,a) 完全等价，
 * 接口不该要求调用方关心谁在前。
 *
 * <p><b>方向性由 {@code alternateType} 表达，不由存储顺序表达</b>：
 * EQUIVALENT 双向可用；SUBSTITUTE/UPGRADE 是"新料替旧料"，
 * 此时调用方应当把新料放在 {@code newPartId}、旧料放在 {@code oldPartId}，
 * 这两个字段名才有语义 —— 用 {@code partA}/{@code partB} 这种中性命名，
 * 写单向替代的人只能靠注释猜顺序。
 */
public record SaveAlternateCmd(
        String id,
        /** 单向替代时的"新料"；等同替代时两字段顺序无意义 */
        @NotNull(message = "必须指定物料")
        String newPartId,
        /** 单向替代时的"旧料" */
        @NotNull(message = "必须指定被替代物料")
        String oldPartId,
        /** EQUIVALENT / SUBSTITUTE / UPGRADE；缺省 EQUIVALENT */
        String alternateType,
        /** 替代当量：1 个旧料 = 几个新料；缺省 1 */
        BigDecimal alternateQuantity,
        String remark
) {
}
