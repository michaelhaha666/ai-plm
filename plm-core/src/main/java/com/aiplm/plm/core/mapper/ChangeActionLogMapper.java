package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeActionLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 变更操作日志。 */
public interface ChangeActionLogMapper extends BaseMapper<ChangeActionLog> {

    /** 一个变更单的完整时间轴。按 operated_at 排序，同毫秒时按主键兜底 —— 否则两步的顺序会抖。 */
    @Select("""
            SELECT * FROM change_action_log
             WHERE change_id = #{changeId}
             ORDER BY operated_at, id
            """)
    List<ChangeActionLog> timeline(@Param("changeId") Long changeId);
}
