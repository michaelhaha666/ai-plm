package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.MdDict;

/**
 * 字典 Mapper。
 *
 * <p>刻意<b>不</b>继承任何自定义 BaseMapperX —— 本项目不建"万能 Mapper"。
 * 需要联表或复杂条件时在具体 Mapper 上加注解 SQL，让 SQL 留在离表最近的地方。
 */
public interface MdDictMapper extends BaseMapper<MdDict> {
}
