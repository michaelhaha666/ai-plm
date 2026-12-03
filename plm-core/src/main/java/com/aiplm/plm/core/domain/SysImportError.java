package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 导入错误明细。对应 {@code sys_import_error} 表。
 *
 * <p><b>"一次给全部错误，不遇错即停"</b>是导入预览的基本要求：
 * 批量导入场景下，逐条报错会让用户改一轮过不了、再改一轮又过不了。
 * 本表的行数就是"这次导入共有几处问题"，前端一次列全。
 *
 * <p>{@code severity=WARN} 的错误不阻断提交，但会显示 —— 例如
 * "该行单位不满足模板规则"是 ERROR，
 * 而"工艺路线已记录但工艺域未启用（PROCESS_REF=RESERVED）"是 WARN：
 * 后者不是数据错，是**能力没开**，不该拦住导入。
 */
@Getter
@Setter
@ToString
@TableName("sys_import_error")
public class SysImportError {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long jobId;

    private Integer rowNo;

    /** Excel 列字母 */
    private String colKey;

    private String fieldName;

    /** 对应规则编码，如 R-03 / R-21 / R-31 */
    private String ruleCode;

    /** 人话报错，例如：第 N 行的 X 为 Y，应为 Z，请检查 */
    private String message;

    private String rawValue;

    /** ERROR 阻断提交 / WARN 可提交但提示 */
    private String severity;

    private LocalDateTime createdAt;
}
