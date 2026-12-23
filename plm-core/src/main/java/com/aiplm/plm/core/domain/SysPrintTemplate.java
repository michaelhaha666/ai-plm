package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Print layouts, edited in the application. Table {@code sys_print_template}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_print_template")
public class SysPrintTemplate extends BaseAuditEntity {

    /** CHANGE_NOTICE / PROCESS_CARD */
    private String bizType;

    private String name;

    /** Title, company, form number, paper, sections to print, signature columns, footer */
    private String layoutJson;

    private Boolean isDefault;

    private Boolean enabled;
}
