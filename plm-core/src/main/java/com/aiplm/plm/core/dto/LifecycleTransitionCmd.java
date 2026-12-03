package com.aiplm.plm.core.dto;

/**
 * 生命周期转换（状态流转边）的入参。
 *
 * <p>★ 一条转换 = 允许从 {@code fromStateCode} 走到 {@code toStateCode}。
 * <b>没有登记的转换一律拒绝</b> —— 这正是"可配置审批链"在对象状态上的同一套思路：
 * 谁有资格走（{@code requiredRoleId}）、走的时候要不要走流程（{@code processKey}），
 * 全是这一行数据，不是代码里的 if。
 *
 * <p><b>为什么没有工作流引擎也能用</b>：{@code processKey} 是给将来接流程引擎留的位，
 * 本轮为空表示"有角色就能直接转"，不为空则由流程引擎接管。
 * 这样"现在能用"与"将来接引擎"不冲突 —— 而不是先做一个假的引擎。
 */
public record LifecycleTransitionCmd(
        String fromStateCode,
        String toStateCode,
        /** 流转类型：PROMOTE 晋级 / DEMOTE 降级 / RELEASE 发布 / OBSOLETE 作废 */
        String transitionType,
        /** 有该角色才能走这条流转；为空 = 登录即可 */
        Long requiredRoleId,
        /** 预留：外部流程引擎的流程键；为空 = 不经流程 */
        String processKey
) {
}
