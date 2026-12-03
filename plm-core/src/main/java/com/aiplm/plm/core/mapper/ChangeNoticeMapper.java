package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeNotice;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 变更通知单。 */
public interface ChangeNoticeMapper extends BaseMapper<ChangeNotice> {

    @Select("""
            SELECT * FROM change_notice
             WHERE change_id = #{changeId} AND deleted_at = 0
             ORDER BY id DESC
            """)
    List<ChangeNotice> ofChange(@Param("changeId") Long changeId);
}
