package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 创建一棵 BOM 结构（头）。
 *
 * <p>同一父件大版本 + 同一视图只能有一棵 —— 由 {@code uk_bom_struct} 兜底。
 * 所以这个接口的语义是"打开/初始化某个视图的 BOM"，重复调用应当返回已存在的那个，
 * 而不是报错（前端"切到制造视图"时会无条件调它）。
 */
public record CreateStructureCmd(

        @NotNull(message = "父件大版本不能为空")
        Long parentPartRevisionId,

        @NotBlank(message = "视图不能为空")
        String viewCode,

        /** MANUAL / CAD_IMPORT / ERP_SYNC / COPY_FROM，默认 MANUAL */
        String source,

        String sourceRef,

        /**
         * 站点 / 工厂；空 = {@code *}（通用）。
         *
         * <p>★ 与 viewCode 一起决定"这是哪一棵 BOM"：
         * 同一个父件大版本可以并行存在「DESIGN/*」「MANUFACTURE/SH」「MANUFACTURE/NJ」。
         * 这是多站点 MBOM 变体的<b>唯一键维度</b>，不是可选的描述字段。
         */
        String siteCode,

        /**
         * 产线；空 = {@code *}（该站点下全产线通用）。
         *
         * <p>解析优先级：产线级变体 &gt; 站点级变体 &gt; 通用。
         * 于是"2 线用替代件、其余按站点默认"这种安排不需要复制整棵树。
         */
        String lineCode
) {
}
