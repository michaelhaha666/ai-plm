package com.aiplm.plm.core.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Data access for {@code sys_api_key_usage}, the counters behind the API key limits. */
public interface ApiKeyUsageMapper {

    @Insert("INSERT IGNORE INTO sys_api_key_usage (tenant_id, key_id, window_type, window_start) "
            + "VALUES (#{tenantId}, #{keyId}, #{window}, #{start})")
    int ensure(@Param("tenantId") Long tenantId, @Param("keyId") Long keyId, @Param("window") String window,
               @Param("start") LocalDateTime start);

    /** @return 1 when the call fits into the limit, 0 when the limit is reached */
    @Update("UPDATE sys_api_key_usage SET call_count = call_count + 1 "
            + "WHERE key_id = #{keyId} AND window_type = #{window} AND window_start = #{start} AND call_count < #{limit}")
    int increment(@Param("keyId") Long keyId, @Param("window") String window, @Param("start") LocalDateTime start,
                  @Param("limit") int limit);

    @Insert("INSERT INTO sys_api_key_usage (tenant_id, key_id, window_type, window_start, rejected_count) "
            + "VALUES (#{tenantId}, #{keyId}, #{window}, #{start}, 1) "
            + "ON DUPLICATE KEY UPDATE rejected_count = rejected_count + 1")
    int reject(@Param("tenantId") Long tenantId, @Param("keyId") Long keyId, @Param("window") String window,
               @Param("start") LocalDateTime start);

    @Select("""
            <script>
            SELECT key_id AS keyId, call_count AS calls, rejected_count AS rejected
              FROM sys_api_key_usage
             WHERE window_type = #{window} AND window_start = #{start}
               AND key_id IN <foreach collection="keyIds" item="i" open="(" separator="," close=")">#{i}</foreach>
            </script>
            """)
    List<Map<String, Object>> ofWindow(@Param("keyIds") List<Long> keyIds, @Param("window") String window,
                                       @Param("start") LocalDateTime start);

    @Delete("DELETE FROM sys_api_key_usage WHERE window_type = #{window} AND window_start < #{before}")
    int purge(@Param("window") String window, @Param("before") LocalDateTime before);
}
