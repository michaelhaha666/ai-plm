package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.MdClassification;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** Data access for {@code md_classification}. */
public interface MdClassificationMapper extends BaseMapper<MdClassification> {

    /**
     * 各分类<b>直接</b>挂了多少物料（不含子孙）。
     *
     * <p>为什么一条 SQL 拿全、而不是每个节点查一次：分类树列表页每行都要这个数，
     * 逐节点查询等于把 N+1 焊死在读侧 —— 而分类树恰恰是每次进主数据页都要读的。
     */
    @Select("""
            SELECT classification_id AS cls_id, COUNT(*) AS cnt
              FROM part
             WHERE tenant_id = #{tenantId} AND deleted_at = 0 AND classification_id IS NOT NULL
             GROUP BY classification_id
            """)
    List<Map<String, Object>> countPartsByClassification(@Param("tenantId") long tenantId);
}
