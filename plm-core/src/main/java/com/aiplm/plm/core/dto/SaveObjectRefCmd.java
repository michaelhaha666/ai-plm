package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 新建跨域引用。
 *
 * <p>{@code ownerType} + {@code ownerId} 指向本地对象（BOM_LINE / PART_REVISION / …），
 * {@code domainCode} + {@code refType} + {@code refCode} 指向外部对象。
 * 唯一索引 {@code uk_obj_ref} 保证"同一对象对同一外部对象只挂一次"——
 * 重复挂会被拒（P1.5 验收第 4 条要求的行为）。
 *
 * <p>服务端会校验 {@code domainCode} 已在 {@code sys_ref_domain} 登记：
 * 未登记就允许写，等于把"域"这个概念架空，将来接第二个域时又得回来补数据。
 */
public record SaveObjectRefCmd(

        @NotBlank(message = "挂载方类型不能为空")
        String ownerType,

        @NotNull(message = "挂载方 id 不能为空")
        Long ownerId,

        @NotBlank(message = "外部域不能为空")
        String domainCode,

        @NotBlank(message = "被引用对象类型不能为空")
        String refType,

        @NotBlank(message = "被引用对象编码不能为空")
        String refCode,

        String refName,
        String refRevision,
        String refUrl,
        Boolean isPrimary,
        Integer sortOrder,
        String remark
) {
}
