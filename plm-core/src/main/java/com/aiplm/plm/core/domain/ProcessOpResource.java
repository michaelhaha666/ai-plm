package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/** Resources needed by an operation. Table {@code process_op_resource}. */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("process_op_resource")
public class ProcessOpResource extends BaseAuditEntity {

    private Long routeId;

    /** process_operation.id */
    private Long operationId;

    /** process_resource.id */
    private Long resourceId;

    private Integer quantity;

    private String remark;
}
