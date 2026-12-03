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
 * ECR → 它要解决的问题（{@code change_request_issue}，N:M）。
 *
 * <p>一张关联表而已，但它是"这个变更到底在解决什么"的唯一答案 ——
 * UC-CHG-02 AC-2 要求批准后这个关联要能被查到，因为 ECO 关闭时
 * 要回头把每个 issue 置为 RESOLVED，漏一个就是"客户提的问题没人管了"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("change_request_issue")
public class ChangeRequestIssue extends BaseIdEntity {

    /** 指向 change_item 中 change_type=ECR 的行 */
    private Long ecrId;

    private Long issueId;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
