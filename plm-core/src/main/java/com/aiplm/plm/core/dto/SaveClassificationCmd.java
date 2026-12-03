package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 新增/修改分类。
 *
 * <p>{@code id} 为空 = 新增；非空 = 修改（含移动 —— 改 {@code parentId} 就是移动，
 * 移动会触发整棵子树路径重写与防环校验）。
 *
 * <p>★ <b>为什么"移动"不单独做一个接口</b>：移动与改名字在用户看来都是"编辑分类"，
 * 分成两个接口后前端要判断"这次算改还是算移"，而判断错了的后果是
 * 路径没重写（子树查询静默返回空）。让 parentId 参与统一的 save，
 * 重写只在一处发生。
 */
public record SaveClassificationCmd(
        String id,
        @NotBlank(message = "分类编码不能为空")
        String clsCode,
        @NotBlank(message = "分类名称不能为空")
        String name,
        /** null = 根节点 */
        String parentId,
        String identifier,
        Integer sortOrder
) {
}
