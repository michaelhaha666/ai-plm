package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.TableName;
import com.aiplm.plm.common.model.BaseAuditEntity;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 物料小版本（Iteration）。对应 {@code part_iteration} 表。
 *
 * <p>检出锁：{@code checked_out=1} 时该行被独占。数据库侧由唯一索引
 * {@code uk_pi_checkout} 兜底（"同一大版本下最多一条检出中"），不是靠应用层判断 ——
 * 应用层判断在并发下必然失效。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("part_iteration")
public class PartIteration extends BaseAuditEntity {

    private Long partRevisionId;

    /** 小版本序号，A.1 → iteration = 1 */
    private Integer iteration;

    /** 展示用版本号 A.1 / A.2 / B.1 */
    private String displayVersion;

    private Boolean checkedOut;

    private Long checkedOutBy;

    private LocalDateTime checkedOutAt;

    private String checkedOutComment;

    /** 该大版本下是否最新迭代 */
    private Boolean latest;

    /** 主文件（三维模型/图纸），指向 vault_file */
    private Long primaryFileId;

    private Long derivedFromIterationId;

    /** 该迭代自身的生效性快照（冗余，便于快速判定） */
    private String effectivityJson;

    /** 检入备注 */
    private String remark;
}
