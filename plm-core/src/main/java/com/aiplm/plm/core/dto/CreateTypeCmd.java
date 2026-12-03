package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建软类型。
 *
 * <p>{@code numberRuleId / lifecycleTemplateId / versionRuleId} 可空 ——
 * 但<b>一旦为空，该类型下就建不出物料</b>（PartService.create 会明确报
 * "类型未绑定策略"）。刻意不在这里偷偷取默认值：把"策略没配"变成静默的默认行为，
 * 会让客户以为配好了，直到取号取出一批语义错误的编码才发现。
 */
public record CreateTypeCmd(
        @NotBlank(message = "类型编码不能为空")
        @Size(max = 50)
        String typeCode,

        @NotBlank(message = "类型名称不能为空")
        @Size(max = 100)
        String name,

        /** SOFT = 软类型（客户可自定义）/ OOTB = 内置。默认 SOFT */
        String typeKind,

        @Size(max = 500)
        String description,

        /** 编码规则；为空则该类型不能取号 */
        Long numberRuleId,

        /** 生命周期模板；为空则该类型不能初始化状态 */
        Long lifecycleTemplateId,

        /** 大版本规则 */
        Long versionRuleId
) {
}
