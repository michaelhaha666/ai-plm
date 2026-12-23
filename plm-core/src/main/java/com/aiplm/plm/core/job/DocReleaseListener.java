package com.aiplm.plm.core.job;

import com.aiplm.plm.core.domain.DocDistributionTarget;
import com.aiplm.plm.core.mapper.DocDistributionTargetMapper;
import com.aiplm.plm.core.service.DocDistributionService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 文档发布之后自动做受控发放（docs/07 UC-DOC-05 AC-1）。
 *
 * <p>三条纪律，逐条对应一个真实故障形态：
 * <ol>
 *   <li><b>幂等</b> —— 同一个版本只自动发一次。不看这条的话，"发布 → 撤回 → 再发布"
 *       会给同一批人发两遍，而收件人看到的就是"系统重复发图纸"，
 *       信任一旦这么丢掉很难捡回来。</li>
 *   <li><b>失败不外抛</b> —— 发放失败绝不能让"发布"这个动作失败。
 *       发布是设计数据的状态事实，发放是它的下游动作；
 *       下游挂了却让上游回滚，等于让"图纸发布了没有"取决于通知系统是否健康。</li>
 *   <li><b>没命中策略就什么都不做</b> —— 返回 null 是正常结果，不是错误。
 *       "没配发放策略"和"配了但一个对象都没发出去"在服务里已经区分开，
 *       这里只负责如实记日志。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "plm.job.doc-release-distribute.enabled", havingValue = "true", matchIfMissing = true)
public class DocReleaseListener {

    private final DocDistributionService distributionService;
    private final DocDistributionTargetMapper targetMapper;

    /**
     * Starts automatic distribution after a release, unless this revision has already been
     * distributed.
     */
    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onReleased(DocReleasedEvent event) {
        try {
            // 幂等：这个版本只要出现在任何一张发放单的目标里，就不再自动发。
            // 查目标行而不是发放单头，是因为 doc_distribution 上没有 version 列 ——
            // 受控副本锁的是版本，所以版本信息落在每个收件人那一行上。
            long already = targetMapper.selectCount(Wrappers.<DocDistributionTarget>lambdaQuery()
                    .eq(DocDistributionTarget::getDocRevisionId, event.docRevisionId()));
            if (already > 0) {
                log.info("[DIST] 版本 {} 已有受控副本记录（{} 条），跳过自动发放",
                        event.docRevisionId(), already);
                return;
            }
            var vo = distributionService.autoDistribute(event.docRevisionId(), null);
            log.info("[DIST] 文档 {} 版本 {} 发布后自动发放：{}",
                    event.docId(), event.docRevisionId(),
                    vo == null ? "未命中发放策略（不发放）" : ("发放单 " + vo.distNo()));
        } catch (Exception e) {
            // ★ 只记日志，不抛：抛出去会顺着 AFTER_COMMIT 冒泡到发布请求，
            //   让用户看到"发布失败"，而实际发布已经成功落库了。
            log.error("[DIST] 文档 {} 版本 {} 发布后自动发放失败（发布本身已成功）：{}",
                    event.docId(), event.docRevisionId(), e.toString(), e);
        }
    }
}
