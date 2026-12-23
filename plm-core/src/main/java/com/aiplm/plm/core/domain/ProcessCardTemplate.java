package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Process card layouts. Table {@code process_card_template}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_card_template")
public class ProcessCardTemplate extends BaseAuditEntity {

    private String tplCode;

    private String name;

    /** ROUTE = one card per route, OPERATION = one card per operation */
    private String cardType;

    /** Title, company, form number, columns to print, signature columns */
    private String layoutJson;

    private Boolean enabled;
}
