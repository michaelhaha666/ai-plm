package com.aiplm.plm.common.constant;

/**
 * 对象级权限位图。对应 {@code sys_acl_entry.perm_bits}（BIGINT UNSIGNED）。
 *
 * <p>用位图而不是"一行一个权限"的原因：ACL 是**读得最频繁**的表 —— 每次列表查询都要
 * 对 N 个对象逐个判定权限。位图让"某主体对某对象的全部权限"只需读一行，
 * 且可以用 {@code perm_bits & MASK} 直接在 SQL 里过滤。
 *
 * <p>位值一旦发布就<b>不可重排</b>：已有数据的 perm_bits 是按位解释的，
 * 调换位序会让历史授权全部错位。新增权限只能往后加位。
 */
public final class PermBits {

    /** 查看对象及其属性 */
    public static final long READ = 1L;

    /** 修改对象（改属性、改描述） */
    public static final long UPDATE = 1L << 1;

    /** 删除对象 */
    public static final long DELETE = 1L << 2;

    /** 检出 / 检入（独占编辑） */
    public static final long CHECKOUT = 1L << 3;

    /** 改生命周期状态（提交审批、发布、废弃） */
    public static final long CHANGE_STATE = 1L << 4;

    /** 授权给他人（改 ACL 本身） */
    public static final long MANAGE_PERM = 1L << 5;

    /** 建新版本（升版 A → B） */
    public static final long CREATE_REVISION = 1L << 6;

    /**
     * 在容器内新建对象。
     *
     * <p>刻意<b>不</b>复用 {@link #UPDATE}：两者经常需要分开授予 ——
     * 让外协人员能改自己建的对象、但不能凭空建新对象，是真实存在的诉求。
     * 用 UPDATE 兼作 CREATE 会让这条规则无法表达，日后只能靠加位来补。
     */
    public static final long CREATE = 1L << 7;

    /** 只读主体的典型组合 */
    public static final long READONLY = READ;

    /** 设计工程师的典型组合：读 + 改 + 检出 + 建版本 + 建对象 */
    public static final long ENGINEER = READ | UPDATE | CHECKOUT | CREATE_REVISION | CREATE;

    /** 管理员的典型组合：全部权限 */
    public static final long ALL = READ | UPDATE | DELETE | CHECKOUT
            | CHANGE_STATE | MANAGE_PERM | CREATE_REVISION | CREATE;

    private PermBits() {
    }

    /** 判定 {@code bits} 是否包含 {@code required} 中的<b>全部</b>权限位 */
    public static boolean has(long bits, long required) {
        return (bits & required) == required;
    }

    /** 判定 {@code bits} 是否包含 {@code required} 中的<b>任一</b>权限位 */
    public static boolean hasAny(long bits, long required) {
        return (bits & required) != 0;
    }

    /** 把位图渲染成可读串，供日志与排障使用 */
    public static String describe(long bits) {
        if (bits == 0) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        appendIf(sb, bits, READ, "READ");
        appendIf(sb, bits, UPDATE, "UPDATE");
        appendIf(sb, bits, DELETE, "DELETE");
        appendIf(sb, bits, CHECKOUT, "CHECKOUT");
        appendIf(sb, bits, CHANGE_STATE, "CHANGE_STATE");
        appendIf(sb, bits, MANAGE_PERM, "MANAGE_PERM");
        appendIf(sb, bits, CREATE_REVISION, "CREATE_REVISION");
        appendIf(sb, bits, CREATE, "CREATE");
        if (sb.isEmpty()) {
            return "(unknown:" + bits + ")";
        }
        return sb.toString();
    }

    private static void appendIf(StringBuilder sb, long bits, long bit, String name) {
        if ((bits & bit) != 0) {
            if (!sb.isEmpty()) {
                sb.append('|');
            }
            sb.append(name);
        }
    }
}
