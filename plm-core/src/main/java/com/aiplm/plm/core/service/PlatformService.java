package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.TableStatVO;

import java.util.List;

/**
 * 平台自描述：把"这个系统自己长什么样"当成可查询的数据。
 *
 * <p>存在的理由：模块框架页与概览驾驶舱需要回答"数据模型到哪一步了"。
 * 如果靠人工在文档里维护一张"已建表清单"，它一定会和真实库结构漂移 ——
 * 而漂移**不会报错**，只会让框架页显示的是一份过期的规划。
 * 所以直接从 {@code information_schema} 读，让界面永远等于事实。
 */
public interface PlatformService {

    /**
     * 当前库的全部业务表及其规模统计。
     *
     * <p>排除 {@code flyway_schema_history}：它是迁移工具自己的表，
     * 不属于业务模型，出现在"数据模型已就位"清单里会误导读者。
     */
    List<TableStatVO> tables();
}
