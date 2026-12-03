package com.aiplm.plm.core.job;

/** 有新的下发入队（发布事务内发布，提交后由 {@link IntegrationJobWorker} 立即派发） */
public record IntegrationEnqueuedEvent(int count) {
}
