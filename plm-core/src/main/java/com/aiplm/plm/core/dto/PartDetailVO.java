package com.aiplm.plm.core.dto;

import com.aiplm.plm.core.domain.PartRevision;

import java.util.List;

/**
 * 物料详情。把三层版本模型整体返回：头部是主数据，中间是当前大版本，
 * 尾部是该大版本下的全部小版本历史（检入一次多一条），每个小版本带自己的属性值。
 *
 * <p>{@code fields} 是该类型应显示的字段定义，{@code currentAttributes} 是最新小版本的属性值。
 * 前端"编辑属性"表单 = 用 fields 画控件 + 用 currentAttributes 填当前值，
 * 两者都由后端下发，前端不硬编码任何字段名。
 */
public record PartDetailVO(
        PartVO header,
        PartRevision currentRevision,
        List<IterationVO> iterations,
        /** 该类型定义的全部字段（来自 md_type_iba）*/
        List<TypeFieldVO> fields,
        /** 最新小版本的属性值，供编辑表单回填 */
        List<IbaValueVO> currentAttributes
) {
}
