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
 * 打印申请与次数控制。
 *
 * <p>★ <b>管控的对象不是"能不能打印"，而是"打了多少份"</b>：
 * 车间必须能打印图纸，禁掉打印只会让人去截屏或拍照 —— 管控手段一旦与工作方式冲突，
 * 结果是管控形同虚设而且连痕迹都没有。所以本表的设计是
 * <b>允许打印、但每份都要登记</b>：{@code requestedCopies} 申请、
 * {@code printedCopies} 实际回写、{@code maxCopies} 是策略允许的上限快照。
 *
 * <p>★ <b>{@code maxCopies} 为什么是快照而不是实时查策略</b>：
 * 策略会在申请之后被改（这很正常）。若实时查，同一个申请单昨天允许 2 份、
 * 今天变成 1 份，而它已经按 2 份批过了 —— 审计时说不清是按哪条规则放的。
 * 快照让"当初凭什么批的"这个问题永远有答案。这与
 * {@code doc_distribution.security_level_code} 是同一个道理。
 *
 * <p><b>{@code watermarkApplied} 默认 1</b>：打印件一旦离开系统就不可控，
 * 水印是它唯一还能被追溯的线索（谁在什么时间打的）。默认关掉等于默认放弃追溯能力。
 *
 * <p>本表<b>没有 deleted_at</b>：打印记录是审计凭证，取消走 {@code CANCELLED} 状态。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_print_request")
public class DocPrintRequest extends BaseIdEntity {

    /** 申请单号，来自 md_number_rule(PRINT_NUMBER) */
    private String reqNo;

    private Long docRevisionId;

    /** 命中的打印策略（md_access_policy） */
    private Long policyId;

    private Integer requestedCopies;

    /** 实际打印份数，由登记打印回写 */
    private Integer printedCopies;

    /** 策略允许的上限快照；NULL = 不限 */
    private Integer maxCopies;

    /** PENDING / APPROVED / PRINTING / DONE / REJECTED / CANCELLED */
    private String state;

    private Boolean watermarkApplied;

    /**
     * 生成出来的打印件（vault_file.id，带水印的 PDF）。
     *
     * <p>★ 为什么必须把产物存成一份文件、而不是每次请求现场渲染：
     * "打印件"是一份<b>曾经发出去的实物</b>的凭据。三个月后有人拿着车间里的一张纸来问
     * "这张是谁发的"，唯一能回答的是当时生成的那一份 —— 现场重渲一次只能证明
     * "现在能渲出这么一份"，证明不了发出去的是这一份。
     */
    private Long printFileId;

    private Long applyUserId;

    private Long approvedBy;

    private LocalDateTime approvedAt;

    /** 打印用途（车间下发 / 外协加工 / 评审）—— 不许为空的字段会逼出假答案 */
    private String purpose;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
