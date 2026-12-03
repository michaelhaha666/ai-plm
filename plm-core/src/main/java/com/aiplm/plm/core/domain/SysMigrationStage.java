package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 迁移阶段：批次下的一个有序步骤。对应 {@code sys_migration_stage} 表。
 *
 * <p><b>{@code seq} 是这一层的全部意义所在</b>：四个阶段必须按
 * 分类 → 主数据 → BOM → 文档 的顺序执行，前一个失败后面的就别跑。
 * 所以 {@code (batch_id, seq)} 上有唯一约束 —— 两条 seq 相同会让
 * "先跑哪条"变成数据库说了算，这条规则就废了。
 *
 * <p><b>{@code job_no} 是回挂点</b>：阶段跑完后，用它能从
 * {@code sys_import_error} 里取回该阶段的完整错误清单，
 * 也能解释"这批数据最后落成了哪个导入任务"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_migration_stage")
public class SysMigrationStage extends BaseAuditEntity {

    private Long batchId;

    /** 执行顺序，从小到大 */
    private Integer seq;

    /** CLASSIFICATION / PART_MASTER / BOM / DOC */
    private String stageCode;

    /** → sys_import_template.tpl_code */
    private String tplCode;

    /** 源文件 → vault_file.id */
    private Long fileId;

    /** 列映射覆盖 {列字母: 字段名}；NULL = 用模板默认映射 */
    private String colMappingJson;

    /** 空编码是否自动发号 */
    private Boolean autoNumber;

    /** 本阶段对应的导入任务号（preview 生成，commit 复用） */
    private String jobNo;

    /** PENDING / RUNNING / READY / COMMITTED / FAILED / SKIPPED */
    private String state;

    private Integer totalRows;

    private Integer okRows;

    private Integer errorRows;

    private String message;
}
