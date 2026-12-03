package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 编码规则段。对应 {@code md_number_segment} 表。
 *
 * <p>本表<b>没有</b> tenant_id / deleted_at / created_at —— 段只随规则存亡，不单独软删。
 * 所以刻意不继承 BaseEntity，避免映射出 DB 里不存在的列。
 *
 * <p>取号必须用 {@code SELECT ... FOR UPDATE} 锁住当前行，禁止"先查后更"：
 * 后者在并发下必然重号，而重号在 PLM 里是不可修复的（编码一旦发出去就被下游引用了）。
 */
@Getter
@Setter
@ToString
@TableName("md_number_segment")
public class MdNumberSegment {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long ruleId;

    private Integer sortOrder;

    /** CONST / SEPARATOR / YEAR / MONTH / DAY / SERIAL / SEQ_OF_TYPE */
    private String segmentType;

    /** CONST 段的字面值 */
    private String fixedValue;

    /** YYYYMMDD 等 */
    private String dateFormat;

    /** SERIAL 段补零宽度 */
    private Integer serialLength;

    private Long serialStart;

    /** 当前值，FOR UPDATE 保护下的唯一真相 */
    private Long currentValue;

    /** NEVER / YEARLY / MONTHLY / DAILY */
    private String resetPolicy;

    /** 上次重置的周期标识，如 2026 / 202610 */
    private String resetKey;

    private String description;
}
