package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 新建/修改受控策略。
 *
 * <p>{@code conditionJson} / {@code actionJson} 用字符串而不是 Map：
 * 这两块的内容由实现自解释，服务端只做"必须是合法 JSON"的校验。
 * 定义成 Map 会诱导调用方按某个固定结构传，那就等于把策略的语义写死在接口契约里了 ——
 * 而本设计的关键正是"加策略类型不改结构、不改接口"。
 */
public record SavePolicyCmd(

        String policyCode,

        @NotBlank(message = "策略名称不能为空")
        String name,

        @NotBlank(message = "策略类型不能为空")
        @Pattern(regexp = "SECURITY|DISTRIBUTION|PRINT|WATERMARK|DOWNLOAD|ACCESS",
                message = "策略类型取值不合法")
        String policyType,

        String targetScope,

        String conditionJson,

        @NotBlank(message = "动作不能为空")
        String actionJson,

        Integer priority,
        Boolean requireApproval,
        Boolean stopOnHit,
        Boolean enabled,
        String description
) {
}
