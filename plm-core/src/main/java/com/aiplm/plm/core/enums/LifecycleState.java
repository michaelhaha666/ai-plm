package com.aiplm.plm.core.enums;

/**
 * 生命周期状态与物料生命周期相关的取值。
 *
 * <p>状态本身是<b>数据</b>（存于 {@code md_lifecycle_state}，按模板组织），
 * 这里只登记代码里需要硬编码判定的少数几个，用于"发布后不可直接改"这类闸门。
 * 新增状态不需要改本类。
 */
public final class LifecycleState {

    /** 工作中（可编辑、可检出）—— 闸门表（docs/09 S5）里写作 DRAFT */
    public static final String INWORK = "INWORK";

    /** 审批中 —— 闸门表里写作 IN_REVIEW */
    public static final String UNDER_REVIEW = "UNDER_REVIEW";

    /** 已发布（冻结，只能经变更单升版） */
    public static final String RELEASED = "RELEASED";

    /** 已废弃（不再新用，存量引用保留） */
    public static final String OBSOLETE = "OBSOLETE";

    /** 已归档（终态） */
    public static final String ARCHIVED = "ARCHIVED";

    private LifecycleState() {
    }

    public static boolean isReleased(String stateCode) {
        return RELEASED.equals(stateCode);
    }

    /**
     * 闸门表「可编辑」列：只有工作中可编辑。
     *
     * <p>原来这里写的是 {@code !isReleased(...)}，等于"除已发布外都能改" ——
     * 于是审核中、已废弃、已归档都能改，而闸门表这三格都是 ❌。
     * 改成白名单而不是黑名单：将来新增状态默认不可编辑，
     * 需要可编辑的状态必须显式登记（漏登记表现为"改不动"，漏登黑名单则表现为"该拦的没拦"）。
     */
    public static boolean isEditable(String stateCode) {
        return INWORK.equals(stateCode);
    }

    /**
     * 闸门表「可升版」列：只有已发布可升版（且只能经变更单）。
     *
     * <p>表中其余四格是"—"，按<b>不提供该动作</b>实现，即拒收。
     * 草稿还没发布就升大版本，会让"版本"这个词失去"已经定稿"的含义；
     * 归档件连内容都不该再动，更不该产生新版本。
     */
    public static boolean isRevisionable(String stateCode) {
        return RELEASED.equals(stateCode);
    }

    /** 闸门表「可删除」列：只有工作中可软删（还要再过"被 BOM 引用"这一关） */
    public static boolean isDeletable(String stateCode) {
        return INWORK.equals(stateCode);
    }
}
