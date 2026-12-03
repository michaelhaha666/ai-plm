package com.aiplm.plm.core.mapper;

import com.aiplm.plm.core.domain.ChangeRequestIssue;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** ECR-问题 关联。 */
public interface ChangeRequestIssueMapper extends BaseMapper<ChangeRequestIssue> {

    @Select("SELECT issue_id FROM change_request_issue WHERE ecr_id = #{ecrId}")
    List<Long> issueIdsOf(@Param("ecrId") Long ecrId);

    /** 这个问题被哪些 ECR 引用了（防止重复纳入同一申请） */
    @Select("SELECT ecr_id FROM change_request_issue WHERE issue_id = #{issueId}")
    List<Long> ecrIdsOf(@Param("issueId") Long issueId);
}
