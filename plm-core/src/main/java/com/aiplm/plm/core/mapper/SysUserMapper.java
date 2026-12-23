package com.aiplm.plm.core.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.aiplm.plm.core.domain.SysUser;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Data access for {@code sys_user}. */
public interface SysUserMapper extends BaseMapper<SysUser> {

    /**
     * 按用户名取用户（含口令散列，仅供登录校验使用）。
     *
     * <p>{@code deleted_at = 0} 必须显式带上 —— 本项目不走 MyBatis-Plus 的
     * {@code @TableLogic}，逻辑删除没有框架兜底，任何手写 SQL 都要自己加这个条件。
     */
    @Select("SELECT * FROM sys_user WHERE tenant_id = #{tenantId} AND username = #{username} "
            + "AND deleted_at = 0 LIMIT 1")
    SysUser findByUsername(@Param("tenantId") Long tenantId, @Param("username") String username);
}
