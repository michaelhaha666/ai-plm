package com.aiplm.plm.core.job;

/**
 * 「文档刚被发布」的领域事件（docs/07 UC-DOC-05 AC-1）。
 *
 * <p><b>为什么是事件，而不是在 {@code changeState} 里直接调发放服务</b>：
 * <ol>
 *   <li>发放不是发布的一部分 —— 发布失败不该让状态回退，发放失败也不该。
 *       放在同一个事务里，两者的成败就被绑死；
 *       放在 {@code AFTER_COMMIT} 监听器里，发布先落库，发放随后独立发生。</li>
 *   <li>发放在最坏情况下要写几十行（每个收件人一行），
 *       同步做会把"点一下发布"变成一次慢请求，而用户感知到的只是卡了一下。</li>
 *   <li>能一键关掉（{@code plm.job.doc-release-distribute.enabled=false}）
 *       而完全不动发布主流程 —— 客户说"我们先不发"时，改的是配置不是代码。</li>
 * </ol>
 *
 * @param docId        文档 id
 * @param docRevisionId 被发布的那个<b>版本</b> id。受控副本锁的是版本，不是文档 ——
 *                      文档升到 B 版后，A 版发出去的副本仍然是 A 版
 * @param toState      流转后的状态编码
 */
public record DocReleasedEvent(long docId, long docRevisionId, String toState) {
}
