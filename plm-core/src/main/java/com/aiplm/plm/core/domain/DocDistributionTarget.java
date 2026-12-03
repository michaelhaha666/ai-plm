package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseIdEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 发放对象与签收（一份受控副本 = 一行）。
 *
 * <p>★ <b>{@code docRevisionId} 必须具体到版本，不能只挂 doc</b>：
 * 受控副本的意义就是"我手上这份是 A.2"。挂 doc 就退化成"我有这个文档的最新版"，
 * 而客户现场真正的事故形态是：图纸升到 B 了、车间还在按 A 的副本加工 ——
 * 恰恰是因为副本没锁版本，新旧两版在车间同时存在且看起来都是"最新的"。
 *
 * <p>★ <b>{@code copyNo}（受控副本编号）是回收追溯的钥匙</b>：
 * 纸质副本发出去之后它就脱离系统了，唯一能把它认回来的就是封面上的编号。
 * 没有编号，"回收第 3 号副本"无从执行，而"全部回收"在跨车间发放时是做不到的。
 *
 * <p><b>{@code granteeType} 为什么允许 EXTERNAL + {@code granteeName}</b>：
 * 外协单位发图纸是常态，而外协方不会有我们的账号。
 * 如果强制要求有账号才能发放，实际操作一定是"发给内部某人、由他转出去" ——
 * 那才是真正的失控：发放台账上写着张三，图纸在供应商手里。
 * 与其得到一个假的干净台账，不如让"发给谁"能被如实记录。
 *
 * <p>本表<b>没有 deleted_at</b>：副本签收记录是凭证，不删。回收用 {@code recallAt} 表达。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_distribution_target")
public class DocDistributionTarget extends BaseIdEntity {

    private Long distributionId;

    /** 发放的具体版本 —— 受控副本必须锁版本 */
    private Long docRevisionId;

    /** 受控副本编号，用于回收追溯 */
    private String copyNo;

    /** USER / ROLE / ORG / EXTERNAL */
    private String granteeType;

    /** EXTERNAL 时可为 null */
    private Long granteeId;

    /** 无系统账号时的外部单位/姓名 */
    private String granteeName;

    /** PENDING / DELIVERED / ACKED / REJECTED / RECALLED */
    private String ackState;

    private LocalDateTime ackAt;

    private Long ackBy;

    /** 签收时产生的签署记录 → doc_signature */
    private Long ackSignatureId;

    private LocalDateTime recallAt;

    private String recallReason;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
