package com.aiplm.plm.core.service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 跨域引用巡检（UC-EXT-03 AC-8）：外部对象在源系统被删了，引用置 {@code STALE}，界面明确提示，而不是静默挂着。
 *
 * <p>回源方式：引用域登记了 {@code sys_code} 且该外部系统为接口直连 ⇒
 * {@code GET {baseUrl}/plm/refs/{refType}/{refCode}}：200 = 仍在（SYNCED），404 / 410 = 源已删除（STALE），
 * 其他结果 = 说不清，<b>不改状态</b>（网络抖一下不该把一批引用打成失效）。
 * 没登记源系统的域（纯人工维护）跳过并计数 —— 这类引用没人能替它作证。
 */
public interface RefInspectionService {

    /** 巡检全部可回源的域。后台定时任务与"立即巡检"共用 */
    List<DomainResultVO> inspectAll();

    /** 当前失效的引用（界面提示用） */
    List<StaleRefVO> stale();

    record DomainResultVO(String domainCode, String sysCode, int checked, int stale, int recovered, int unknown,
                          String skippedReason) {
    }

    record StaleRefVO(Long id, String ownerType, Long ownerId, String domainCode, String refType, String refCode,
                      String refName, String remark, LocalDateTime syncedAt) {
    }
}
