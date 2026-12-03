package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 集成日志 = 下发发件箱 + 回读流水（{@code sys_integration_log}）。
 *
 * <p>下发（OUT）的一行同时是<b>队列项</b>：{@code result} 是它的状态，
 * {@code next_retry_at} 非空即"还在队列里"。幂等键 {@code (tenant_id, sys_code, idem_key)} 唯一，
 * 重复发布同一版本插不进第二行（UC-INT-01 AC-2）。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("sys_integration_log")
public class SysIntegrationLog extends BaseTimeEntity {

    private String sysCode;

    /** OUT / IN */
    private String direction;

    /** 实际走的交换方式 API / FILE */
    private String exchangeType;

    /** PART_MASTER / BOM / PART_COST */
    private String bizType;

    private Long bizId;

    private String bizKey;

    private String idemKey;

    private String payloadJson;

    /** PENDING / SENDING / SUCCESS / FAILED / SKIPPED */
    private String result;

    private String errorMessage;

    private Integer retryCount;

    private LocalDateTime nextRetryAt;

    private String exchangeRef;

    private Integer durationMs;
}
