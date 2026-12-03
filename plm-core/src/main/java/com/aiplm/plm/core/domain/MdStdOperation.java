package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.math.BigDecimal;

/**
 * 标准工序库（{@code md_std_operation}）—— 可复用的工序模板。
 *
 * <p><b>与 {@link ProcessOperation} 的关系是"拷贝"不是"引用"</b>：
 * "从标准工序库插入路线"会把这里的值复制成路线下的一道工序，
 * 不存本表 id、不建任何引用 —— 工艺文件一经编辑就是自己的，不随模板漂移。
 * 追溯靠插入时写入的 remark 前缀（"来自标准工序 &lt;opCode&gt;"）。
 *
 * <p><b>列语义与 {@code process_operation} 完全对齐</b>（同名同义），
 * 这样"从模板拷贝"就是一次直白的字段赋值，不需要任何换算。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("md_std_operation")
public class MdStdOperation extends BaseAuditEntity {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long tenantId;

    /** 标准工序码，客户自己的编码体系（如 GX-QMC）。创建后不可改（主数据纪律，同 md_prod_site） */
    private String opCode;

    private String opName;

    /** 字典 PROCESS_OP_TYPE，与路线工序同源（is_system=0，客户可扩展） */
    private String opType;

    /** 工作中心编码，只引用不校验（主数据归 ERP/MES） */
    private String workCenterCode;

    /** 准终时间 Te（分钟），一批一次 */
    private BigDecimal setupTimeMin;

    /** 单件时间 Tp（分钟） */
    private BigDecimal runTimeMin;

    /** 摊派批量 n；Tc = Tp + Te/n，读时算不存列 */
    private Integer batchSize;

    private Boolean isKeyOp;

    private Boolean isInspectionOp;

    private String remark;
}
