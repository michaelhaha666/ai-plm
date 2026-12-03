package com.aiplm.plm.common.constant;

/**
 * 当前操作人上下文。与 {@link TenantContext} 同源同生命周期，同样只在请求线程内有效。
 * 未接入登录前返回系统账号 0，审计字段不会因此为空。
 */
public final class UserContext {

    public static final long SYSTEM_USER_ID = 0L;

    private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

    private UserContext() {
    }

    public static Long get() {
        Long id = CURRENT.get();
        return id == null ? SYSTEM_USER_ID : id;
    }

    /**
     * 取原始值（可能为 null），与 {@link #get()} 的区别是<b>不做系统账号兜底</b>。
     * 用途与 {@link TenantContext#peek()} 相同：跨线程原样搬运上下文，
     * 不让"没设过"被翻译成"系统账号 0"。
     */
    public static Long peek() {
        return CURRENT.get();
    }

    public static void set(Long userId) {
        CURRENT.set(userId);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
