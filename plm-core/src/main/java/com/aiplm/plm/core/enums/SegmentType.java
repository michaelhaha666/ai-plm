package com.aiplm.plm.core.enums;

/**
 * 编码段的类型常量。
 *
 * <p>用常量而不是 enum：段类型是<b>数据</b>（存在 {@code md_number_segment.segment_type}），
 * 客户将来加一种新段（比如"图幅代号"）时只应插数据 + 注册一个渲染器，
 * 而不该出现"改枚举 → 改 switch → 重新编译发版"。
 * 这里只登记已实现的渲染器，未登记的类型在取号时会被明确拒绝而非静默拼错。
 */
public final class SegmentType {

    /** 固定字面值，如前缀 "K" */
    public static final String CONST = "CONST";

    /** 分隔符，如 "-" / "." */
    public static final String SEPARATOR = "SEPARATOR";

    public static final String YEAR = "YEAR";

    public static final String MONTH = "MONTH";

    public static final String DAY = "DAY";

    /** 自增流水号，需行锁 */
    public static final String SERIAL = "SERIAL";

    /** 按类型分别计数的流水号（同一规则下不同 type 各自独立序列） */
    public static final String SEQ_OF_TYPE = "SEQ_OF_TYPE";

    /** Code of the class the object belongs to; keeps the numbers of per-class sequences apart */
    public static final String CLASS_CODE = "CLASS_CODE";

    private SegmentType() {
    }
}
