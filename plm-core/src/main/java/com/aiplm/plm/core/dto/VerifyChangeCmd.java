package com.aiplm.plm.core.dto;

/**
 * UC-CHG-05 验证。
 *
 * @param pass    验证通过 → CLOSED；不通过 → 退回 IMPLEMENTING
 * @param comment 不通过时<b>必填</b>（与 REJECT / CANCEL 同源：不说清为什么就退回，
 *                执行的人无从改起）。必填这件事由审批链字典的 needComment 驱动，
 *                不在这里写 if。
 */
public record VerifyChangeCmd(Boolean pass, String comment) {
}
