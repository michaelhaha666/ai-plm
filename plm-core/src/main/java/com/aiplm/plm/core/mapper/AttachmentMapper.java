package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.Attachment;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * {@code attachment} 表的数据访问。
 *
 * <p>按约定这里不写任何自定义 SQL：所有"查某对象的附件"都走
 * {@code attachment} 上的 {@code idx_att_owner(owner_type, owner_id)}，
 * 用实体包装器拼条件即可命中，写 @Select 反而会让索引分析失效。
 */
@Mapper
public interface AttachmentMapper extends BaseMapper<Attachment> {
}
