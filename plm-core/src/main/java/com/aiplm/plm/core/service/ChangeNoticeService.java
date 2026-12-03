package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.ChangeNoticeVO;
import com.aiplm.plm.core.dto.SaveNoticeCmd;

import java.util.List;

/**
 * 变更通知单（UC-CHG-06）—— 变更生效之后对外发布的那一张纸。
 *
 * <p><b>★ 它和 ECO 是两种不同的东西，不要合并</b>：
 * ECO 是<b>内部执行单</b>（谁去改、改了什么、改完没有）；
 * 通知单是<b>对外交付物</b>（什么时候起生效、请谁照此执行）。
 * 一个 ECO 可以发多张通知单（车间 / 供应商 / 质量各一张），也可以一张都不发。
 *
 * <p><b>★★ 回执为什么要五个状态而不是"已读/未读"</b>：
 * PENDING（还没发）→ SENT（发出去了）→ READ（看过了）→ ACKED（签收了），
 * 外加 FAILED（发送失败）。只用两个的话，"系统根本没发出去"与"发出去了他没看"
 * 在台账上长得一模一样 —— 而前者是我们的故障、后者是他的问题，要找的人完全不同。
 *
 * <p><b>★ 站内签收不需要任何插件</b>：邮件 / OA 才需要 {@code NOTIFY_CHANNEL}。
 * 把依赖挂在通知单这个能力上，会让"没装邮件插件就发不了站内通知" ——
 * 这是 {@code DOC_DISTRIBUTION} 踩过的同一个坑（docs/20 坑 69）。
 */
public interface ChangeNoticeService {

    /** 建通知单（草稿），号由 md_number_rule(CN_NUMBER) 生成 */
    ChangeNoticeVO create(SaveNoticeCmd cmd);

    /**
     * 发布。PENDING → SENT；渠道不可用时记 FAILED 并写明原因。
     *
     * <p><b>★ 失败了也要留在台账上</b>：把它删掉，看上去"没有发出失败的通知"，
     * 实际是"发不出去这件事本身没有记录"。宁可显示一条红色的 FAILED，
     * 也不要一个干净的空列表。
     */
    ChangeNoticeVO issue(Long noticeId);

    /**
     * 收件人打开了通知：SENT → READ（AC-4 的中间一档）。
     *
     * <p>★ 只前进不后退：已经 ACKED 的再"读"一次不能退回 READ ——
     * 那会让"签收过"这件事从台账上消失。
     */
    ChangeNoticeVO read(Long recipientId);

    /** 签收一条回执。是不是我的由服务端判（USER 直比 / ROLE 展开），不是靠前端不显示按钮 */
    ChangeNoticeVO ack(Long recipientId);

    ChangeNoticeVO get(Long noticeId);

    List<ChangeNoticeVO> ofChange(Long changeId);

    /** 未签收清单（AC-5 导出用）：不含已 ACKED 的行，FAILED 的照样列出 —— 那是我们欠的 */
    List<ChangeNoticeVO.RecipientVO> unacked(Long noticeId);

    /** 我收到的通知（USER 直比 + ROLE 展开；ORG 不展开 —— 要签收的是具体的人） */
    List<ChangeNoticeVO> mine();
}
