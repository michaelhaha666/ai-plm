package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 历史数据迁移批次：一组**有序**导入阶段的一次执行。对应 {@code sys_migration_batch} 表。
 *
 * <p><b>为什么需要这一层</b>：现有的 {@link SysImportJob} 是"一个文件一次校验"，
 * 而一次上线迁移要导四批东西，而且<b>有先后顺序</b>：
 * <pre>
 *   分类 → 物料主数据 → BOM → 文档
 * </pre>
 * 物料没建，BOM 每一行都会报"子件不存在"—— 单看每次 preview 的行为都没错，
 * 串起来却是 200 行假错误。这一层负责把"顺序依赖"管起来：
 * <b>任一阶段校验不通过，就停在那一阶段，后续全部标 SKIPPED</b>，
 * 而不是把四个阶段的错误混在一张表里让人分不清哪个是根因。
 *
 * <p><b>不做什么</b>：不重写解析与校验。落库仍然走 {@code BomImportService}，
 * 本表只记"哪个文件、用哪个模板、哪套映射、跑成了什么样、报告在哪"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_migration_batch")
public class SysMigrationBatch extends BaseAuditEntity {

    private String batchNo;

    private String name;

    /** DRY_RUN = 只校验不落业务表 / COMMIT = 校验全绿才落库 */
    private String mode;

    /** PENDING / RUNNING / DONE / FAILED / CANCELLED */
    private String state;

    private Integer stageCount;

    private Integer stageDone;

    private Integer totalRows;

    private Integer okRows;

    private Integer errorRows;

    /** 错误行报告（CSV）→ vault_file.id */
    private Long reportFileId;

    private String remark;

    private java.time.LocalDateTime startedAt;

    private java.time.LocalDateTime finishedAt;
}
