package com.aiplm.plm.core.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 生命周期流转：只有登记在表里的 from → to 才能走。
 */
@Getter
@Setter
@ToString
@TableName("md_lifecycle_transition")
public class MdLifecycleTransition {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long templateId;

    private String fromStateCode;

    private String toStateCode;

    /** PROMOTE / DEMOTE */
    private String transitionType;

    private Long requiredRoleId;

    private String processKey;
}
