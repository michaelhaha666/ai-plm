package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.CapabilityOverviewVO;
import com.aiplm.plm.core.dto.CapabilityVO;

import java.util.List;
import java.util.Set;

/**
 * 能力开关（"做 / 不做 / 预留"的唯一落点）。
 *
 * <p><b>为什么要有它，而不是在代码里写 if</b>：
 * "工艺做不做""3D 预览做不做""密级管控进不进 P1"这类问题，如果落成代码分支，
 * 每次改主意都要改代码、发版、回归。落成一行配置后，改主意 = UPDATE 一行。
 *
 * <p><b>三态语义（本接口的核心）</b>：
 * <ul>
 *   <li>{@code <b>GA</b>} 已实现：开关只决定"这个租户用不用"</li>
 *   <li>{@code <b>BETA</b>} 试验：同上，但提示使用者"可能变"</li>
 *   <li>{@code <b>RESERVED</b>} 预留：表结构、扩展点、配置位都在，
 *       <b>只是代码路径未启用</b>。它恒不可启用（{@code enable()} 会拒），
 *       但必须在 {@code list()} 里出现 —— 因为"预留了什么"是产品能力，要能被看见。</li>
 * </ul>
 * 特别注意区分 <b>RESERVED（预留）</b> 与 <b>不登记（明确不做）</b>：
 * 低代码平台属于后者，根本不进这张表。给"不做"的东西登记一个 RESERVED，
 * 是自我安慰式预留，会让路线图变糊。
 */
public interface CapabilityService {

    List<CapabilityVO> list();

    CapabilityVO get(String capCode);

    /**
     * 启用/停用。
     *
     * <p>启用前会校验依赖：{@code depends_on} 里的每个能力都必须存在且已启用，
     * 否则抛 {@code CAPABILITY_BLOCKED} 并列出缺哪个。
     * 不校验的话，会出现"开了功能但底层没开"的半可用状态。
     */
    CapabilityVO enable(String capCode, boolean enabled);

    /**
     * 判断某能力此刻是否真正生效。
     *
     * <p>这是业务代码<b>唯一</b>该调用的判定入口。三态合一在这里完成：
     * {@code enabled && maturity != RESERVED && 依赖全部启用}。
     * 业务代码不要自己去读 {@code sys_capability.enabled} —— 那会漏掉依赖与预留两层。
     */
    boolean isEffective(String capCode);

    /** 批量判定，给列表类接口用（一次查完，避免逐个能力各查一次） */
    Set<String> effectiveCodes();

    /**
     * 生效则放行，否则抛 {@code CAPABILITY_DISABLED} / {@code CAPABILITY_BLOCKED}。
     *
     * <p>给它存在的理由：只回 boolean 会诱导调用方写成
     * {@code if (!cap.isEffective(x)) return null;}，于是"因为能力没开所以没数据"
     * 与"真的没数据"在接口上分不清 —— 这正是 PLM-MCP 设计中
     * "模型会谎报数据不存在"要避免的那类问题。
     */
    void requireEffective(String capCode);

    /**
     * 能力"已启用但跑不起来"的原因；可用时返回 {@code null}。
     *
     * <p>与 {@link #requireEffective} 的分工：
     * <ul>
     *   <li>{@code requireEffective} —— 用于<b>必须能跑</b>的路径，跑不了就中断（抛异常）；</li>
     *   <li>本方法 —— 用于<b>应该优雅降级</b>的路径：把原因拼进返回体告诉用户
     *       （"未配置签名提供者"），页面照常打开。</li>
     * </ul>
     * 验收 2 要求"启用电子签章但没签名插件时提示而不是抛异常"，
     * 靠的就是这里 —— 页面不该因为少装一个插件而 500。
     */
    String runtimeBlockReason(String capCode);

    /** 总览：登记数 / GA / BETA / RESERVED / 生效数 + 预留清单 */
    CapabilityOverviewVO overview();
}
