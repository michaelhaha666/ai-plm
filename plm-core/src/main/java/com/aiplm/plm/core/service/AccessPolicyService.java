package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.PolicyDecisionVO;
import com.aiplm.plm.core.dto.PolicyEvalCmd;
import com.aiplm.plm.core.dto.PolicyVO;
import com.aiplm.plm.core.dto.SavePolicyCmd;

import java.util.List;

/**
 * 管控策略引擎（密级 / 水印 / 发放 / 打印 / 下载，共用一张 {@code md_access_policy}）。
 *
 * <p>★ <b>本服务要回答的核心问题不是"哪条策略命中"，而是"此刻到底算不算数"</b>。
 * 这两件事必须分开，否则会出现最糟的一类故障：
 * 运维把水印能力关了、以为水印停了，实际还在打（或反过来）。
 * 所以每次求值都要问三个问题并把答案如实回给调用方：
 * <ol>
 *   <li>能力开着吗？（{@code sys_capability}）没开 → 策略不生效；</li>
 *   <li>运行环境就绪吗？（例如签名要有插件）没就绪 → 说明原因，<b>不抛异常</b>；</li>
 *   <li>条件匹配吗？（{@code condition_json} vs 调用方给的上下文）</li>
 * </ol>
 *
 * <p>★ <b>能力关闭时策略"不生效、不删除"</b>。
 * 这条边界是 P1.5 验收 1 的核心（关水印能力 → 无水印 → 重开即恢复），
 * 也是"配置不该被开关顺手清掉"这个一般性判断的具体体现。
 * 因此返回值里 {@code enabledPolicyCount} 与 {@code hits} 是<b>两个数</b>：
 * 前者说明"配置还在（有几条）"，后者说明"这次真的用上了（哪几条）"。
 * 只回一个空列表，用户会以为策略被删了。
 */
public interface AccessPolicyService {

    /** 全部策略（可按类型过滤）。{@code policyType} 为 null 时返回全部 */
    List<PolicyVO> list(String policyType);

    PolicyVO get(Long id);

    PolicyVO save(SavePolicyCmd cmd);

    PolicyVO update(Long id, SavePolicyCmd cmd);

    void delete(Long id);

    PolicyVO setEnabled(Long id, boolean enabled);

    /**
     * 求值。{@code cmd.context()} 是要匹配的对象上下文，例如
     * {@code {"docCategory":["DRAWING"],"securityLevel":["SECRET"],"state":["RELEASED"]}}。
     *
     * <p>匹配语义：{@code condition_json} 里出现的每个键，其值与上下文对应键的值有交集才算命中。
     * 条件为 {@code null} 或空对象 = <b>无条件命中</b>（兜底策略），这是种子数据里
     * {@code DOC_WM_DEFAULT} / {@code DOC_SEC_DEFAULT} 的用法，必须有明确语义。
     *
     * <p>结果合并：按 {@code priority} 升序依次套用，小者先、先命中者优先；
     * {@code stopOnHit=true} 的策略命中后停止继续匹配（默认行为，见 {@code MdAccessPolicy} 的注释）。
     * 需要叠加（水印 + 密级同时算）时把 {@code stopOnHit} 显式设为 0。
     */
    PolicyDecisionVO evaluate(PolicyEvalCmd cmd);
}
