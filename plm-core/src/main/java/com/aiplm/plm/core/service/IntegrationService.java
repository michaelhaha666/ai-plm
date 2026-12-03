package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * ERP 集成（UC-INT-01 下发 / UC-INT-02 回读；UC-BOM-04 AC-4、UC-CHG-05 AC-3）。
 *
 * <p><b>下发是"事务内入队、事务后派发"</b>（outbox）：
 * 发布物料 / 发布 BOM / 关闭 ECO 的事务里只往 {@code sys_integration_log} 插一行 {@code PENDING}，
 * 后台派发器再去调接口或写交换文件。所以外部系统挂了只会让日志变 {@code FAILED} 进重试队列，
 * <b>发布本身照常成功</b>（UC-INT-01 AC-4）。{@code enqueue*} 方法因此<b>永不抛异常</b>。
 *
 * <p><b>只发发布态</b>（UC-INT-01 AC-3 / UC-CHG-05 AC-3）：入队时判一次，派发前<b>再判一次</b> ——
 * 入队到派发之间对象可能被判废，判废了就落 {@code SKIPPED} 而不是照发。
 *
 * <p><b>AI 的位置</b>（docs/21）：集成是代码守规矩的地方，没有 AI 写路径；
 * 失败原因的解释由集成日志页给出原文，人决定是否重放。
 */
public interface IntegrationService {

    String PART_MASTER = "PART_MASTER";
    String BOM = "BOM";
    String PART_COST = "PART_COST";

    /** 工艺路线 + 工时（下发 ERP，docs/31 UC-PR-08） */
    String PROCESS_ROUTE = "PROCESS_ROUTE";

    /** PBOM 结构（下发 MES 的作业指导依据） */
    String PBOM = "PBOM";

    /** 物料大版本进入发布态后调用（发布事务内）。返回实际入队行数；永不抛 */
    int enqueuePartRelease(Long partRevisionId);

    /** BOM 发布后调用（发布事务内）。幂等键带内容指纹：同内容重复发布不产生第二条 */
    int enqueueBomPublish(Long structureId);

    /**
     * 工艺路线发布后调用（发布事务内）。返回实际入队行数；永不抛。
     *
     * <p>会产出<b>两类</b>业务键：{@code PROCESS_ROUTE}（路线 + 工时 → ERP）
     * 与 {@code PBOM}（结构 → MES）。两类都只发给
     * {@code sys_external_system.outbound_biz_types} 里声明要的系统 ——
     * 没声明的不发，而不是发出去让对方自己丢。
     */
    int enqueueProcessRoute(Long routeId);


    /** ECO 关闭后调用：受影响对象中<b>仍是发布态</b>的才入队；永不抛 */
    int enqueueChangeClose(Long changeId);

    /** 定时扫描兜底：把所有发布态的最新大版本补入队（已入队的被幂等键挡住） */
    ScanResultVO scanReleased();

    /** 派发到期的队列项。返回本批处理行数 */
    int dispatchDue(int batchSize);

    /** 把卡在 SENDING 超过 N 分钟的行放回队列（进程死在半路） */
    int recoverStale(int minutes);

    /** 立即回读所有 {@code inbound_enabled=1} 的系统 */
    List<PullResultVO> pullAll();

    PageResult<LogVO> page(LogQuery q);

    LogVO detail(Long id);

    /** 人工重放：同一行重新进队列（不新增行，幂等键不变） */
    LogVO replay(Long id);

    /** 物料的 ERP 只读投影（物料详情页用） */
    List<ProjectionVO> projectionsOfPart(Long partId);

    PageResult<ProjectionVO> pageProjections(long current, long size, String keyword);

    // ---------------- DTO ----------------

    record LogQuery(long current, long size, String sysCode, String direction, String bizType, String result,
                    String keyword) {
    }

    record LogVO(Long id, String sysCode, String direction, String exchangeType, String bizType, Long bizId,
                 String bizKey, String idemKey, String result, String errorMessage, Integer retryCount,
                 LocalDateTime nextRetryAt, String exchangeRef, Integer durationMs, String payloadJson,
                 LocalDateTime createdAt, LocalDateTime updatedAt) {
    }

    record ScanResultVO(int releasedRevisions, int enqueued) {
    }

    record PullResultVO(String sysCode, String exchangeType, int files, int items, int upserted, int unknownParts,
                        int extStates, String error) {
    }

    record ProjectionVO(Long id, Long partId, String partNumber, String partName, String sysCode,
                        String sourceSystem, String erpItemCode, BigDecimal stdCost, String currency,
                        BigDecimal stockQty, String stockUnit, LocalDateTime syncedAt) {
    }
}
