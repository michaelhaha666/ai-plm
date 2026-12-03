package com.aiplm.plm.core.job;

/**
 * 「变更单刚执行完成」的领域事件（docs/07 UC-CHG-06 AC-1）。
 *
 * <p>变更通知单是客户点名的两大交付物之一。之前它只能靠 CCB 在通知单页面
 * 手工新建 —— 而"记得去建一张"这件事在忙的时候一定会被跳过，
 * 且跳过了没有任何迹象（执行记录是完整的，缺的只是告知）。
 * 用事件把"执行完成"与"生成通知"绑在一起，缺的那一段才不会静默消失。
 *
 * <p><b>为什么不放进 {@code execute} 的事务里</b>：通知要展开收件人（可能几十人）、
 * 逐条投递，且单条投递失败不能影响他人。这些语义跟"批量升版要么全成要么全不成"
 * 是相反的，塞进同一个事务会把"某封邮件超时"变成"整张变更单回滚"。
 *
 * @param changeId 变更单 id
 * @param changeNo 变更单号（进通知的 title，让人一眼看出是哪张单）
 */
public record ChangeExecutedEvent(long changeId, String changeNo) {
}
