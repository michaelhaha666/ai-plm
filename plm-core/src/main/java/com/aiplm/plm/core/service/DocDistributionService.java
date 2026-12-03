package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.DistributionVO;
import com.aiplm.plm.core.dto.DistTargetVO;
import com.aiplm.plm.core.dto.SaveDistributionCmd;

import java.util.List;

/**
 * 受控发放（受控副本的分发、签收与回收）。
 *
 * <p>★ <b>发放不是"加权限"，而是"登记一份带编号的拷贝"</b>：
 * 权限模型只能回答"有没有"，而质量体系外审必查的两个问题它答不了 ——
 * 「第 3 号副本在谁手上」与「旧版本收回了没有」。所以本服务发的是<b>副本</b>，
 * 锁死具体版本，且每一份都有编号。
 *
 * <p>★ <b>三条不可妥协</b>：
 * <ol>
 *   <li><b>锁版本</b> —— 挂文档不挂版本的话，副本会"自动跟着最新版"，
 *       而客户现场真正的事故恰恰是新旧两版同时存在且看起来都是最新的；</li>
 *   <li><b>密级快照</b> —— 发放后文档被降密，已发副本的定级不变。
 *       跟着主数据变会使"这批要回收的副本是哪些"算不出来；</li>
 *   <li><b>回收必须填理由</b> —— 没理由的回收在台账上无法解释，
 *       而回收恰恰是要拿去对账的动作。</li>
 * </ol>
 */
public interface DocDistributionService {

    /** 建单（DRAFT）。副本编号在此生成 —— 编号一发出就要印在封面上，不能事后追加。 */
    DistributionVO create(SaveDistributionCmd cmd);

    /**
     * 发放：DRAFT → ISSUED，副本状态 PENDING → DELIVERED。
     *
     * <p>发放前校验当前用户对每个文档的密级 —— 密级不够的人不该能把副本发出去，
     * 而"发出去"这一步如果不校验，密级管控在分发通道上就有一个完全敞开的口子。
     */
    DistributionVO issue(Long id);

    /** 签收一份副本（DELIVERED → ACKED） */
    DistTargetVO ack(Long targetId);

    /**
     * 回收一份副本（→ RECALLED）。
     *
     * @param reason 必填。没理由的回收在台账上无法解释
     */
    DistTargetVO recall(Long targetId, String reason);

    /**
     * 变更单关闭后，把某个<b>被取代的旧版本</b>已发出的受控副本标记为「待回收」（UC-DOC-05 AC-4）。
     *
     * <p>只置 {@code recall_at} 与原因，<b>不改签收状态</b>：「待回收」≠「已回收」——
     * 实物是否真的收回来了，仍由文档管理员用 {@link #recall} 逐份确认。
     * 系统调用（变更执行器），不校验调用者的文档权限：触发它的是变更单关闭这件事，不是某个人。
     *
     * @return 本次被标记的副本（已标过 / 已回收 / 还没发出的不重复标）
     */
    List<DistTargetVO> markSupersededForRecall(Long oldDocRevisionId, String reason);

    /** 结案：ISSUED/PARTIAL → CLOSED */
    DistributionVO close(Long id);

    /**
     * 作废整单（→ CANCELLED）。
     *
     * <p>★ 已签收且未回收的副本存在时<b>拒绝</b>：整单作废会让那些副本在台账上
     * 凭空消失，而它们此刻正躺在别人桌上。必须先逐份回收，再作废。
     */
    DistributionVO cancel(Long id);

    DistributionVO get(Long id);

    /**
     * 未签收清单（UC-DOC-05 AC-5）。
     *
     * <p>★ 为什么要有独立的导出，而不是让用户在界面上按 {@code ack_state} 筛一遍表：
     * 这份清单是拿去<b>催签</b>的 —— 它要能贴进邮件、能打印、能交给文档管理员当工作单。
     * 界面上的筛选结果里没有"这份副本发给谁、什么时候发的、催到第几次"，
     * 而那正是催签时需要的信息。
     *
     * <p>只列<b>已发出但还没签收</b>的副本（PENDING / DELIVERED）：
     * 已回收的副本不在"待签收"里 —— 它已经被收回，催签只会让收件人困惑。
     */
    List<DistTargetVO> unacked(Long distributionId);

    List<DistributionVO> list(String state, Long docRevisionId, Long changeId);

    /** 当前用户待签收的副本（本人 + 本人所属角色） */
    List<DistTargetVO> myPending();

    /**
     * 策略驱动的自动发放（发布触发 / 变更关闭触发）。
     *
     * <p>命中 {@code md_access_policy}(DISTRIBUTION) 时按策略里的发放对象建单；
     * 没命中任何策略时<b>返回 null 而不是空单</b> ——
     * "没配策略"与"配了策略但一个对象都没发出去"是两件必须分开的事。
     */
    DistributionVO autoDistribute(Long docRevisionId, Long changeId);
}
