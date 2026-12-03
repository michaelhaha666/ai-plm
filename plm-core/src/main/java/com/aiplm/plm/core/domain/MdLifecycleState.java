package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 生命周期状态（按模板组织）。{@code is_frozen=1} 的状态下对象不可编辑 —— 冻结判定读数据，不硬编码状态码。
 */
@Getter
@Setter
@ToString
@TableName("md_lifecycle_state")
public class MdLifecycleState {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long templateId;

    private String stateCode;

    private String displayName;

    private Boolean isFrozen;

    private Boolean isReleased;

    private Integer sortOrder;
}
