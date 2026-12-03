package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.WorkTask;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** 临时任务。可见性（自己建的 + 派给自己的；系统管理员看全部）在 Service 层下推 */
public interface WorkTaskMapper extends BaseMapper<WorkTask> {
}
