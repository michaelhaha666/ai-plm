package com.aiplm.plm.core.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 拖拉排序后的期望顺序。
 *
 * <p><b>为什么整表给出顺序，而不是"把 A 移到 B 之后"</b>：
 * 前者是幂等的 —— 同样的请求发两次结果一样；后者在网络重试下会移两次。
 * 拖拉排序这个交互天生容易重复触发（用户拖完手抖再拖一下），
 * 让它幂等比省一次请求重要得多。
 *
 * <p>只重排 {@code lineIds} 里给出的行：没给的行不动。
 * 这样"只拖了一层"不会顺带改动别的层级的行号。
 */
public record ReorderLinesCmd(

        @NotEmpty(message = "顺序列表不能为空")
        List<Long> lineIds
) {
}
