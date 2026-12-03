package com.aiplm.plm.core.service;

/**
 * 迁移批次的真正执行者。
 *
 * <p><b>为什么与 {@link MigrationService} 分成两个 bean</b>：
 *   {@code @Async} 走的是 Spring 代理，<b>同类内部方法互相调用不会经过代理</b>，
 *   于是异步会静默退化成同步 ——
 *   请求线程会一直卡到 15 万行导完，表现是"点一下导入，页面转半小时然后网关超时"。
 *   把执行放到独立 bean 里，调用方拿到的必然是代理对象。
 *   这不是风格问题，是 {@code @Async} 生效的前提。
 */
public interface MigrationRunner {

    /**
     * 异步执行一个批次。
     *
     * @param batchId  批次 ID
     * @param tenantId 租户（异步线程里必须显式带，见 AsyncConfig 的 TaskDecorator）
     * @param userId   操作人
     */
    void execute(Long batchId, Long tenantId, Long userId);
}
