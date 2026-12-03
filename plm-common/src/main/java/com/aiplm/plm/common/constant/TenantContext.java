package com.aiplm.plm.common.constant;

/**
 * 多租户上下文。
 *
 * <p>P1 阶段是常量兜底（固定租户 1）；接入登录后由 {@code TenantFilter} 从 JWT / Session 解析并
 * 写入 ThreadLocal。之所以现在就抽出这一层，是为了避免"到处硬编码 tenant_id = 1"——
 * 那种代码在接入多租户时是灾难性的搜索替换。
 *
 * <p>注意：本类<b>不</b>适合放在异步线程/线程池里（ThreadLocal 不传递），
 * 转换器、通知等异步任务必须显式把 tenantId 作为参数带过去。
 */
public final class TenantContext {

    public static final long DEFAULT_TENANT_ID = 1L;

    private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static Long get() {
        Long id = CURRENT.get();
        return id == null ? DEFAULT_TENANT_ID : id;
    }

    /**
     * 取原始值（可能为 null），与 {@link #get()} 的区别是<b>不做兜底</b>。
     *
     * <p>只有一种场合需要它：把一个线程的上下文<b>原样</b>搬到另一个线程时。
     * 用 {@link #get()} 会把"没设过"翻译成 DEFAULT_TENANT_ID，
     * 搬过去之后接收方再也分不清"真的是租户 1"还是"其实没人设过"。
     */
    public static Long peek() {
        return CURRENT.get();
    }

    public static void set(Long tenantId) {
        CURRENT.set(tenantId);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
