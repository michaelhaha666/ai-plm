package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.Map;

/**
 * 创建物料的入参。
 *
 * <p>刻意<b>没有</b> {@code partNumber} 字段 —— 物料编码由系统按编码规则取号，
 * 不允许客户端传入。让前端传编码是"绕过编码规则"的常见入口，
 * 一旦编码被外部写入，后续所有依赖编码语义的规则（模板里的前缀条件等）都会失效。
 */
public record CreatePartCmd(

        @NotBlank(message = "物料名称不能为空")
        @Size(max = 200, message = "物料名称不能超过 200 字")
        String name,

        @NotNull(message = "物料类型不能为空")
        Long typeId,

        /**
         * 分类。既决定 IBA 该填什么（软类型），也决定用哪条编码规则 ——
         * 后者正是之前缺的一环：分类参加了对象建模，却完全没参加取号。
         */
        Long classificationId,

        @Size(max = 30)
        String unit,

        /** MAKE / BUY / PHANTOM，为空时默认 MAKE */
        String sourceType,

        String stageCode,

        Long containerId,

        String containerType,

        @Size(max = 1000)
        String description,

        /**
         * 动态属性值，key = iba_code。
         *
         * <p>用 Map 而不是固定字段：字段集合由"软类型挂了哪些 IBA"决定，
         * 属于<b>数据</b>。定义成接口字段就等于把客户的字段清单焊死在代码里。
         * 允许为 null（先建号、后补属性）。
         */
        Map<String, Object> attributes
) {
}
