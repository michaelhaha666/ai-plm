package com.aiplm.plm.core.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Data access for {@code md_number_counter}: one counter per segment, period and scope. */
public interface NumberCounterMapper {

    /**
     * Takes the next number of a sequence, or {@code start} for a sequence that has none yet. The unique
     * key makes this one atomic statement, so no gap exists between "is there a row" and "insert it".
     */
    @Insert("INSERT INTO md_number_counter (segment_id, reset_key, current_value) VALUES (#{segmentId}, #{key}, #{start}) "
            + "ON DUPLICATE KEY UPDATE current_value = GREATEST(current_value + 1, #{start})")
    int advance(@Param("segmentId") Long segmentId, @Param("key") String key, @Param("start") long start);

    /** Reads the number just taken. A locking read, because the transaction snapshot may be older. */
    @Select("SELECT current_value FROM md_number_counter WHERE segment_id = #{segmentId} AND reset_key = #{key} FOR UPDATE")
    Long current(@Param("segmentId") Long segmentId, @Param("key") String key);
}
