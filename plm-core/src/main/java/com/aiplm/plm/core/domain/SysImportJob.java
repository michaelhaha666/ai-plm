package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 导入任务（两阶段：先全量校验 → 再提交）。对应 {@code sys_import_job} 表。
 *
 * <p>{@code mode} 只支持两种取值，这不是简化而是<b>刻意</b>的：
 * 校验阶段不写任何业务数据（只写 {@code sys_import_error}），
 * 提交阶段才在事务里落库。于是"校验失败后库里零残留"是结构保证的，
 * 不依赖代码里记得回滚。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_import_job")
public class SysImportJob extends BaseAuditEntity {

    private String jobNo;

    private String tplCode;

    /** 源文件 → vault_file；解析在内存里做，文件本身可留可不留 */
    private Long fileId;

    /** VALIDATE_ONLY / VALIDATE_THEN_COMMIT */
    private String mode;

    private Integer totalRows;

    private Integer okRows;

    private Integer errorRows;

    /** PENDING / VALIDATING / READY / COMMITTING / DONE / FAILED / CANCELLED */
    private String state;

    /** 空编码是否自动发号（来图制造场景 = 1） */
    private Boolean autoNumber;

    /** 本次使用的列映射 {列字母: 字段名}；NULL = 用模板 columns_json 的默认映射 */
    private String colMappingJson;

    private Integer generatedCount;

    private Long rootPartRevisionId;

    private java.time.LocalDateTime submittedAt;

    private java.time.LocalDateTime finishedAt;

    /** 汇总报告 {"created":N,"updated":N,"skipped":N} */
    private String resultJson;
}
