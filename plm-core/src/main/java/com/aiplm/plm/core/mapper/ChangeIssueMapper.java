package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeIssue;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/** 变更问题。可见性规则（CCB 看全部、其他人看自己提交的）在 Service 层下推，不在 SQL 里写死。 */
public interface ChangeIssueMapper extends BaseMapper<ChangeIssue> {
}
