package com.aiplm.plm.core.dto;

import java.util.List;
import java.util.Map;

/**
 * 策略求值结果。
 *
 * <p>★ 一定要回 {@code hits}（命中的全部策略）而不只回合成的 {@code mergedAction}：
 * "为什么我的文档带了水印"这个问题，答案可能是三条策略叠加的结果。
 * 只回最终动作，运维只能在几十条策略里靠猜。
 *
 * <p>同理 {@code unmatched} 也很重要：策略配了但没命中，与"根本没配"要能分开，
 * 否则漏配会表现为"功能没生效"，排查方向完全错误。
 */
public record PolicyDecisionVO(
        String policyType,
        String targetScope,
        /** 按 priority 升序的命中清单 */
        List<Hit> hits,
        /** 合成后的动作（后面的覆盖前面的，除非 stopOnHit 提前终止） */
        Map<String, Object> mergedAction,
        Boolean requireApproval,
        /** 是否因 stopOnHit 提前终止 */
        Boolean stoppedEarly,
        /** 该类型下启用态的策略总数，用于区分"没命中"与"没配置"。不随上下文变化 */
        Integer enabledPolicyCount,
        /**
         * 因为所属能力关闭（或该能力的运行环境缺失）而**暂停**的策略条数。
         *
         * <p>与 {@link #enabledPolicyCount} 是两个问题：那个答"配置还在不在"，
         * 这个答"有几条被开关按住了"。以前这个数字只存在于 notes 的中文串里，
         * 调用方（前端、AI 助手）拿不到可编程的值，只能去解析中文 —— 那不是接口。
         */
        Integer pausedPolicyCount,
        List<String> notes
) {
    /**
     * 一条命中。
     *
     * @param action 该条策略的动作，让前端能显示"这一项是哪个策略给的"
     */
    public record Hit(
            Long policyId,
            String policyCode,
            String name,
            Integer priority,
            Boolean requireApproval,
            Boolean stopOnHit,
            Map<String, Object> action
    ) {
    }
}
