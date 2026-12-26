package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.MdNumberSegment;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 编码段 Mapper。
 *
 * <p>取号是<b>唯一</b>必须用悲观锁的地方 —— 用 {@link #lockCurrentValue} 在事务内
 * 把当前行锁到提交为止，再递增。凡是看到"先 select 当前值、算一下、再 update"的写法，
 * 都是重号 bug，必须改成本类的方式。
 */
public interface MdNumberSegmentMapper extends BaseMapper<MdNumberSegment> {

    /** 加行锁读取当前值；必须在事务内调用，否则锁立即释放 */
    @Select("SELECT current_value FROM md_number_segment WHERE id = #{id} FOR UPDATE")
    Long lockCurrentValue(@Param("id") Long id);

    /**
     * Reads the period key as a locking read. A plain select would return the transaction snapshot,
     * which can be older than the row lock.
     */
    @Select("SELECT reset_key FROM md_number_segment WHERE id = #{id} FOR UPDATE")
    String lockResetKey(@Param("id") Long id);

    @Update("UPDATE md_number_segment SET current_value = #{value} WHERE id = #{id}")
    int updateCurrentValue(@Param("id") Long id, @Param("value") Long value);

    /** 跨周期重置：值回到起点并记录新的周期标识 */
    @Update("UPDATE md_number_segment SET current_value = #{value}, reset_key = #{resetKey} WHERE id = #{id}")
    int resetCurrentValue(@Param("id") Long id,
                          @Param("value") Long value,
                          @Param("resetKey") String resetKey);
}
