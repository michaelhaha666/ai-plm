package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.BomBaseline;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** BOM 基线。 */
public interface BomBaselineMapper extends BaseMapper<BomBaseline> {

    @Select("""
            SELECT * FROM bom_baseline
             WHERE part_id = #{partId} AND deleted_at = 0
             ORDER BY id DESC
            """)
    List<BomBaseline> ofPart(@Param("partId") Long partId);

    @Select("""
            SELECT * FROM bom_baseline
             WHERE change_id = #{changeId} AND deleted_at = 0
             ORDER BY id DESC
            """)
    List<BomBaseline> ofChange(@Param("changeId") Long changeId);
}
