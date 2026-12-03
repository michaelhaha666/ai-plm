package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 改一行 BOM。
 *
 * <p>刻意<b>不含</b> {@code childPartId}：换子件等于"删一行 + 加一行"，
 * 语义上是一次结构变更。允许就地换件会让"这行是什么时候换成另一个件的"
 * 在审计上消失（变更影响分析要能回答它）。
 * 要换件请删了重加 —— 动作更笨，但留痕完整。
 *
 * <p>{@code null} 字段表示"不改这一项"，而不是"置空"。要清空请传空字符串。
 * 这是刻意的：前端表单只回传用户动过的字段，把 null 当置空会把没动过的字段一起清掉。
 */
public record UpdateBomLineCmd(

        @DecimalMin(value = "0", message = "用量不能为负")
        BigDecimal quantity,

        @Size(max = 30)
        String unit,

        @Size(max = 500)
        String findNumber,

        @Size(max = 30)
        String referenceDesignatorType,

        Boolean optional,

        Boolean phantom,

        /** 非空 = 把引用从"跟随最新"改成"锁定到该大版本"，或反之（传 0 表示解除锁定） */
        Long childRevisionId,

        @Size(max = 500)
        String remark
) {
}
