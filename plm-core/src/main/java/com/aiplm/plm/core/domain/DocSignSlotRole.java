package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 签署位 → 角色 的绑定（{@code doc_sign_slot_role}，UC-DOC-07）。
 *
 * <p><b>为什么需要它</b>：签署原来只校验 {@code DOC READ}，任何能读文档的人都能签「批准」位，
 * 签章因此不能证明"谁在什么职责下批准了这份图纸"。
 *
 * <p><b>没有绑定的位谁也签不了</b>（默认拒绝，与 ACL 的 {@code CONTAINER/0} 同口径）。
 * 漏配的代价是"签不了且说得出原因"，而不是"谁都能签"。
 *
 * <p><b>ADMIN 没有旁路</b>：签章是业务行为，管理员能代签就等于绑定不存在。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("doc_sign_slot_role")
public class DocSignSlotRole extends BaseAuditEntity {

    /** 字典 SIGN_SLOT 的 dictCode */
    private String slotCode;

    /** → sys_role.id */
    private Long roleId;
}
