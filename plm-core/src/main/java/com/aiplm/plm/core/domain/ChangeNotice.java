package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 变更通知单（{@code change_notice}）—— 变更生效后对外发布的那一张纸。
 *
 * <p><b>★ 它与 ECO 是两种不同的东西，不要合并</b>：
 * ECO 是<b>内部执行单</b>（谁去改、改了什么、改完没有），
 * 通知单是<b>对外交付物</b>（什么时候起生效、请谁照此执行）。
 * 一个 ECO 可以发出多张通知单（先通知车间、再通知供应商、再通知质量），
 * 也可以一张都不发（内部消化）。把它们合成一张表的结果是无法回答
 * "这张纸发给谁了、他收到没有"，而"发了但对方没收到"恰恰是质量体系要追的。
 *
 * <p><b>★★ {@code effectivityJson} 是这一张纸的本质</b>：
 * 通知单要回答的从来不是"改了什么"（那是 ECO 的事），
 * 而是"<b>从什么时候起、哪个序列号/哪一批开始</b>照新版本做"。
 * 少了这个，"收到通知"与"该换而没换"之间就差了一句话，而那句话正是争议的焦点。
 *
 * <p>表在 V1_2 就建好了；本轮（V1_28 那一批）是第一次有代码读写它。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_notice")
public class ChangeNotice extends BaseEntity {

    /** 通知单号，来自 md_number_rule(CN_NUMBER) */
    private String noticeNo;

    /** 所属 ECO（change_item 中 change_type=ECO 的行） */
    private Long changeId;

    /** EXECUTED=执行通知 / PENDING=事先告知 / PLANNED=计划执行 */
    private String noticeType;

    private String title;

    private String content;

    /** 生效性摘要 —— 通知的本质是"何时起生效" */
    private String effectivityJson;

    /**
     * 附件清单（图号 + 版本），JSON。
     *
     * <p>不填时由 ECO 的受影响项自动生成（受影响文档 + 物料关联图纸，去重、带版本）。
     * 手抄的后果不是"慢"，是"抄漏 + 抄错版本" —— 车间照着改，漏的那张图没人去找新版。
     *
     * <p>★ 这一列不是收件人那份的替代品：收件人表里的 {@code attachment_json}
     * 是"这个人实际收到了什么"（可能按渠道裁剪），这一列是"这张通知单带的是什么"。
     */
    private String attachmentJson;

    /** DRAFT / ISSUED / PARTIAL / CLOSED */
    private String state;

    /** 本次使用的通道清单，逗号分隔 */
    private String channels;

    private LocalDateTime issuedAt;

    private Long issuedBy;

    private Long createdBy;

    private LocalDateTime createdAt;
}
