package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.SysIntegrationLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;

/** Data access for {@code sys_integration_log}. */
public interface SysIntegrationLogMapper extends BaseMapper<SysIntegrationLog> {

    /**
     * 入队。★ {@code INSERT IGNORE}：撞上幂等键 {@code uk_il_idem} 时<b>静默跳过</b>，返回 0。
     *
     * <p>不能用"先查再插"：两个并发发布都查到"没有"，就会都去插 —— 由唯一键兜底的话，
     * 第二个会抛 DuplicateKeyException，而入队发生在发布事务里，异常会把<b>发布本身</b>回滚掉。
     * 下发失败不许阻塞主流程（UC-INT-01 AC-4），所以入队必须是一条不会抛的语句。
     */
    @Insert("INSERT IGNORE INTO sys_integration_log "
            + "(id, tenant_id, sys_code, direction, exchange_type, biz_type, biz_id, biz_key, idem_key, "
            + " payload_json, result, retry_count, next_retry_at, created_by, updated_by) "
            + "VALUES (#{id}, #{tenantId}, #{sysCode}, #{direction}, #{exchangeType}, #{bizType}, #{bizId}, "
            + "#{bizKey}, #{idemKey}, #{payloadJson}, #{result}, #{retryCount}, #{nextRetryAt}, "
            + "#{createdBy}, #{updatedBy})")
    int insertIgnore(SysIntegrationLog row);
}
