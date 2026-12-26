package com.aiplm.plm.core.job;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.core.domain.ChangeNotice;
import com.aiplm.plm.core.domain.SysNotifyGroup;
import com.aiplm.plm.core.dto.SaveNoticeCmd;
import com.aiplm.plm.core.mapper.ChangeNoticeMapper;
import com.aiplm.plm.core.mapper.SysNotifyGroupMapper;
import com.aiplm.plm.core.service.ChangeNoticeService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 变更单执行完成后自动生成变更通知单（docs/07 UC-CHG-06 AC-1）。
 *
 * <p>★ <b>这里唯一需要解释清楚的是「生效性填什么」</b>。
 * 通知单的 {@code effectivity_json} 是必填字段，因为一张通知单回答的
 * 全部问题就是"从什么时候起照新版做"。手工建单时由签发人填；
 * 自动生成时系统只能给一个<b>可被推翻的默认值</b>：执行完成的那一刻起生效。
 * 这个值写进 {@code effectivityJson} 的同时也写进 {@code content} 的正文里 ——
 * 收件人看到的是一句中文，不是一段 JSON，而"要不要改成某个批次起生效"
 * 仍然是 CCB 在签发前可以改的一句话。
 *
 * <p>另外三条与发放监听器同理：幂等（一张 ECO 只自动建一次）、
 * 失败不外抛（通知没生成不该让执行回滚）、没有默认通知组就只留一条日志。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "plm.job.change-notice.enabled", havingValue = "true", matchIfMissing = true)
public class ChangeNoticeListener {

    /** 种子里的默认通知组（sql/V1_2_1 的 NG_CHANGE_DEFAULT，DYNAMIC 规则）。 */
    private static final String DEFAULT_GROUP = "NG_CHANGE_DEFAULT";

    private final ChangeNoticeService noticeService;
    private final ChangeNoticeMapper noticeMapper;
    private final SysNotifyGroupMapper notifyGroupMapper;

    /**
     * 生成即签发。默认开 —— "通知单建好了但没人签发"和"压根没建"在收件人那一侧
     * 是同一个结果，而签发这一步恰恰是最容易被忘的。
     * 关掉它只需要一行配置，不需要改代码。
     */
    @Value("${plm.job.change-notice.auto-issue:true}")
    private boolean autoIssue;

    /**
     * Creates the execution notice after an ECO was executed. Runs at most once for each ECO, and a
     * failure here never affects the change itself.
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onExecuted(ChangeExecutedEvent event) {
        try {
            // 幂等：这张 ECO 已经有过执行通知就不再建。
            // 不区分状态（草稿/已签发/部分回执）—— 重复建会让收件人收到两份
            // 内容相同的通知，而"哪份算数"这个问题收件人自己回答不了。
            long exists = noticeMapper.selectCount(Wrappers.<ChangeNotice>lambdaQuery()
                    .eq(ChangeNotice::getTenantId, TenantContext.get())
                    .eq(ChangeNotice::getChangeId, event.changeId())
                    .eq(ChangeNotice::getNoticeType, "EXECUTED"));
            if (exists > 0) {
                log.info("[NOTICE] 变更单 {} 已有执行通知（{} 条），跳过自动生成",
                        event.changeNo(), exists);
                return;
            }

            List<String> groups = List.of();
            SysNotifyGroup g = notifyGroupMapper.selectOne(Wrappers.<SysNotifyGroup>lambdaQuery()
                    .eq(SysNotifyGroup::getTenantId, TenantContext.get())
                    .eq(SysNotifyGroup::getGroupCode, DEFAULT_GROUP)
                    .eq(SysNotifyGroup::getEnabled, Boolean.TRUE)
                    .last("LIMIT 1"));
            if (g != null) {
                groups = List.of(String.valueOf(g.getId()));
            } else {
                // 没有默认通知组时照样建单（单子本身是交付物），只是收件人为空，
                // 由 CCB 在签发前补 —— 这比"策略没配好就不建单"要好，
                // 后者会让缺失再一次变成静默的。
                log.warn("[NOTICE] 未找到默认通知组 {}，变更单 {} 的通知单将没有自动展开的收件人",
                        DEFAULT_GROUP, event.changeNo());
            }

            String now = LocalDateTime.now().toString();
            String effectivity = "{\"effectiveFrom\":\"" + now + "\",\"scope\":\"执行完成即生效\"}";
            var vo = noticeService.create(new SaveNoticeCmd(
                    String.valueOf(event.changeId()),
                    "EXECUTED",
                    "变更单 " + event.changeNo() + " 已执行完成",
                    "变更单 " + event.changeNo() + " 已于 " + LocalDate.now()
                            + " 执行完成，自执行完成之时起照新版执行。"
                            + "如需指定其他生效时点（如某批次起、某日期起），请在签发前修改本单的生效性。",
                    effectivity,
                    groups,
                    List.of(),
                    "SYSTEM",
                    null));
            log.info("[NOTICE] 变更单 {} 执行后自动生成通知单 {}", event.changeNo(), vo.noticeNo());

            if (autoIssue && vo.id() != null) {
                noticeService.issue(Long.valueOf(vo.id()));
                log.info("[NOTICE] 通知单 {} 已自动签发（plm.job.change-notice.auto-issue=true）",
                        vo.noticeNo());
            }
        } catch (Exception e) {
            // ★ 同发放监听器：不抛。执行已完成并落库，
            //   让通知环节的异常把一次成功的变更回滚掉是最糟的故障形态。
            log.error("[NOTICE] 变更单 {} 执行后自动生成通知失败（执行本身已成功）：{}",
                    event.changeNo(), e.toString(), e);
        }
    }
}
