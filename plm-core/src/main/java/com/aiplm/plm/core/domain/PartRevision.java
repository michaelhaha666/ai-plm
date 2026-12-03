package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 物料大版本（Revision）。对应 {@code part_revision} 表。
 *
 * <p>发布后 {@code revision} 不可改；升版必须经变更单（{@code change_order_id} 回链），
 * 这是变更闭环能够追溯"这个 B 版是哪个 ECO 产生的"的关键。
 *
 * <p>{@code lifecycle_template_id} 是出生时固化的模板 id —— 之后管理员改模板配置
 * <b>不追溯改写历史版本的状态语义</b>。这一点和"给 part 加一个 state 列"的做法有本质区别。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_revision")
public class PartRevision extends BaseAuditEntity {

    private Long partId;

    /** 大版本 A/B/C…，发布后不可改 */
    private String revision;

    /** 该版本所属视图，默认 DESIGN */
    private String viewCode;

    private Long lifecycleTemplateId;

    /** 当前生命周期状态 */
    private String stateCode;

    /** 是否为该物料最新大版本 */
    private Boolean latest;

    /** 发布时间，非空即冻结 */
    private LocalDateTime releasedAt;

    private Long releasedBy;

    /** 由哪个版本派生（升版留痕） */
    private Long derivedFromRevisionId;

    /** 因哪个变更单产生本版本 */
    private Long changeOrderId;

    private String description;

    /** 修订原因（V1_1 加列；为什么升版要一句话写清，否则半年后没人说得清 A 和 B 差在哪） */
    private String revisionReason;
}
