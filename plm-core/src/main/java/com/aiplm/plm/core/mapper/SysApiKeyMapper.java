package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.SysApiKey;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** Data access for {@code sys_api_key}. */
public interface SysApiKeyMapper extends BaseMapper<SysApiKey> {

    /**
     * 记一次使用。单条原子自增，不先读后写 —— 并发请求下"读到 5、各自写回 6"会丢计数，
     * 而 call_count 是发现异常 Key 的唯一线索（docs/03 §3.4"the only usage trail there is"）。
     */
    @Update("UPDATE sys_api_key SET call_count = call_count + 1, last_used_at = NOW(3), last_used_ip = #{ip} "
            + "WHERE id = #{id}")
    int touch(@Param("id") Long id, @Param("ip") String ip);
}
